package com.businessflow.billing.controller;

import com.businessflow.billing.service.InvoiceService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class InternalReceiptSourceControllerTest {
    @Test
    void invalidConfigurationFailsClosedBeforeReadingPayment() {
        var invoices = mock(InvoiceService.class);
        for (String configured : new String[]{"", "short", "invalid secret containing spaces"}) {
            var controller = new InternalReceiptSourceController(invoices, configured);
            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, assertThrows(ResponseStatusException.class,
                    () -> controller.source(42L, "synthetic-receipt-billing-credential-2026")).getStatusCode());
        }
        verifyNoInteractions(invoices);
    }
}
