package com.businessflow.receipt.integration;

import com.businessflow.receipt.config.RabbitInvoiceConfig;
import com.businessflow.receipt.service.ReceiptService;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.math.BigDecimal;
import java.util.Map;

@Component
public class InvoicePaidListener {
    private final ReceiptService receipts;
    private final BillingIntegrationClient billing;
    private final PaymentEventQuarantine quarantine;
    private final long retryDelayMs;

    public InvoicePaidListener(ReceiptService receipts, BillingIntegrationClient billing,
                               PaymentEventQuarantine quarantine,
                               @Value("${receipt.payment-verification-retry-ms:1500}") long retryDelayMs) {
        this.receipts = receipts;
        this.billing = billing;
        this.quarantine = quarantine;
        this.retryDelayMs = Math.max(0, Math.min(5000, retryDelayMs));
    }

    @RabbitListener(queues = RabbitInvoiceConfig.INVOICE_PAID_QUEUE)
    public void handleInvoicePaid(Map<String, Object> event) {
        final Event incoming;
        try {
            incoming = parse(event);
        } catch (RuntimeException ex) {
            preserve(event, "INVALID_EVENT");
            return;
        }

        final BillingIntegrationClient.ReceiptSource source;
        try {
            source = billing.requirePaymentEventSource(Long.toString(incoming.invoiceId()));
        } catch (ResponseStatusException ex) {
            int code = ex.getStatusCode().value();
            if (code == 404 || code == 409) {
                // A definitive missing/incompatible ledger entry cannot produce
                // a receipt, but keep the event available for investigation.
                preserve(event, "NO_VERIFIABLE_PAYMENT");
                return;
            }
            // Unavailability, forbidden internal calls, timeouts, or invalid
            // responses are operational problems, NOT evidence of a fake event.
            throw retry("No se pudo consultar el registro de pago");
        }
        if (source == null) throw retry("No se pudo consultar el registro de pago");
        if (!incoming.matches(source)) {
            preserve(event, "PAYMENT_MISMATCH");
            return;
        }

        try {
            // Use only the canonical fields from the authenticated Billing source.
            receipts.createFromPaymentEvent(source.invoiceId(), source.invoiceNumber(), source.customerId(),
                    source.customerName(), source.total(), source.currency(), source.confirmedAt());
        } catch (AmqpRejectAndDontRequeueException ex) {
            // Existing historical or incompatible receipt: preserve the input,
            // do not overwrite the receipt or discard the message.
            preserve(event, "RECEIPT_CONFLICT");
        }
    }

    private void preserve(Map<String, Object> event, String reason) {
        try {
            quarantine.store(event, reason);
        } catch (RuntimeException ex) {
            // The original delivery must remain retryable if quarantine could
            // not be durably routed. Avoid a tight redelivery loop.
            throw retry("No se pudo conservar el evento de pago en cuarentena");
        }
    }

    private AmqpException retry(String message) {
        try {
            Thread.sleep(retryDelayMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        return new AmqpException(message);
    }

    private static Event parse(Map<String, Object> event) {
        if (event == null || !"INVOICE_PAID".equals(event.get("eventType"))) {
            throw new IllegalArgumentException("Se esperaba un evento de pago");
        }
        long invoiceId = Long.parseLong(String.valueOf(event.get("invoiceId")));
        long customerId = Long.parseLong(String.valueOf(event.get("customerId")));
        BigDecimal amount = new BigDecimal(String.valueOf(event.get("total")));
        if (event.containsKey("totalExact")
                && (!(event.get("totalExact") instanceof String exact)
                || amount.compareTo(new BigDecimal(exact)) != 0)) {
            throw new IllegalArgumentException("Importes de evento no coinciden");
        }
        String invoiceNumber = text(event.get("invoiceNumber"));
        String customerName = text(event.get("customerName"));
        String currency = text(event.get("currency"));
        Instant confirmedAt = Instant.parse(text(event.get("confirmedAt")));
        if (invoiceId <= 0 || customerId <= 0 || !ReceiptMoney.isValid(amount) || !"CLP".equals(currency)) {
            throw new IllegalArgumentException("Datos de pago inválidos");
        }
        return new Event(invoiceId, invoiceNumber, customerId, customerName, amount, currency, confirmedAt);
    }

    private static String text(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("Campo de evento inválido");
        }
        return text;
    }

    private record Event(long invoiceId, String invoiceNumber, long customerId, String customerName,
                         BigDecimal amount, String currency, Instant confirmedAt) {
        boolean matches(BillingIntegrationClient.ReceiptSource source) {
            return source.invoiceId() != null && invoiceId == source.invoiceId()
                    && source.customerId() != null && customerId == source.customerId()
                    && invoiceNumber.equals(source.invoiceNumber())
                    && customerName.equals(source.customerName())
                    && currency.equals(source.currency())
                    && source.total() != null && amount.compareTo(source.total()) == 0
                    && source.confirmedAt() != null
                    && confirmedAt.truncatedTo(ChronoUnit.MICROS)
                        .equals(source.confirmedAt().truncatedTo(ChronoUnit.MICROS));
        }
    }
}
