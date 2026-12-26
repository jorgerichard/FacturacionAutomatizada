package com.businessflow.salesaudit;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SalesAuditPublisherTest {
    private static final String ID = "00000000-0000-4000-8000-000000000018";
    private final SalesConfirmedOutboxRepository repo = mock(SalesConfirmedOutboxRepository.class);
    @SuppressWarnings("unchecked")
    private final KafkaTemplate<String, String> kafka = mock(KafkaTemplate.class);
    private final ObjectMapper json = new ObjectMapper();
    private final SalesAuditPublisher publisher = new SalesAuditPublisher(repo, kafka, json);

    @Test
    void retainsFailureAndRetriesTheSameEventThenMarksOnlyAfterAcknowledgement() throws Exception {
        var event = new SalesConfirmedOutboxEvent(ID, 18L, 27L, 3, LocalDateTime.parse("2026-12-20T12:00:00"));
        when(repo.findFirstBySentAtIsNullOrderByOccurredAtAscEventIdAsc()).thenReturn(Optional.of(event));
        var failed = CompletableFuture.<SendResult<String, String>>failedFuture(new IllegalStateException());
        var acknowledged = CompletableFuture.<SendResult<String, String>>completedFuture(null);
        when(kafka.send(eq("businessflow.ventas.v1"), eq("18"), anyString())).thenReturn(failed, acknowledged);

        publisher.publishPending();
        verify(repo, never()).markSent(anyString(), any());
        publisher.publishPending();
        verify(repo, times(1)).markSent(eq(ID), any(LocalDateTime.class));

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(kafka, times(2)).send(eq("businessflow.ventas.v1"), eq("18"), body.capture());
        assertThat(body.getAllValues()).hasSize(2).allMatch(body.getValue()::equals);
        var decoded = json.readTree(body.getValue());
        Set<String> fields = new HashSet<>();
        decoded.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactlyInAnyOrder("eventType", "schemaVersion", "eventId", "ventaId",
                "productId", "quantity", "occurredAt");
        assertThat(decoded.get("eventType").asText()).isEqualTo("VentaConfirmada");
        assertThat(decoded.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(decoded.get("eventId").asText()).isEqualTo(ID);
        assertThat(decoded.get("ventaId").asLong()).isEqualTo(18L);
        assertThat(decoded.get("productId").asLong()).isEqualTo(27L);
        assertThat(decoded.get("quantity").asInt()).isEqualTo(3);
        assertThat(decoded.get("occurredAt").asText()).isEqualTo("2026-12-20T12:00:00Z");
    }
}
