package com.businessflow.auth;

import com.businessflow.auth.util.JwtService;
import com.businessflow.auth.util.JwtAuthenticationFilter;
import io.jsonwebtoken.SignatureAlgorithm;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.*;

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
        assertTrue(jwtService.validateToken(token));
        assertEquals("admin", jwtService.verify(token).username());
    }

    @Test
    void rejectsSignedClaimsWithoutIdentityExpirationOrValidRoles() {
        var service = new JwtService(SECRET, 60_000);
        Date now = new Date();
        Date expires = new Date(now.getTime() + 60_000);
        assertFalse(service.validateToken(signed(null, now, expires, List.of("ADMIN"))));
        assertFalse(service.validateToken(signed("fixture", null, expires, List.of("ADMIN"))));
        assertFalse(service.validateToken(signed("fixture", now, null, List.of("ADMIN"))));
        assertFalse(service.validateToken(signed("fixture", now, expires, List.of("ADMIN", 7))));
        assertFalse(service.validateToken(signed("fixture", now, expires, List.of("ADMIN", "AUDITOR"))));
        assertFalse(service.validateToken(signed("fixture", now, expires, List.of())));
    }

    @Test
    void profileRejectsDeletedAccountAndStaleRolesWithoutServerError() throws Exception {
        var service = new JwtService(SECRET, 60_000);
        var users = mock(org.springframework.security.core.userdetails.UserDetailsService.class);
        var filter = new JwtAuthenticationFilter(service, users);
        Date now = new Date();
        String token = signed("fixture", now, new Date(now.getTime() + 60_000), List.of("ADMIN"));
        when(users.loadUserByUsername("fixture")).thenThrow(new UsernameNotFoundException("deleted"))
                .thenReturn(User.withUsername("fixture").password("unused").roles("USER").build())
                .thenReturn(User.withUsername("fixture").password("unused").roles("ADMIN").build());
        try {
            for (int n = 0; n < 3; n++) {
                SecurityContextHolder.clearContext();
                var request = new MockHttpServletRequest("GET", "/api/auth/me");
                request.addHeader("Authorization", "Bearer " + token);
                filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {});
                if (n < 2) assertNull(SecurityContextHolder.getContext().getAuthentication());
                else assertEquals("fixture", SecurityContextHolder.getContext().getAuthentication().getName());
            }
            verify(users, times(3)).loadUserByUsername("fixture");
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String signed(String subject, Date issued, Date expires, List<?> roles) {
        var builder = Jwts.builder().claim("roles", roles);
        if (subject != null) builder.setSubject(subject);
        if (issued != null) builder.setIssuedAt(issued);
        if (expires != null) builder.setExpiration(expires);
        return builder.signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)),
                SignatureAlgorithm.HS256).compact();
    }
}
