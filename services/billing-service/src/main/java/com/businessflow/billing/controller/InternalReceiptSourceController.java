package com.businessflow.billing.controller;

import com.businessflow.billing.service.InvoiceService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Narrow read-only endpoint for Receipt. Not routed by the public Gateway. */
@RestController
@RequestMapping("/internal/invoices")
public class InternalReceiptSourceController {
    private static final String HEADER = "X-BusinessFlow-Receipt-Token";
    private final InvoiceService invoices;
    private final byte[] expected;

    public InternalReceiptSourceController(InvoiceService invoices,
            @Value("${billing.receipt-source-token:}") String token) {
        this.invoices = invoices;
        this.expected = valid(token) ? token.getBytes(StandardCharsets.US_ASCII) : null;
    }

    @GetMapping("/{id}/receipt-source")
    public ResponseEntity<InvoiceService.ReceiptSource> source(@PathVariable Long id,
            @RequestHeader(value = HEADER, required = false) String supplied) {
        authenticate(supplied);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(invoices.receiptSource(id));
    }

    @GetMapping("/{id}/payment-event-source")
    public ResponseEntity<InvoiceService.ReceiptSource> paymentEventSource(@PathVariable Long id,
            @RequestHeader(value = HEADER, required = false) String supplied) {
        authenticate(supplied);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(invoices.recordedPaymentSource(id));
    }

    private void authenticate(String supplied) {
        // Never fall back to a default key. Unavailable configuration is retryable.
        if (expected == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Consulta interna de pago no configurada");
        }
        if (supplied == null || supplied.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Autenticación interna requerida");
        }
        if (!valid(supplied) || !MessageDigest.isEqual(expected, supplied.getBytes(StandardCharsets.US_ASCII))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Acceso interno denegado");
        }
    }

    private static boolean valid(String token) {
        // The operator must supply a random, dedicated token (e.g., 32-byte hex).
        return token != null && token.matches("[A-Za-z0-9_-]{32,128}");
    }
}
