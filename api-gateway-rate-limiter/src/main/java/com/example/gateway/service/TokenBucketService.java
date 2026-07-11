package com.example.gateway.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.Arrays;
import java.util.List;

/**
 * Token Bucket rate-limiting service backed by Redis.
 *
 * <p>Uses a Lua script executed atomically on Redis to implement the
 * token-bucket algorithm.  Each client (identified by a key) gets its
 * own bucket with a configurable capacity and refill rate.
 *
 * <h3>Algorithm</h3>
 * <ol>
 *   <li>Read current token count and last-refill timestamp from Redis.</li>
 *   <li>Calculate how many tokens to add based on elapsed time × refill rate.</li>
 *   <li>If the bucket has ≥ 1 token, consume one and allow the request.</li>
 *   <li>Otherwise reject (return 0).</li>
 * </ol>
 */
@Service
public class TokenBucketService {

    private static final Logger log = LoggerFactory.getLogger(TokenBucketService.class);

    private final ReactiveStringRedisTemplate redisTemplate;

    /**
     * Lua script that runs atomically inside Redis.
     *
     * <p>KEYS[1] = bucket key (e.g. "rate_limit:192.168.1.1")
     * <p>ARGV[1] = bucket capacity
     * <p>ARGV[2] = refill rate (tokens / second)
     * <p>ARGV[3] = current epoch time in microseconds
     * <p>ARGV[4] = initial token count (used on first request)
     *
     * <p>Returns: { allowed (0|1), remaining_tokens }
     */
    private static final String LUA_SCRIPT = """
            local key          = KEYS[1]
            local capacity     = tonumber(ARGV[1])
            local refill_rate  = tonumber(ARGV[2])
            local now          = tonumber(ARGV[3])
            local initial      = tonumber(ARGV[4])

            local bucket = redis.call('hmget', key, 'tokens', 'last_refill')
            local tokens      = tonumber(bucket[1])
            local last_refill = tonumber(bucket[2])

            -- First request: initialise the bucket
            if tokens == nil then
                tokens      = initial
                last_refill = now
            end

            -- Refill tokens based on elapsed time
            local elapsed   = math.max(0, now - last_refill)
            local new_tokens = math.floor(elapsed * refill_rate / 1000000)
            tokens           = math.min(capacity, tokens + new_tokens)

            -- Update last_refill only if we actually added tokens
            if new_tokens > 0 then
                last_refill = now
            end

            local allowed   = 0
            local remaining = tokens

            if tokens >= 1 then
                tokens    = tokens - 1
                remaining = tokens
                allowed   = 1
            end

            redis.call('hmset', key, 'tokens', tokens, 'last_refill', last_refill)
            redis.call('expire', key, math.ceil(capacity / refill_rate) + 10)

            return { allowed, remaining }
            """;

    private final RedisScript<List> script;

    public TokenBucketService(ReactiveStringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.script = RedisScript.of(LUA_SCRIPT, List.class);
    }

    /**
     * Try to consume one token from the bucket identified by {@code key}.
     *
     * @param key           unique identifier for the bucket (e.g. client IP)
     * @param capacity      maximum tokens the bucket can hold
     * @param refillRate    tokens added per second
     * @param initialTokens tokens available on first request
     * @return a {@link RateLimitResult} indicating whether the request is allowed
     */
    public Mono<RateLimitResult> tryConsume(String key, int capacity, int refillRate, int initialTokens) {

        long nowMicros = System.currentTimeMillis() * 1000;

        List<String> keys = List.of(key);
        List<String> args = Arrays.asList(
                String.valueOf(capacity),
                String.valueOf(refillRate),
                String.valueOf(nowMicros),
                String.valueOf(initialTokens)
        );

        return redisTemplate.execute(script, keys, args)
                .next()
                .map(result -> {
                    @SuppressWarnings("unchecked")
                    List<Long> values = (List<Long>) result;
                    boolean allowed = values.get(0) == 1L;
                    long remaining = values.get(1);

                    log.debug("Rate limit check [key={}]: allowed={}, remaining={}/{}",
                            key, allowed, remaining, capacity);

                    return new RateLimitResult(allowed, remaining, capacity);
                })
                .defaultIfEmpty(new RateLimitResult(true, capacity, capacity));
    }

    /**
     * Result of a rate-limit check.
     */
    public record RateLimitResult(boolean allowed, long remainingTokens, int capacity) {
    }
}
