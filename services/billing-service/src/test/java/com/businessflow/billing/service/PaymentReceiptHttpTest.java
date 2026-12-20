package com.businessflow.billing.service;

import com.businessflow.billing.entity.InvoiceSequenceEntity;
import com.businessflow.billing.integration.CustomerIntegrationClient;
import com.businessflow.billing.integration.InvoiceEventPublisher;
import com.businessflow.billing.integration.PaymentReceiptOutboxPublisher;
import com.businessflow.billing.repository.InvoiceSequenceRepository;
import com.businessflow.billing.repository.PaymentReceiptEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentReceiptHttpTest {
    @Autowired private TestRestTemplate http;
    @Autowired private InvoiceSequenceRepository sequences;
    @Autowired private PaymentReceiptEventRepository events;

    @MockBean private CustomerIntegrationClient customerClient;
    @MockBean private InvoiceEventPublisher creationPublisher;
    @MockBean private PaymentReceiptOutboxPublisher outboxPublisher;

    @Test
    void createsOneDurableRequestOnlyAfterBillingMarksInvoicePaid() {
        sequences.saveAndFlush(new InvoiceSequenceEntity("invoice", 1L));
        when(customerClient.findById(7L)).thenReturn(
                new CustomerIntegrationClient.Customer(7L, "Cliente", "1-9", "cliente@example.test"));
        var created = http.postForEntity("/api/invoices", Map.of("customerId", 7, "total", 1250), Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var id = ((Number) created.getBody().get("id")).longValue();
        assertThat(created.getBody().get("paymentStatus")).isEqualTo("Pendiente");
        assertThat(events.findById(id)).isEmpty();

        var paymentPath = "/api/invoices/" + id + "/payment-status";
        for (String invalid : new String[]{"", "Aprobada"}) {
            var rejected = http.exchange(paymentPath, HttpMethod.PUT,
                    new HttpEntity<>(Map.of("paymentStatus", invalid)), Map.class);
            assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(http.getForObject("/api/invoices/" + id, Map.class).get("paymentStatus"))
                    .isEqualTo("Pendiente");
            assertThat(events.findById(id)).isEmpty();
        }

        var responses = IntStream.range(0, 3).mapToObj(i -> CompletableFuture.supplyAsync(() -> http.exchange(
                paymentPath, HttpMethod.PUT,
                new HttpEntity<>(Map.of("paymentStatus", "Pagada")), Map.class))).toList();
        responses.forEach(response -> assertThat(response.join().getStatusCode()).isEqualTo(HttpStatus.OK));
        assertThat(events.count()).isEqualTo(1);
        assertThat(events.findById(id)).hasValueSatisfying(event -> assertThat(event.getCustomerId()).isEqualTo(7L));
        assertThat(http.getForObject("/api/invoices/" + id, Map.class).get("paymentStatus")).isEqualTo("Pagada");
    }
}
