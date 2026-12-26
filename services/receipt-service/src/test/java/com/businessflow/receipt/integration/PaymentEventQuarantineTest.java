package com.businessflow.receipt.integration;

import com.businessflow.receipt.config.RabbitInvoiceConfig;
import org.junit.jupiter.api.Test;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

class PaymentEventQuarantineTest {
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private final PaymentEventQuarantine service = new PaymentEventQuarantine(rabbit, metrics);
    private final Map<String, Object> event = Map.of("invoiceId", 42, "total", new java.math.BigDecimal("12.3456"));

    @Test
    void onlyReturnsAfterConfirmedPersistentRoutedEvent() {
        respond(true, false);
        service.store(event, "PAYMENT_MISMATCH");
        assertThat(count("confirmed", "PAYMENT_MISMATCH")).isEqualTo(1);
        assertThat(count("failed", "PAYMENT_MISMATCH")).isZero();
    }

    @Test
    void rejectedOrReturnedPublicationMustFailForOriginalToBeRequeued() {
        respond(false, false);
        assertThatThrownBy(() -> service.store(event, "PAYMENT_MISMATCH")).isInstanceOf(AmqpException.class);
        respond(true, true);
        assertThatThrownBy(() -> service.store(event, "PAYMENT_MISMATCH")).isInstanceOf(AmqpException.class);
        assertThat(count("confirmed", "PAYMENT_MISMATCH")).isZero();
        assertThat(count("failed", "PAYMENT_MISMATCH")).isEqualTo(2);
    }

    @Test
    void unexpectedReasonUsesBoundedOtherLabel() {
        respond(true, false, "unexpected");
        service.store(event, "unexpected");
        assertThat(count("confirmed", "OTHER")).isEqualTo(1);
        assertThat(metrics.getMeters()).hasSize(10);
        assertThat(metrics.find("businessflow.receipt.payment.quarantine")
                .tag("reason", "unexpected").counter()).isNull();
    }

    private double count(String outcome, String reason) {
        return metrics.get("businessflow.receipt.payment.quarantine")
                .tags("reason", reason, "outcome", outcome).counter().count();
    }

    private void respond(boolean ack, boolean returned) {
        respond(ack, returned, "PAYMENT_MISMATCH");
    }

    private void respond(boolean ack, boolean returned, String reason) {
        doAnswer(invocation -> {
            Map<?, ?> payload = invocation.getArgument(2);
            assertThat(payload.get("event")).isEqualTo(event);
            assertThat(payload.get("reason")).isEqualTo(reason);
            MessagePostProcessor processor = invocation.getArgument(3);
            var message = processor.postProcessMessage(new Message(new byte[0], new MessageProperties()));
            assertThat(message.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
            CorrelationData correlation = invocation.getArgument(4);
            if (returned) {
                correlation.setReturned(new ReturnedMessage(message, 312, "NO_ROUTE",
                        RabbitInvoiceConfig.PAYMENT_QUARANTINE_EXCHANGE,
                        RabbitInvoiceConfig.PAYMENT_QUARANTINE_ROUTING_KEY));
            }
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, null));
            return null;
        }).when(rabbit).convertAndSend(eq(RabbitInvoiceConfig.PAYMENT_QUARANTINE_EXCHANGE),
                eq(RabbitInvoiceConfig.PAYMENT_QUARANTINE_ROUTING_KEY), any(Map.class),
                any(MessagePostProcessor.class), any(CorrelationData.class));
    }
}
