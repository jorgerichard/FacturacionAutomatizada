package com.businessflow.inventory;

import java.math.BigDecimal;
import com.businessflow.entity.InventoryItemEntity;
import com.businessflow.repository.InventoryRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class InventoryMovementIntegrationTest {
    private static final String SECRET = "test-only-signing-key-not-for-runtime-2026";

    @Autowired private MockMvc mvc;
    @Autowired private InventoryRepository repository;

    @Test
    void persistsExactSkuEntryAndExitWithoutChangingSimilarItem() throws Exception {
        InventoryItemEntity exact = create(7);
        InventoryItemEntity similar = repository.save(new InventoryItemEntity(
                "Similar ficticio", exact.getSku() + "-MORE", 18, new BigDecimal("100")));

        move(exact.getSku(), "IN", "3", "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(exact.getId()))
                .andExpect(jsonPath("$.stock").value(10));
        assertThat(stock(exact)).isEqualTo(10);
        assertThat(stock(similar)).isEqualTo(18);

        move(exact.getSku(), "OUT", "10", "ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(0));
        assertThat(stock(exact)).isZero();
    }

    @Test
    void rejectsInvalidMissingDuplicateInsufficientAndOverflowWithoutMutation() throws Exception {
        InventoryItemEntity item = create(7);
        for (String invalid : List.of("0", "-1", "1.5", "2147483648", "\"2\"")) {
            move(item.getSku(), "IN", invalid, "ADMIN").andExpect(status().isBadRequest());
        }
        move(item.getSku(), "UNKNOWN", "2", "ADMIN").andExpect(status().isBadRequest());
        move(item.getSku() + "-ABSENT", "IN", "2", "ADMIN").andExpect(status().isNotFound());
        move(item.getSku().toLowerCase(java.util.Locale.ROOT), "IN", "2", "ADMIN")
                .andExpect(status().isNotFound());
        move(item.getSku(), "OUT", "8", "ADMIN")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Stock insuficiente para registrar la salida."));
        move(item.getSku(), "IN", "2147483647", "ADMIN").andExpect(status().isConflict());
        assertThat(stock(item)).isEqualTo(7);

        InventoryItemEntity duplicate = repository.save(new InventoryItemEntity(
                "Duplicado ficticio", item.getSku(), 17, new BigDecimal("100")));
        move(item.getSku(), "IN", "2", "ADMIN").andExpect(status().isConflict());
        assertThat(stock(item)).isEqualTo(7);
        assertThat(stock(duplicate)).isEqualTo(17);
    }

    @Test
    void rejectsNormalUserWithoutChangingStock() throws Exception {
        InventoryItemEntity item = create(7);
        move(item.getSku(), "IN", "2", "USER").andExpect(status().isForbidden());
        assertThat(stock(item)).isEqualTo(7);
    }

    @Test
    void twoConcurrentWithdrawalsCannotBothTakeTheSameStock() throws Exception {
        InventoryItemEntity item = create(7);
        var workers = Executors.newFixedThreadPool(2);
        var begin = new CountDownLatch(1);
        try {
            java.util.concurrent.Callable<Integer> withdraw = () -> {
                if (!begin.await(3, TimeUnit.SECONDS)) throw new IllegalStateException("Workers did not start");
                return move(item.getSku(), "OUT", "6", "ADMIN").andReturn().getResponse().getStatus();
            };
            var first = workers.submit(withdraw);
            var second = workers.submit(withdraw);
            begin.countDown();
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
            assertThat(stock(item)).isEqualTo(1);
        } finally {
            workers.shutdownNow();
        }
    }

    private InventoryItemEntity create(int stock) {
        return repository.save(new InventoryItemEntity(
                "Inventario ficticio", "INVENTORY-QA-" + UUID.randomUUID(), stock, new BigDecimal("100")));
    }

    private int stock(InventoryItemEntity item) {
        return repository.findById(item.getId()).orElseThrow().getStock();
    }

    private ResultActions move(String sku, String type, String jsonQuantity, String role) throws Exception {
        String jwt = Jwts.builder().setSubject("inventory-ci@example.test").claim("roles", List.of(role))
                .setIssuedAt(new Date(System.currentTimeMillis()))
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
        return mvc.perform(post("/api/inventory/movements")
                .header("Authorization", "Bearer " + jwt)
                .contentType("application/json")
                .content("{\"sku\":\"" + sku + "\",\"type\":\"" + type + "\",\"quantity\":" + jsonQuantity + "}"));
    }
}
