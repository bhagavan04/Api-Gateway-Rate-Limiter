package com.example.gateway.config;

import com.example.gateway.filter.RateLimiterFilter;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GatewayConfig {

    private final RateLimiterFilter rateLimiterFilter;

    public GatewayConfig(RateLimiterFilter rateLimiterFilter) {
        this.rateLimiterFilter = rateLimiterFilter;
    }

    /**
     * Programmatic route definitions.
     *
     * Every inbound request passes through the {@link RateLimiterFilter}
     * before being forwarded to the downstream service (here we just
     * forward to the embedded test controller via the "lb://" scheme-less URI).
     */
    @Bean
    public RouteLocator customRouteLocator(RouteLocatorBuilder builder) {
        return builder.routes()

                // ── Public API route ───────────────────────────────────
                .route("public-api", r -> r
                        .path("/api/public/**")
                        .filters(f -> f.filter(rateLimiterFilter))
                        .uri("forward:///internal/api/public"))

                // ── Private API route ──────────────────────────────────
                .route("private-api", r -> r
                        .path("/api/private/**")
                        .filters(f -> f.filter(rateLimiterFilter))
                        .uri("forward:///internal/api/private"))

                // ── Catch-all route ────────────────────────────────────
                .route("fallback", r -> r
                        .path("/api/**")
                        .filters(f -> f.filter(rateLimiterFilter))
                        .uri("forward:///internal/api"))

                .build();
    }
}
