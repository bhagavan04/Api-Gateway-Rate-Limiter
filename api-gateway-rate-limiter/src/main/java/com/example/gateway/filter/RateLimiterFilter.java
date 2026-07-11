package com.example.gateway.filter;

import com.example.gateway.service.TokenBucketService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;

/**
 * Spring Cloud Gateway filter that enforces per-client rate limiting
 * using the {@link TokenBucketService}.
 *
 * <p>The client is identified by IP address extracted from the
 * {@code X-Forwarded-For} header (proxy-aware) or the remote address.
 *
 * <p>Standard rate-limit headers are returned on every response:
 * <ul>
 *   <li>{@code X-RateLimit-Limit} – bucket capacity</li>
 *   <li>{@code X-RateLimit-Remaining} – tokens left</li>
 *   <li>{@code X-RateLimit-Reset} – estimated reset epoch (seconds)</li>
 * </ul>
 *
 * When a client exhausts its bucket, the filter returns
 * {@code 429 Too Many Requests} with a JSON error body.
 */
@Component
public class RateLimiterFilter implements GatewayFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(RateLimiterFilter.class);

    private static final String RATE_LIMIT_PREFIX = "rate_limit:";

    private final TokenBucketService tokenBucketService;

    @Value("${rate-limiter.default.bucket-capacity:20}")
    private int defaultCapacity;

    @Value("${rate-limiter.default.refill-rate:10}")
    private int defaultRefillRate;

    @Value("${rate-limiter.default.initial-tokens:20}")
    private int defaultInitialTokens;

    public RateLimiterFilter(TokenBucketService tokenBucketService) {
        this.tokenBucketService = tokenBucketService;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {

        ServerHttpRequest request = exchange.getRequest();
        String clientId = resolveClientId(request);
        String path = request.getPath().value();
        String bucketKey = RATE_LIMIT_PREFIX + clientId + ":" + normalisePath(path);

        log.debug("Rate limit check for client={} path={} key={}", clientId, path, bucketKey);

        return tokenBucketService
                .tryConsume(bucketKey, defaultCapacity, defaultRefillRate, defaultInitialTokens)
                .flatMap(result -> {
                    ServerHttpResponse response = exchange.getResponse();
                    HttpHeaders headers = response.getHeaders();

                    // Always attach rate-limit headers
                    headers.set("X-RateLimit-Limit", String.valueOf(result.capacity()));
                    headers.set("X-RateLimit-Remaining", String.valueOf(result.remainingTokens()));
                    headers.set("X-RateLimit-Reset",
                            String.valueOf(Instant.now().getEpochSecond()
                                    + (result.capacity() - result.remainingTokens()) / defaultRefillRate));

                    if (result.allowed()) {
                        return chain.filter(exchange);
                    }

                    // ── 429 Too Many Requests ──────────────────────────
                    log.warn("Rate limit exceeded for client={} path={}", clientId, path);

                    response.setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
                    headers.setContentType(MediaType.APPLICATION_JSON);
                    headers.set("Retry-After",
                            String.valueOf(1.0 / defaultRefillRate));

                    String body = """
                            {
                              "status": 429,
                              "error": "Too Many Requests",
                              "message": "Rate limit exceeded. Please try again later.",
                              "retryAfterSeconds": %.2f
                            }
                            """.formatted(1.0 / defaultRefillRate);

                    DataBuffer buffer = response.bufferFactory()
                            .wrap(body.getBytes(StandardCharsets.UTF_8));
                    return response.writeWith(Mono.just(buffer));
                });
    }

    /**
     * Resolve the client identifier from the request.
     * Checks {@code X-Forwarded-For}, then {@code X-Real-IP}, then falls
     * back to the TCP remote address.
     */
    private String resolveClientId(ServerHttpRequest request) {
        // X-Forwarded-For (first entry = original client)
        String xff = request.getHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }

        // X-Real-IP
        String realIp = request.getHeaders().getFirst("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return realIp.trim();
        }

        // Remote address
        return Optional.ofNullable(request.getRemoteAddress())
                .map(InetSocketAddress::getAddress)
                .map(InetAddress::getHostAddress)
                .orElse("unknown");
    }

    /**
     * Normalise the request path into a bucket group.
     * e.g. "/api/public/users/123" → "/api/public"
     */
    private String normalisePath(String path) {
        String[] segments = path.split("/");
        if (segments.length >= 3) {
            return "/" + segments[1] + "/" + segments[2];
        }
        return path;
    }

    /**
     * Run before other filters so rate limiting is enforced first.
     */
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
