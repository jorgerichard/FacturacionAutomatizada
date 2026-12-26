package com.businessflow.gateway.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Set;

@Component
public class JwtAuthenticationFilter implements GlobalFilter, Ordered {

    private static final List<String> PUBLIC_PATHS = List.of(
            "/api/auth/login",
            "/api/health"
    );
    private static final Set<String> ALLOWED_ROLES = Set.of("ADMIN", "USER");

    private final Key signingKey;

    public JwtAuthenticationFilter(@Value("${jwt.secret}") String jwtSecret) {
        this.signingKey = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        HttpMethod method = exchange.getRequest().getMethod();

        if (HttpMethod.OPTIONS.equals(method)
                || isPublic(path)
                || path.equals("/actuator/health")) {
            return chain.filter(exchange);
        }

        String authorization = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            return unauthorized(exchange, "Token Bearer requerido");
        }

        String token = authorization.substring(7);
        try {
            var parsed = Jwts.parserBuilder()
                    .setSigningKey(signingKey)
                    .build()
                    .parseClaimsJws(token);
            var claims = parsed.getBody();
            Date issued = claims.getIssuedAt();
            Date expires = claims.getExpiration();
            long now = System.currentTimeMillis();
            if (!SignatureAlgorithm.HS256.getValue().equals(parsed.getHeader().getAlgorithm())
                    || claims.getSubject() == null || claims.getSubject().isBlank()
                    || issued == null || expires == null || !expires.after(issued)
                    || expires.getTime() <= now || issued.getTime() > now + 30_000) {
                return unauthorized(exchange, "Identidad JWT invalida");
            }
            Collection<?> tokenRoles = claims.get("roles", List.class);
            if (tokenRoles == null || tokenRoles.isEmpty()
                    || tokenRoles.stream().anyMatch(role -> !(role instanceof String) || !ALLOWED_ROLES.contains(role))) {
                return forbidden(exchange);
            }
            Set<String> roles = tokenRoles.stream()
                    .map(String.class::cast)
                    .collect(java.util.stream.Collectors.toSet());
            if (!ALLOWED_ROLES.containsAll(roles) || roles.isEmpty()) {
                return forbidden(exchange);
            }
            boolean readRequest = HttpMethod.GET.equals(method) || HttpMethod.HEAD.equals(method);
            boolean authorized = roles.contains("ADMIN")
                    || (readRequest && roles.contains("USER"));
            if (!authorized) {
                return forbidden(exchange);
            }
        } catch (RuntimeException ex) {
            return unauthorized(exchange, "Token JWT invalido o expirado");
        }
        return chain.filter(exchange);
    }

    private boolean isPublic(String path) {
        return PUBLIC_PATHS.contains(path);
    }

    private Mono<Void> forbidden(ServerWebExchange exchange) {
        exchange.getResponse().setStatusCode(HttpStatus.FORBIDDEN);
        exchange.getResponse().getHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
        byte[] bytes = "{\"error\":\"Permisos insuficientes\"}".getBytes(StandardCharsets.UTF_8);
        return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
    }

    private Mono<Void> unauthorized(ServerWebExchange exchange, String message) {
        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
        exchange.getResponse().getHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
        byte[] bytes = ("{\"error\":\"" + message + "\"}").getBytes(StandardCharsets.UTF_8);
        return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(bytes)));
    }

    @Override
    public int getOrder() {
        return -100;
    }
}
