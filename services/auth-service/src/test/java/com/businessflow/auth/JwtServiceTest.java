package com.businessflow.auth;

import com.businessflow.auth.util.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JwtServiceTest {

    private static final String SECRET = "auth-test-signing-key-with-at-least-32-bytes";

    @Test
    void includesNormalizedRolesForGatewayAuthorization() {
        JwtService jwtService = new JwtService(SECRET, 60_000);
        var authentication = new UsernamePasswordAuthenticationToken(
                "admin",
                "ignored",
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
        );

        String token = jwtService.generateToken(authentication);
        Claims claims = Jwts.parserBuilder()
                .setSigningKey(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .build()
                .parseClaimsJws(token)
                .getBody();

        assertEquals(List.of("ADMIN"), claims.get("roles", List.class));
    }
}
