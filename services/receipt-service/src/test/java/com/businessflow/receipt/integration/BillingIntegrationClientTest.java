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
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class BillingIntegrationClientTest {

    private static final String BILLING_URL = "http://billing.test";
    private RestTemplate restTemplate;
    private MockRestServiceServer server;
    private BillingIntegrationClient client;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplateBuilder().build();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        client = new BillingIntegrationClient(restTemplate, BILLING_URL);
    }

    @Test
    void readsOnlyCanonicalPaidInvoiceSource() {
        server.expect(requestTo(BILLING_URL + "/api/invoices/42/receipt-source"))
                .andExpect(method(HttpMethod.GET))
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
    void reportsMissingAndUnpaidInvoicesWithoutCreatingReceipt() {
        server.expect(requestTo(BILLING_URL + "/api/invoices/42/receipt-source"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(BILLING_URL + "/api/invoices/43/receipt-source"))
                .andRespond(withStatus(HttpStatus.CONFLICT));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> client.requireReceiptSource("42")).getStatusCode());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> client.requireReceiptSource("43")).getStatusCode());
        server.verify();
    }

    @Test
    void preservesUnavailableStatusAndRejectsInvalidResponseAndIds() {
        server.expect(requestTo(BILLING_URL + "/api/invoices/42/receipt-source"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo(BILLING_URL + "/api/invoices/43/receipt-source"))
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
