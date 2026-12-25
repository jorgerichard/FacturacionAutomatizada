package com.businessflow.billing.integration;

import com.businessflow.billing.config.RabbitBillingConfig;
import com.businessflow.billing.entity.PaymentReceiptEvent;
import com.businessflow.billing.repository.PaymentReceiptEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
public class PaymentReceiptOutboxPublisher {
    private static final Logger log = LoggerFactory.getLogger(PaymentReceiptOutboxPublisher.class);
    private final PaymentReceiptEventRepository events;
    private final RabbitTemplate rabbitTemplate;

    public PaymentReceiptOutboxPublisher(PaymentReceiptEventRepository events, RabbitTemplate rabbitTemplate) {
        this.events = events;
        this.rabbitTemplate = rabbitTemplate;
    }

    @Scheduled(fixedDelayString = "${billing.receipts.publish-delay-ms:5000}")
    public void publishPending() {
        for (PaymentReceiptEvent event : events.findTop10ByPublishedAtIsNullOrderByInvoiceIdAsc()) {
            try {
                CorrelationData correlation = new CorrelationData();
                rabbitTemplate.convertAndSend(RabbitBillingConfig.BILLING_EXCHANGE,
                        RabbitBillingConfig.INVOICE_PAID_ROUTING_KEY,
                        Map.of("eventType", "INVOICE_PAID",
                                "invoiceId", event.getInvoiceId(),
                                "invoiceNumber", event.getInvoiceNumber(),
                                "customerId", event.getCustomerId(),
                                "customerName", event.getCustomerName(),
                                "total", event.getTotal(), "totalExact", event.getTotal().stripTrailingZeros().toPlainString(), "currency", "CLP",
                                "confirmedAt", event.getConfirmedAt().toString()),
                        correlation);
                var confirm = correlation.getFuture().get(3, TimeUnit.SECONDS);
                if (confirm.isAck() && correlation.getReturned() == null) {
                    event.markPublished();
                    events.save(event);
                } else {
                    log.warn("El evento de pago de factura {} quedó pendiente: RabbitMQ no lo encaminó",
                            event.getInvoiceId());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                log.warn("El evento de pago de factura {} quedó pendiente de reintento",
                        event.getInvoiceId(), ex);
            }
        }
    }
}
