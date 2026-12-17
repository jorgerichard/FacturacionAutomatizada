package com.businessflow.receipt;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import com.businessflow.receipt.model.Receipt;
import com.businessflow.receipt.integration.InvoicePaidListener;
import com.businessflow.receipt.repository.ReceiptRepository;
import com.businessflow.receipt.service.ReceiptEmailService;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import com.businessflow.receipt.integration.BillingIntegrationClient;
import com.businessflow.receipt.integration.CustomerIntegrationClient;
import com.businessflow.receipt.integration.RabbitEventPublisher;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ReceiptServiceApplicationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private InvoicePaidListener paidListener;

    @Autowired
    private ReceiptRepository receipts;

    @MockBean
    private ReceiptEmailService receiptEmailService;

    @MockBean
    private BillingIntegrationClient billingIntegrationClient;

    @MockBean
    private CustomerIntegrationClient customerIntegrationClient;

    @MockBean
    private RabbitEventPublisher rabbitEventPublisher;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        when(billingIntegrationClient.validateInvoice("42")).thenReturn(true);
    }

    @Test
    void healthEndpointReturnsServiceInfo() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/health", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("receipt-service");
    }

    @Test
    void canCreateAndListReceipts() {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Content-Type", "application/json");

        Map<String, Object> payload = Map.of(
                "invoiceId", "42",
                "customerId", "CUST-1",
                "amount", 1250.50,
                "currency", "PEN",
                "notes", "Prueba de integración"
        );

        ResponseEntity<Map> createResponse = restTemplate.exchange(
                "/api/receipts",
                HttpMethod.POST,
                new HttpEntity<>(payload, headers),
                Map.class
        );

        assertThat(createResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createResponse.getBody()).containsKey("id");
        assertThat(createResponse.getBody().get("invoiceId")).isEqualTo("42");

        ResponseEntity<Receipt[]> listResponse = restTemplate.getForEntity("/api/receipts", Receipt[].class);
        assertThat(listResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(listResponse.getBody()).isNotNull();
        assertThat(listResponse.getBody()).isNotEmpty();
        String receiptId = String.valueOf(createResponse.getBody().get("id"));
        ResponseEntity<Receipt> getResponse = restTemplate.getForEntity("/api/receipts/" + receiptId, Receipt.class);
        assertThat(getResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getResponse.getBody()).isNotNull();
        assertThat(getResponse.getBody().getInvoiceId()).isEqualTo("42");
    }

    @Test
    void ignoresLegacyCreationEventsAndDeduplicatesConfirmedPaymentsWithoutEmail() {
        Map<String, Object> event = Map.of("eventType", "INVOICE_PAID",
                "invoiceId", 527, "invoiceNumber", "FAC-00527", "customerId", 7,
                "customerName", "Cliente de prueba", "total", 24000, "currency", "CLP",
                "confirmedAt", "2026-12-17T12:00:00Z");
        assertThatThrownBy(() -> paidListener.handleInvoicePaid(Map.of("eventType", "INVOICE_CREATED")))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(receipts.findAll()).noneMatch(receipt -> "527".equals(receipt.getInvoiceId()));

        paidListener.handleInvoicePaid(event);
        paidListener.handleInvoicePaid(event);
        assertThat(receipts.findAll().stream().filter(receipt -> "527".equals(receipt.getInvoiceId())))
                .singleElement().satisfies(receipt -> {
                    assertThat(receipt.getCustomerId()).isEqualTo("7");
                    assertThat(receipt.getAmount()).isEqualTo(24000.0);
                    assertThat(receipt.getCurrency()).isEqualTo("CLP");
                });
        verify(rabbitEventPublisher).publishReceiptCreated(argThat(receipt -> "527".equals(receipt.getInvoiceId())));
        verifyNoInteractions(receiptEmailService);
    }
}
