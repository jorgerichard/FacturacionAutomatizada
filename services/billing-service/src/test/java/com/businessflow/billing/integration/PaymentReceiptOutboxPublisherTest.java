package com.businessflow.billing.integration;

import com.businessflow.billing.config.RabbitBillingConfig;
import com.businessflow.billing.entity.InvoiceEntity;
import com.businessflow.billing.entity.PaymentReceiptEvent;
import com.businessflow.billing.repository.PaymentReceiptEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentReceiptOutboxPublisherTest {
    private final PaymentReceiptEventRepository events = mock(PaymentReceiptEventRepository.class);
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final PaymentReceiptOutboxPublisher publisher = new PaymentReceiptOutboxPublisher(events, rabbit);

    @Test
    void recordsDeliveryOnlyOnBrokerAckWithoutReturn() {
        var event = pendingEvent();
        brokerReply(true, false);
        publisher.publishPending();
        verify(events).save(event);
    }

    @Test
    void retainsUnroutedPublicationEvenIfBrokerAcknowledgesIt() {
        pendingEvent();
        brokerReply(true, true);
        publisher.publishPending();
        verify(events, never()).save(any());
    }

    @Test
    void retainsRejectedPublicationForRetry() {
        pendingEvent();
        brokerReply(false, false);
        publisher.publishPending();
        verify(events, never()).save(any());
    }

    private PaymentReceiptEvent pendingEvent() {
        var invoice = new InvoiceEntity(7L, "Cliente", "FAC-00042", "Pendiente", new java.math.BigDecimal("1000.0"), "Pagada", "17/12/2026");
        ReflectionTestUtils.setField(invoice, "id", 42L);
        var event = new PaymentReceiptEvent(invoice);
        when(events.findTop10ByPublishedAtIsNullOrderByInvoiceIdAsc()).thenReturn(List.of(event));
        return event;
    }

    private void brokerReply(boolean ack, boolean returned) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            if (returned) {
                correlation.setReturned(new ReturnedMessage(new Message(new byte[0], new MessageProperties()),
                        312, "NO_ROUTE", RabbitBillingConfig.BILLING_EXCHANGE,
                        RabbitBillingConfig.INVOICE_PAID_ROUTING_KEY));
            }
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, null));
            return null;
        }).when(rabbit).convertAndSend(eq(RabbitBillingConfig.BILLING_EXCHANGE),
                eq(RabbitBillingConfig.INVOICE_PAID_ROUTING_KEY), any(java.util.Map.class), any(CorrelationData.class));
    }
}
