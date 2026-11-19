package com.businessflow.gateway.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtAuthenticationFilterTest {

    private static final String TEST_SECRET = "gateway-test-signing-key-with-at-least-32-bytes";
    private JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        filter = new JwtAuthenticationFilter(TEST_SECRET);
    }

    @Test
    void rejectsMissingAndInvalidTokens() {
        assertStatus(HttpMethod.GET, null, HttpStatus.UNAUTHORIZED);
        assertStatus(HttpMethod.GET, "invalid", HttpStatus.UNAUTHORIZED);
    }

    @Test
    void usersCanReadButCannotWrite() {
        assertAllowed(HttpMethod.GET, tokenFor("USER"));
        assertAllowed(HttpMethod.HEAD, tokenFor("USER"));
        assertStatus(HttpMethod.POST, tokenFor("USER"), HttpStatus.FORBIDDEN);
        assertStatus(HttpMethod.PUT, tokenFor("USER"), HttpStatus.FORBIDDEN);
        assertStatus(HttpMethod.PATCH, tokenFor("USER"), HttpStatus.FORBIDDEN);
        assertStatus(HttpMethod.DELETE, tokenFor("USER"), HttpStatus.FORBIDDEN);
    }

    @Test
    void adminsCanReadAndWrite() {
        assertAllowed(HttpMethod.GET, tokenFor("ADMIN"));
        assertAllowed(HttpMethod.POST, tokenFor("ADMIN"));
        assertAllowed(HttpMethod.PUT, tokenFor("ADMIN"));
        assertAllowed(HttpMethod.PATCH, tokenFor("ADMIN"));
        assertAllowed(HttpMethod.DELETE, tokenFor("ADMIN"));
    }

    @Test
    void rejectsMissingOrUnsupportedRoles() {
        assertStatus(HttpMethod.GET, tokenFor(List.of()), HttpStatus.FORBIDDEN);
        assertStatus(HttpMethod.GET, tokenFor(List.of("AUDITOR")), HttpStatus.FORBIDDEN);
    }

    private void assertAllowed(HttpMethod method, String token) {
        AtomicBoolean forwarded = new AtomicBoolean();
        MockServerWebExchange exchange = exchange(method, token);
        GatewayFilterChain chain = ignored -> {
            forwarded.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertTrue(forwarded.get());
        assertNull(exchange.getResponse().getStatusCode());
    }

    private void assertStatus(HttpMethod method, String token, HttpStatus expected) {
        MockServerWebExchange exchange = exchange(method, token);
        AtomicBoolean forwarded = new AtomicBoolean();
        GatewayFilterChain chain = ignored -> {
            forwarded.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertEquals(expected, exchange.getResponse().getStatusCode());
        assertFalse(forwarded.get());
    }

    private MockServerWebExchange exchange(HttpMethod method, String token) {
        MockServerHttpRequest.BaseBuilder<?> request = MockServerHttpRequest.method(method, "/api/invoices");
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return MockServerWebExchange.from(request);
    }

    private String tokenFor(String role) {
        return tokenFor(List.of(role));
    }

    private String tokenFor(List<String> roles) {
        return Jwts.builder()
                .setSubject("test-user")
                .claim("roles", roles)
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8)),
                        SignatureAlgorithm.HS256)
                .compact();
    }
}
