package com.businessflow.receipt.integration;

import com.businessflow.receipt.config.RabbitInvoiceConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.List;
import java.util.HashMap;
import java.util.concurrent.TimeUnit;

/** Preserve problematic payments on a separate durable queue before ack. */
@Component
public class PaymentEventQuarantine {
    private final RabbitTemplate rabbit;

    private final Map<String, Counter> confirmed;
    private final Map<String, Counter> failed;

    public PaymentEventQuarantine(RabbitTemplate rabbit, MeterRegistry registry) {
        this.rabbit = rabbit;
        this.confirmed = counters(registry, "confirmed");
        this.failed = counters(registry, "failed");
    }

    private static Map<String, Counter> counters(MeterRegistry registry, String outcome) {
        Map<String, Counter> counters = new HashMap<>();
        // Fixed vocabulary: never use invoice / customer identifiers or input as labels.
        for (String reason : List.of("INVALID_EVENT", "NO_VERIFIABLE_PAYMENT",
                "PAYMENT_MISMATCH", "RECEIPT_CONFLICT", "OTHER")) {
            counters.put(reason, Counter.builder("businessflow.receipt.payment.quarantine")
                    .description("Quarantine publication attempts by bounded reason and outcome")
                    .tag("reason", reason)
                    .tag("outcome", outcome)
                    .register(registry));
        }
        return Map.copyOf(counters);
    }

    private static Counter counter(Map<String, Counter> counters, String reason) {
        return reason == null ? counters.get("OTHER") : counters.getOrDefault(reason, counters.get("OTHER"));
    }

    public void store(Map<String, Object> event, String reason) {
        var payload = Map.of("reason", reason, "quarantinedAt", Instant.now().toString(),
                "event", event == null ? Map.of() : event);
        var correlation = new CorrelationData();
        try {
            rabbit.convertAndSend(RabbitInvoiceConfig.PAYMENT_QUARANTINE_EXCHANGE,
                    RabbitInvoiceConfig.PAYMENT_QUARANTINE_ROUTING_KEY, payload,
                    message -> {
                        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        return message;
                    }, correlation);
            // Confirmation alone is insufficient when a mandatory message was
            // returned as unroutable. Only then may the listener ack the original.
            var confirm = correlation.getFuture().get(3, TimeUnit.SECONDS);
            if (!confirm.isAck() || correlation.getReturned() != null) {
                throw new AmqpException("No se confirmó el enrutamiento de cuarentena");
            }
        } catch (InterruptedException ex) {
            counter(failed, reason).increment();
            Thread.currentThread().interrupt();
            throw new AmqpException("Cuarentena interrumpida", ex);
        } catch (Exception ex) {
            counter(failed, reason).increment();
            throw new AmqpException("No se pudo confirmar la cuarentena", ex);
        }
        counter(confirmed, reason).increment();
    }
}
