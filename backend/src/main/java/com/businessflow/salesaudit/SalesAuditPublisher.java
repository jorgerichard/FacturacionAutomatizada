package com.businessflow.salesaudit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;

public class SalesAuditPublisher {
    static final String TOPIC = "businessflow.ventas.v1";
    private static final Logger LOGGER = LoggerFactory.getLogger(SalesAuditPublisher.class);
    private final SalesConfirmedOutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    SalesAuditPublisher(SalesConfirmedOutboxRepository outbox, KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.json = json;
    }

    // Opt-in stage runs one backend instance; retries carry the same eventId (at least once).
    @Scheduled(fixedDelayString = "${businessflow.kafka.sales.poll-delay-ms:2000}")
    public void publishPending() {
        outbox.findFirstBySentAtIsNullOrderByOccurredAtAscEventIdAsc().ifPresent(this::publish);
    }

    private void publish(SalesConfirmedOutboxEvent event) {
        try {
            var body = new SaleConfirmed("VentaConfirmada", 1, event.getEventId(), event.getSaleId(),
                    event.getProductId(), event.getQuantity(), event.getOccurredAt().toInstant(ZoneOffset.UTC).toString());
            kafka.send(TOPIC, event.getSaleId().toString(), json.writeValueAsString(body)).get(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return;
        } catch (ExecutionException | TimeoutException | JsonProcessingException | RuntimeException ex) {
            LOGGER.debug("Kafka sale audit event remains pending: {}", ex.getClass().getSimpleName());
            return;
        }
        // If this database write fails, publish again with the same event ID after recovery.
        outbox.markSent(event.getEventId(), LocalDateTime.now(ZoneOffset.UTC));
    }

    public record SaleConfirmed(String eventType, int schemaVersion, String eventId, Long ventaId,
                                Long productId, int quantity, String occurredAt) { }
}
