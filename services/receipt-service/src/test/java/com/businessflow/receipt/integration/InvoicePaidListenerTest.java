package com.businessflow.receipt.integration;

import com.businessflow.receipt.service.ReceiptService;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InvoicePaidListenerTest {
    private static final Instant TIME = Instant.parse("2026-12-17T12:00:00.123456Z");
    private static final BigDecimal TOTAL = new BigDecimal("1250.1234");
    private final ReceiptService receipts = mock(ReceiptService.class);
    private final BillingIntegrationClient billing = mock(BillingIntegrationClient.class);
    private final PaymentEventQuarantine quarantine = mock(PaymentEventQuarantine.class);
    private final InvoicePaidListener listener = new InvoicePaidListener(receipts, billing, quarantine, 0);
    private final Map<String, Object> event = Map.of("eventType", "INVOICE_PAID",
            "invoiceId", 42L, "invoiceNumber", "FAC-00042", "customerId", 7L,
            "customerName", "Cliente QA", "total", TOTAL, "totalExact", TOTAL.toPlainString(),
            "currency", "CLP", "confirmedAt", TIME.toString());

    private BillingIntegrationClient.ReceiptSource source() {
        return new BillingIntegrationClient.ReceiptSource(42L, "FAC-00042", 7L, "Cliente QA", TOTAL, "CLP", TIME);
    }

    @Test
    void matchedPaymentUsesOnlyCanonicalValues() {
        when(billing.requirePaymentEventSource("42")).thenReturn(source());
        listener.handleInvoicePaid(event);
        verify(receipts).createFromPaymentEvent(42L, "FAC-00042", 7L, "Cliente QA", TOTAL, "CLP", TIME);
        verifyNoInteractions(quarantine);
    }

    @Test
    void eachConflictingFieldOrUnknownPaymentIsQuarantined() {
        when(billing.requirePaymentEventSource("42")).thenReturn(source());
        for (var field : Map.<String,Object>of("customerId", 8L, "invoiceNumber", "FAC-other",
                "customerName", "Other", "confirmedAt", TIME.plusSeconds(1).toString()).entrySet()) {
            var mismatch = new HashMap<>(event);
            mismatch.put(field.getKey(), field.getValue());
            listener.handleInvoicePaid(mismatch);
            verify(quarantine).store(mismatch, "PAYMENT_MISMATCH");
        }
        var amount = new HashMap<>(event);
        amount.put("total", "1249.0001");
        amount.put("totalExact", "1249.0001");
        listener.handleInvoicePaid(amount);
        verify(quarantine).store(amount, "PAYMENT_MISMATCH");
        when(billing.requirePaymentEventSource("42")).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        listener.handleInvoicePaid(event);
        verify(quarantine).store(event, "NO_VERIFIABLE_PAYMENT");
        verifyNoInteractions(receipts);
    }

    @Test
    void malformedPayloadQuarantinedBeforeBillingAndNoReceipt() {
        var malformed = new HashMap<>(event);
        malformed.put("customerName", null);
        listener.handleInvoicePaid(malformed);
        verify(quarantine).store(malformed, "INVALID_EVENT");
        verifyNoInteractions(billing, receipts);
    }

    @Test
    void outageOrFailedQuarantineRequeuesRatherThanAcknowledges() {
        when(billing.requirePaymentEventSource("42")).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> listener.handleInvoicePaid(event)).isInstanceOf(AmqpException.class)
                .isNotInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(quarantine, receipts);
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(billing).requirePaymentEventSource("42");
        doThrow(new AmqpException("no route")).when(quarantine).store(event, "NO_VERIFIABLE_PAYMENT");
        assertThatThrownBy(() -> listener.handleInvoicePaid(event)).isInstanceOf(AmqpException.class)
                .isNotInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(receipts);
    }

    @Test
    void historicalReceiptConflictRetainsEventWithoutChangingReceipt() {
        when(billing.requirePaymentEventSource("42")).thenReturn(source());
        doThrow(new AmqpRejectAndDontRequeueException("legacy mismatch")).when(receipts)
                .createFromPaymentEvent(eq(42L), anyString(), anyLong(), anyString(), any(), anyString(), any());
        listener.handleInvoicePaid(event);
        verify(quarantine).store(event, "RECEIPT_CONFLICT");
    }
}
