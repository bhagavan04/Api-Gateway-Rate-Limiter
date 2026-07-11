package com.example.gateway.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Lightweight downstream controller that simulates backend API
 * endpoints for testing the rate limiter.
 */
@RestController
@RequestMapping("/internal/api")
public class TestController {

    // ── Public endpoints ───────────────────────────────────────────

    @GetMapping("/public/health")
    public Mono<ResponseEntity<Map<String, Object>>> publicHealth() {
        return Mono.just(ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "public-api",
                "timestamp", Instant.now().toString()
        )));
    }

    @GetMapping("/public/data")
    public Mono<ResponseEntity<Map<String, Object>>> publicData() {
        return Mono.just(ResponseEntity.ok(Map.of(
                "id", UUID.randomUUID().toString(),
                "message", "This is public data — no auth required.",
                "timestamp", Instant.now().toString()
        )));
    }

    @GetMapping("/public/users/{id}")
    public Mono<ResponseEntity<Map<String, Object>>> getPublicUser(
            @PathVariable String id) {
        return Mono.just(ResponseEntity.ok(Map.of(
                "userId", id,
                "name", "User " + id,
                "tier", "free",
                "timestamp", Instant.now().toString()
        )));
    }

    // ── Private endpoints ──────────────────────────────────────────

    @GetMapping("/private/health")
    public Mono<ResponseEntity<Map<String, Object>>> privateHealth() {
        return Mono.just(ResponseEntity.ok(Map.of(
                "status", "UP",
                "service", "private-api",
                "timestamp", Instant.now().toString()
        )));
    }

    @GetMapping("/private/secret")
    public Mono<ResponseEntity<Map<String, Object>>> privateSecret() {
        return Mono.just(ResponseEntity.ok(Map.of(
                "secret", "classified-" + UUID.randomUUID().toString().substring(0, 8),
                "message", "This is a protected resource.",
                "timestamp", Instant.now().toString()
        )));
    }

    // ── Fallback ───────────────────────────────────────────────────

    @GetMapping("/info")
    public Mono<ResponseEntity<Map<String, Object>>> info() {
        return Mono.just(ResponseEntity.ok(Map.of(
                "application", "API Gateway Rate Limiter",
                "version", "1.0.0",
                "algorithm", "Token Bucket",
                "backend", "Redis",
                "timestamp", Instant.now().toString()
        )));
    }
}
