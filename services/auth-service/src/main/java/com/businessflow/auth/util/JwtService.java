package com.businessflow.auth.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.security.Key;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Set;

@Service
public class JwtService {

    private static final Set<String> ALLOWED_ROLES = Set.of("ADMIN", "USER");
    private final Key signingKey;
    private final long expirationMs;

    public JwtService(@Value("${jwt.secret}") String jwtSecret,
                      @Value("${jwt.expiration-ms}") long expirationMs) {
        this.signingKey = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        this.expirationMs = expirationMs;
    }

    public String generateToken(Authentication authentication) {
        Date now = new Date();
        Date expiration = new Date(now.getTime() + expirationMs);

        return Jwts.builder()
                .setSubject(authentication.getName())
                .claim("roles", authentication.getAuthorities().stream()
                        .map(authority -> authority.getAuthority().replaceFirst("^ROLE_", ""))
                        .toList())
                .setIssuedAt(now)
                .setExpiration(expiration)
                .signWith(signingKey, SignatureAlgorithm.HS256)
                .compact();
    }

    public Identity verify(String token) {
        var parsed = Jwts.parserBuilder().setSigningKey(signingKey).build().parseClaimsJws(token);
        Claims claims = parsed.getBody();
        Date issued = claims.getIssuedAt();
        Date expires = claims.getExpiration();
        long now = System.currentTimeMillis();
        if (!SignatureAlgorithm.HS256.getValue().equals(parsed.getHeader().getAlgorithm())
                || claims.getSubject() == null || claims.getSubject().isBlank()
                || issued == null || expires == null || !expires.after(issued)
                || expires.getTime() <= now || issued.getTime() > now + 30_000) {
            throw new IllegalArgumentException("Identidad JWT inválida");
        }
        List<?> rawRoles = claims.get("roles", List.class);
        if (rawRoles == null || rawRoles.isEmpty()
                || rawRoles.stream().anyMatch(role -> !(role instanceof String) || !ALLOWED_ROLES.contains(role))) {
            throw new IllegalArgumentException("Roles JWT inválidos");
        }
        List<String> roles = rawRoles.stream().map(String.class::cast).distinct().toList();
        return new Identity(claims.getSubject(), roles);
    }

    public String getUsername(String token) {
        return verify(token).username();
    }

    public List<String> getRoles(String token) {
        return verify(token).roles();
    }

    public boolean validateToken(String token) {
        try {
            verify(token);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    public record Identity(String username, List<String> roles) {}
}
