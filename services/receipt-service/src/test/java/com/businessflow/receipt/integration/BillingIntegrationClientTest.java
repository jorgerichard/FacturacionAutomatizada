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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
    void checksInvoiceByIdInsteadOfCheckingBillingHealth() {
        server.expect(requestTo(BILLING_URL + "/api/invoices/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("{\"id\":42}", MediaType.APPLICATION_JSON));

        assertTrue(client.validateInvoice("42"));
        server.verify();
    }

    @Test
    void reportsMissingInvoiceWithoutCreatingReceipt() {
        server.expect(requestTo(BILLING_URL + "/api/invoices/42"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertFalse(client.validateInvoice("42"));
        server.verify();
    }

    @Test
    void preservesBillingUnavailableStatusAndRejectsNonNumericIds() {
        server.expect(requestTo(BILLING_URL + "/api/invoices/42"))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        ResponseStatusException unavailable = assertThrows(
                ResponseStatusException.class,
                () -> client.validateInvoice("42")
        );
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, unavailable.getStatusCode());

        ResponseStatusException invalidId = assertThrows(
                ResponseStatusException.class,
                () -> client.validateInvoice("FAC-00042")
        );
        assertEquals(HttpStatus.BAD_REQUEST, invalidId.getStatusCode());
        server.verify();
    }
}
