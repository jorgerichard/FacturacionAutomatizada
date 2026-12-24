package com.businessflow.billing.service;

import com.businessflow.billing.dto.InvoiceCreateRequest;
import com.businessflow.billing.dto.PaymentStatusUpdateRequest;
import com.businessflow.billing.entity.PaymentReceiptEvent;
import com.businessflow.billing.repository.PaymentReceiptEventRepository;
import com.businessflow.billing.entity.InvoiceEntity;
import com.businessflow.billing.entity.InvoiceSequenceEntity;
import com.businessflow.billing.integration.CustomerIntegrationClient;
import com.businessflow.billing.integration.InvoiceEventPublisher;
import com.businessflow.billing.integration.SalesInvoiceSourceClient;
import com.businessflow.billing.repository.InvoiceRepository;
import com.businessflow.billing.repository.InvoiceSequenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InvoiceServiceTest {

    private InvoiceRepository invoiceRepository;
    private InvoiceSequenceRepository sequenceRepository;
    private InvoiceEventPublisher eventPublisher;
    private CustomerIntegrationClient customerClient;
    private InvoiceService invoiceService;
    private PaymentReceiptEventRepository paymentEvents;
    private SalesInvoiceSourceClient salesSource;

    @BeforeEach
    void setUp() {
        invoiceRepository = mock(InvoiceRepository.class);
        sequenceRepository = mock(InvoiceSequenceRepository.class);
        eventPublisher = mock(InvoiceEventPublisher.class);
        customerClient = mock(CustomerIntegrationClient.class);
        paymentEvents = mock(PaymentReceiptEventRepository.class);
        salesSource = mock(SalesInvoiceSourceClient.class);
        invoiceService = new InvoiceService(invoiceRepository, sequenceRepository, eventPublisher, customerClient, paymentEvents, salesSource);

        when(customerClient.findById(7L))
                .thenReturn(new CustomerIntegrationClient.Customer(7L, "Cliente", "1-9", "cliente@example.test"));
        when(invoiceRepository.save(any(InvoiceEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void allocatesAndAdvancesPersistentSequenceInsideInvoiceCreation() {
        InvoiceSequenceEntity sequence = new InvoiceSequenceEntity("invoice", 12L);
        when(sequenceRepository.findByNameForUpdate("invoice")).thenReturn(Optional.of(sequence));

        var response = invoiceService.createInvoice(new InvoiceCreateRequest(7L, 1250.0));

        assertEquals("FAC-00012", response.number());
        assertEquals(13L, sequence.getNextValue());
        verify(sequenceRepository).save(sequence);
        verifyNoInteractions(paymentEvents);
    }

    @Test
    void saleIssuanceUsesTheCanonicalAmountAndCustomerAndNeverPublishesOrPays() {
        when(salesSource.requireConfirmed(18L, "Bearer session"))
                .thenReturn(new SalesInvoiceSourceClient.Source(18L, "Confirmada", true, new BigDecimal("24.5678")));
        when(salesSource.reserveForInvoice(18L, 7L, "Bearer session"))
                .thenReturn(new SalesInvoiceSourceClient.Source(18L, "Confirmada", true, new BigDecimal("24.5678")));
        var sequence = new InvoiceSequenceEntity("invoice", 12L);
        when(sequenceRepository.findByNameForUpdate("invoice")).thenReturn(Optional.of(sequence));
        var result = invoiceService.issueFromSale(18L, 7L, "Bearer session");
        assertEquals(true, result.created());
        assertEquals(18L, result.invoice().saleOrderId());
        assertEquals(7L, result.invoice().customerId());
        assertEquals(24.5678, result.invoice().total());
        assertEquals("Pendiente", result.invoice().paymentStatus());
        verifyNoInteractions(eventPublisher, paymentEvents);
    }

    @Test
    void linkedBuyerMismatchIsRejectedBeforeCustomerLookupOrReservation() {
        when(salesSource.requireConfirmed(18L, "Bearer session"))
                .thenReturn(new SalesInvoiceSourceClient.Source(18L, "Confirmada", true, new BigDecimal("1250"), 7L));
        var rejected = assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.issueFromSale(18L, 8L, "Bearer session"));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, rejected.status());
        verify(salesSource, never()).reserveForInvoice(18L, 8L, "Bearer session");
        verifyNoInteractions(invoiceRepository, sequenceRepository, customerClient, eventPublisher, paymentEvents);
    }

    @Test
    void retriesReturnOneExistingInvoiceAndRejectChangingTheRegisteredCustomer() {
        when(salesSource.requireConfirmed(18L, "Bearer session"))
                .thenReturn(new SalesInvoiceSourceClient.Source(18L, "Confirmada", true, new BigDecimal("1250")));
        var existing = existingInvoice("Pendiente");
        existing.linkToSaleOrder(18L);
        when(invoiceRepository.findBySaleOrderId(18L)).thenReturn(Optional.of(existing));

        assertEquals(false, invoiceService.issueFromSale(18L, 7L, "Bearer session").created());
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.issueFromSale(18L, 8L, "Bearer session"));
        verify(invoiceRepository, never()).save(any());
        verifyNoInteractions(sequenceRepository, customerClient, eventPublisher, paymentEvents);
    }

    @Test
    void rejectsConfirmedTotalsThatLosePrecisionUnderTheLegacyInvoiceType() {
        when(salesSource.requireConfirmed(18L, "Bearer session"))
                .thenReturn(new SalesInvoiceSourceClient.Source(18L, "Confirmada", true,
                        new BigDecimal("900719925474099.1234")));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.issueFromSale(18L, 7L, "Bearer session"));
        verify(invoiceRepository, never()).save(any());
        verifyNoInteractions(sequenceRepository, eventPublisher, paymentEvents);
    }

    @Test
    void queuesOnePaymentReceiptOnTheFirstTransitionToPaid() {
        var invoice = existingInvoice("Pendiente");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));

        assertEquals("Pagada", invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada")).paymentStatus());
        invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada"));

        var event = org.mockito.ArgumentCaptor.forClass(PaymentReceiptEvent.class);
        verify(paymentEvents).save(event.capture());
        assertEquals(7L, event.getValue().getCustomerId());
        assertEquals("FAC-00042", event.getValue().getInvoiceNumber());
        assertEquals(1250.0, event.getValue().getTotal());
    }

    @Test
    void doesNotIssueAnotherReceiptAfterAnExistingPaymentWasRegistered() {
        var invoice = existingInvoice("Pendiente");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));
        when(paymentEvents.existsById(42L)).thenReturn(true);

        invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada"));

        verify(paymentEvents, never()).save(any());
    }

    @Test
    void treatsPendingAndUnknownStatusAsNonPayment() {
        var invoice = existingInvoice("Pendiente");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));

        invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pendiente"));
        assertThrows(IllegalArgumentException.class,
                () -> invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Autorizada")));
        verifyNoInteractions(paymentEvents);
    }

    @Test
    void leavesLegacyInvoicePendingIfCustomerIsMissing() {
        var invoice = existingInvoice("Pendiente");
        invoice.setCustomerId(null);
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));

        assertThrows(IllegalArgumentException.class,
                () -> invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada")));
        assertEquals("Pendiente", invoice.getPaymentStatus());
        verify(paymentEvents, never()).save(any());
    }

    private InvoiceEntity existingInvoice(String paymentStatus) {
        var invoice = new InvoiceEntity(7L, "Cliente", "FAC-00042", "Pendiente", 1250.0, paymentStatus, "17/12/2026");
        org.springframework.test.util.ReflectionTestUtils.setField(invoice, "id", 42L);
        return invoice;
    }
}
