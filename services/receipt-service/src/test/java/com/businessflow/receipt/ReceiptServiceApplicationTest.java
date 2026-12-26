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
import com.businessflow.receipt.integration.PaymentEventQuarantine;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import com.businessflow.receipt.integration.BillingIntegrationClient;
import com.businessflow.receipt.integration.CustomerIntegrationClient;
import com.businessflow.receipt.integration.RabbitEventPublisher;
import java.util.Map;
import java.math.BigDecimal;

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

    @MockBean
    private PaymentEventQuarantine quarantine;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        var source42 = new BillingIntegrationClient.ReceiptSource(42L, "FAC-00042", 7L, "Cliente QA",
                new BigDecimal("1250.50"), "CLP", java.time.Instant.parse("2026-12-17T12:00:00Z"));
        when(billingIntegrationClient.requireReceiptSource("42")).thenReturn(source42);
        when(billingIntegrationClient.requirePaymentEventSource("42")).thenReturn(source42);
        when(billingIntegrationClient.requirePaymentEventSource("527")).thenReturn(
                new BillingIntegrationClient.ReceiptSource(527L, "FAC-00527", 7L, "Cliente de prueba",
                        new BigDecimal("24000"), "CLP", java.time.Instant.parse("2026-12-17T12:00:00Z")));
        when(billingIntegrationClient.requirePaymentEventSource("528")).thenReturn(
                new BillingIntegrationClient.ReceiptSource(528L, "FAC-00528", 7L, "Cliente QA",
                        new BigDecimal("999999999999999.9999"), "CLP", java.time.Instant.parse("2026-12-17T12:00:00Z")));
    }

    @Test
    void preservesFullDecimalEventAndRejectsConflictingProjection() {
        BigDecimal max = new BigDecimal("999999999999999.9999");
        Map<String, Object> event = Map.of("eventType", "INVOICE_PAID",
                "invoiceId", 528, "invoiceNumber", "FAC-00528", "customerId", 7,
                "customerName", "Cliente QA", "total", max, "totalExact", max.toPlainString(),
                "currency", "CLP", "confirmedAt", "2026-12-17T12:00:00Z");
        paidListener.handleInvoicePaid(event);
        paidListener.handleInvoicePaid(event);
        assertThat(receipts.findAll().stream().filter(row -> "528".equals(row.getInvoiceId())))
                .singleElement().satisfies(row -> assertThat(row.getAmount()).isEqualByComparingTo(max));
        var conflicting = new java.util.HashMap<>(event);
        conflicting.put("totalExact", "999999999999999.9998");
        paidListener.handleInvoicePaid(conflicting);
        verify(quarantine).store(conflicting, "INVALID_EVENT");
        verifyNoInteractions(receiptEmailService);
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
                "customerId", "7",
                "amount", 1250.50,
                "currency", "CLP",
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
        assertThat(createResponse.getBody().get("customerId")).isEqualTo("7");
        assertThat(createResponse.getBody().get("customerName")).isEqualTo("Cliente QA");
        assertThat(createResponse.getBody().get("notes")).isEqualTo("Comprobante interno de pago de factura FAC-00042");

        for (Map<String,Object> wrong : java.util.List.<Map<String,Object>>of(
                Map.of("invoiceId","42","customerId","9"), Map.of("invoiceId","42","amount",0),
                Map.of("invoiceId","42","amount",9999),
                Map.of("invoiceId","42","amount",new java.math.BigDecimal("1250.50000000000001")),
                Map.of("invoiceId","42","currency","PEN"))) {
            assertThat(restTemplate.postForEntity("/api/receipts", wrong, Map.class).getStatusCode())
                    .isEqualTo(HttpStatus.CONFLICT);
        }
        var repeated = restTemplate.postForEntity("/api/receipts", Map.of("invoiceId","42"), Map.class);
        assertThat(repeated.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(repeated.getBody().get("id")).isEqualTo(createResponse.getBody().get("id"));
        paidListener.handleInvoicePaid(Map.of("eventType","INVOICE_PAID","invoiceId",42,
                "invoiceNumber","FAC-00042","customerId",7,"customerName","Cliente QA",
                "total",1250.50,"currency","CLP","confirmedAt","2026-12-17T12:00:00Z"));
        assertThat(receipts.findAll().stream().filter(r -> "42".equals(r.getInvoiceId()))).hasSize(1);
        verify(rabbitEventPublisher).publishReceiptCreated(argThat(row -> "42".equals(row.getInvoiceId())));
        String protectedPath = "/api/receipts/" + repeated.getBody().get("id");
        assertThat(restTemplate.exchange(protectedPath, HttpMethod.PUT,
                new HttpEntity<>(Map.of("invoiceId","42","amount",9999)), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(restTemplate.exchange(protectedPath, HttpMethod.DELETE, HttpEntity.EMPTY, Void.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        verifyNoInteractions(receiptEmailService);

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
    void refusesToCreateSecondReceiptForLegacyInvoice() {
        var historical = new Receipt("43", "7", new BigDecimal("1250.50"), "CLP", "Histórica");
        historical.setStatus("VALIDATED");
        receipts.saveAndFlush(historical);
        when(billingIntegrationClient.requireReceiptSource("43")).thenReturn(
                new BillingIntegrationClient.ReceiptSource(43L, "FAC-00043", 7L, "Cliente QA",
                        new BigDecimal("1250.50"), "CLP", java.time.Instant.parse("2026-12-17T12:00:00Z")));
        assertThat(restTemplate.postForEntity("/api/receipts", Map.of("invoiceId","43"), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(receipts.findAll().stream().filter(r -> "43".equals(r.getInvoiceId()))).hasSize(1);
        verifyNoInteractions(receiptEmailService);
    }

    @Test
    void ignoresLegacyCreationEventsAndDeduplicatesConfirmedPaymentsWithoutEmail() {
        Map<String, Object> event = Map.of("eventType", "INVOICE_PAID",
                "invoiceId", 527, "invoiceNumber", "FAC-00527", "customerId", 7,
                "customerName", "Cliente de prueba", "total", 24000, "currency", "CLP",
                "confirmedAt", "2026-12-17T12:00:00Z");
        var legacyEvent = Map.<String, Object>of("eventType", "INVOICE_CREATED");
        paidListener.handleInvoicePaid(legacyEvent);
        verify(quarantine).store(legacyEvent, "INVALID_EVENT");
        assertThat(receipts.findAll()).noneMatch(receipt -> "527".equals(receipt.getInvoiceId()));

        paidListener.handleInvoicePaid(event);
        paidListener.handleInvoicePaid(event);
        assertThat(receipts.findAll().stream().filter(receipt -> "527".equals(receipt.getInvoiceId())))
                .singleElement().satisfies(receipt -> {
                    assertThat(receipt.getCustomerId()).isEqualTo("7");
                    assertThat(receipt.getAmount()).isEqualByComparingTo("24000.0000");
                    assertThat(receipt.getCurrency()).isEqualTo("CLP");
                });
        verify(rabbitEventPublisher).publishReceiptCreated(argThat(receipt -> "527".equals(receipt.getInvoiceId())));
        verifyNoInteractions(receiptEmailService);
    }
}
