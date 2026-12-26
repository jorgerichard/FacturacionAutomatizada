package com.businessflow.receipt.integration;

import com.businessflow.receipt.config.RabbitInvoiceConfig;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Preserve problematic payments on a separate durable queue before ack. */
@Component
public class PaymentEventQuarantine {
    private final RabbitTemplate rabbit;

    public PaymentEventQuarantine(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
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
            Thread.currentThread().interrupt();
            throw new AmqpException("Cuarentena interrumpida", ex);
        } catch (Exception ex) {
            throw new AmqpException("No se pudo confirmar la cuarentena", ex);
        }
    }
}
