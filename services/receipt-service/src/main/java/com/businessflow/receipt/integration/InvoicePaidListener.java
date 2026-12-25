package com.businessflow.receipt.integration;

import com.businessflow.receipt.config.RabbitInvoiceConfig;
import com.businessflow.receipt.service.ReceiptService;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.Map;

@Component
public class InvoicePaidListener {
    private final ReceiptService receipts;

    public InvoicePaidListener(ReceiptService receipts) {
        this.receipts = receipts;
    }

    @RabbitListener(queues = RabbitInvoiceConfig.INVOICE_PAID_QUEUE)
    public void handleInvoicePaid(Map<String, Object> event) {
        if (!"INVOICE_PAID".equals(event.get("eventType"))) {
            throw new AmqpRejectAndDontRequeueException("Se esperaba un evento INVOICE_PAID");
        }
        final long invoiceId;
        final long customerId;
        final BigDecimal amount;
        final Instant confirmedAt;
        String invoiceNumber = String.valueOf(event.getOrDefault("invoiceNumber", ""));
        String customerName = String.valueOf(event.getOrDefault("customerName", ""));
        String currency = String.valueOf(event.getOrDefault("currency", ""));
        try {
            invoiceId = Long.parseLong(String.valueOf(event.get("invoiceId")));
            customerId = Long.parseLong(String.valueOf(event.get("customerId")));
            amount = new BigDecimal(String.valueOf(event.get("total")));
            // Older messages may contain only the numeric total; the JSON converter
            // reads fractional values as BigDecimal, not Double. New events include
            // the exact string too and both representations must agree.
            if (event.containsKey("totalExact")) {
                if (!(event.get("totalExact") instanceof String exact)
                        || amount.compareTo(new BigDecimal(exact)) != 0) {
                    throw new IllegalArgumentException("Importes de evento no coinciden");
                }
            }
            confirmedAt = Instant.parse(String.valueOf(event.get("confirmedAt")));
            if (invoiceId <= 0 || customerId <= 0 || !ReceiptMoney.isValid(amount)
                    || invoiceNumber.isBlank() || customerName.isBlank() || !"CLP".equals(currency)) {
                throw new IllegalArgumentException("Datos de pago inválidos");
            }
        } catch (RuntimeException ex) {
            throw new AmqpRejectAndDontRequeueException("Evento de pago inválido", ex);
        }
        receipts.createFromPaymentEvent(invoiceId, invoiceNumber, customerId, customerName, amount, currency,
                confirmedAt);
    }
}
