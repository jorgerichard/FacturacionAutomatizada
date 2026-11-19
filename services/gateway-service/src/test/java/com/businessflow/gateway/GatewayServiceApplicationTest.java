package com.businessflow.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
class GatewayServiceApplicationTest {

    private static final String TEST_JWT_SECRET = "gateway-test-signing-key-with-at-least-32-bytes";

    @DynamicPropertySource
    static void testProperties(DynamicPropertyRegistry registry) {
        registry.add("JWT_SECRET", () -> TEST_JWT_SECRET);
        registry.add("eureka.client.enabled", () -> false);
    }

    @Autowired
    private WebTestClient webTestClient;

    @Test
    void healthEndpointReturnsServiceInfo() {
        webTestClient.get()
                .uri("/api/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo("gateway-service running");
    }

    @Test
    void protectedEndpointRejectsMissingToken() {
        webTestClient.get()
                .uri("/api/invoices")
                .exchange()
                .expectStatus().isUnauthorized();
    }

    @Test
    void protectedEndpointRejectsInvalidToken() {
        webTestClient.get()
                .uri("/api/invoices")
                .headers(headers -> headers.setBearerAuth("invalid"))
                .exchange()
                .expectStatus().isUnauthorized();
    }

}
