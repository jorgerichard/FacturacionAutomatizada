package com.businessflow.config;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class JwtAuthenticationIntegrationTest {

    private static final String SECRET = "test-only-signing-key-not-for-runtime-2026";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void acceptsSignedUserRoleWithoutBackendUserRecord() throws Exception {
        mockMvc.perform(get("/api/customers")
                        .header("Authorization", "Bearer " + token("USER")))
                .andExpect(status().isOk());
    }

    @Test
    void rejectsUserRoleForAdministrativeWrite() throws Exception {
        mockMvc.perform(post("/api/customers")
                        .header("Authorization", "Bearer " + token("USER"))
                        .contentType("application/json")
                        .content("{\"name\":\"test\",\"rut\":\"1-9\",\"email\":\"test@example.test\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void malformedSignedIdentityAndRolesCannotReadOrWrite() throws Exception {
        Date now = new Date();
        Date expires = new Date(now.getTime() + 60_000);
        for (String malformed : List.of(
                signed(null, now, expires, List.of("ADMIN")),
                signed("fixture", null, expires, List.of("ADMIN")),
                signed("fixture", now, null, List.of("ADMIN")),
                signed("fixture", now, expires, List.of("ADMIN", 5)),
                signed("fixture", now, expires, List.of("ADMIN", "AUDITOR")),
                signed("fixture", now, expires, List.of()))) {
            mockMvc.perform(get("/api/customers").header("Authorization", "Bearer " + malformed))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/api/customers").header("Authorization", "Bearer " + malformed)
                    .contentType("application/json")
                    .content("{\"name\":\"invalid\",\"rut\":\"1-9\",\"email\":\"test@example.test\"}"))
                    .andExpect(status().isForbidden());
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

    private String token(String role) {
        return Jwts.builder()
                .setSubject("not-present-in-backend-user-table")
                .claim("roles", List.of(role))
                .setIssuedAt(new Date(System.currentTimeMillis()))
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)),
                        SignatureAlgorithm.HS256)
                .compact();
    }
}
