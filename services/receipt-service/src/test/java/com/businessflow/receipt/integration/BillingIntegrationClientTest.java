package com.businessflow.receipt.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class BillingIntegrationClientTest {

    private static final String BILLING_URL = "http://billing.test";
    private static final String TOKEN = "synthetic-receipt-billing-credential-2026";
    private RestTemplate restTemplate;
    private MockRestServiceServer server;
    private BillingIntegrationClient client;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplateBuilder().build();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        client = new BillingIntegrationClient(restTemplate, BILLING_URL, TOKEN);
    }

    @Test
    void readsOnlyCanonicalPaidInvoiceSource() {
        server.expect(requestTo(BILLING_URL + "/internal/invoices/42/receipt-source"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-BusinessFlow-Receipt-Token", TOKEN))
                .andRespond(withSuccess("""
                        {"invoiceId":42,"invoiceNumber":"FAC-00042","customerId":7,"customerName":"Cliente",
                         "total":1250.5,"currency":"CLP","confirmedAt":"2026-12-17T12:00:00Z"}
                        """, MediaType.APPLICATION_JSON));
        var source = client.requireReceiptSource("42");
        assertEquals(7L, source.customerId());
        assertEquals(0, new java.math.BigDecimal("1250.5").compareTo(source.total()));
        server.verify();
    }

    @Test
    void eventVerificationUsesSeparateRecordedPaymentSourceAndDedicatedToken() {
        server.expect(requestTo(BILLING_URL + "/internal/invoices/42/payment-event-source"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-BusinessFlow-Receipt-Token", TOKEN))
                .andRespond(withSuccess("""
                        {"invoiceId":42,"invoiceNumber":"FAC-00042","customerId":7,"customerName":"Cliente",
                         "total":1250.5,"currency":"CLP","confirmedAt":"2026-12-17T12:00:00Z"}
                        """, MediaType.APPLICATION_JSON));
        assertEquals(42L, client.requirePaymentEventSource("42").invoiceId());
        server.verify();
    }

    @Test
    void reportsMissingAndUnpaidInvoicesWithoutCreatingReceipt() {
        server.expect(requestTo(BILLING_URL + "/internal/invoices/42/receipt-source"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(BILLING_URL + "/internal/invoices/43/receipt-source"))
                .andRespond(withStatus(HttpStatus.CONFLICT));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> client.requireReceiptSource("42")).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> client.requireReceiptSource("43")).getStatusCode());
        server.verify();
    }

    @Test
    void missingOrRejectedInternalCredentialNeverCreatesSource() {
        var unconfigured = new BillingIntegrationClient(restTemplate, BILLING_URL, "");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> unconfigured.requireReceiptSource("42")).getStatusCode());
        server.expect(requestTo(BILLING_URL + "/internal/invoices/42/receipt-source"))
                .andExpect(header("X-BusinessFlow-Receipt-Token", TOKEN))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertEquals(HttpStatus.BAD_GATEWAY, assertThrows(ResponseStatusException.class,
                () -> client.requireReceiptSource("42")).getStatusCode());
        server.verify();
    }

    @Test
    void transportDoesNotFollowRedirectWithInternalCredential() throws Exception {
        var local = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var followed = new java.util.concurrent.atomic.AtomicBoolean();
        local.createContext("/internal/invoices/42/receipt-source", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", "/unexpected");
                exchange.sendResponseHeaders(302, -1);
            }
        });
        local.createContext("/unexpected", exchange -> {
            try (exchange) {
                followed.set(true);
                exchange.sendResponseHeaders(200, -1);
            }
        });
        local.start();
        try {
            var real = new BillingIntegrationClient(new RestTemplateBuilder(),
                    "http://127.0.0.1:" + local.getAddress().getPort(), TOKEN);
            assertEquals(HttpStatus.BAD_GATEWAY, assertThrows(ResponseStatusException.class,
                    () -> real.requireReceiptSource("42")).getStatusCode());
            org.junit.jupiter.api.Assertions.assertFalse(followed.get());
        } finally {
            local.stop(0);
        }
    }

    @Test
    void preservesUnavailableStatusAndRejectsInvalidResponseAndIds() {
        server.expect(requestTo(BILLING_URL + "/internal/invoices/42/receipt-source"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo(BILLING_URL + "/internal/invoices/43/receipt-source"))
                .andRespond(withSuccess("{\"invoiceId\":42}", MediaType.APPLICATION_JSON));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                () -> client.requireReceiptSource("42")).getStatusCode());
        assertEquals(HttpStatus.BAD_GATEWAY, assertThrows(ResponseStatusException.class,
                () -> client.requireReceiptSource("43")).getStatusCode());
        for (String invalidId : new String[]{"FAC-00042","0","-1"}) {
            assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                    () -> client.requireReceiptSource(invalidId)).getStatusCode());
        }
        server.verify();
    }
}
