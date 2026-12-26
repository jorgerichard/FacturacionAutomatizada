package com.businessflow.billing.service;

import com.businessflow.billing.dto.InvoiceCreateRequest;
import com.businessflow.billing.dto.InvoiceStatusUpdateRequest;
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

        var response = invoiceService.createInvoice(new InvoiceCreateRequest(7L, new BigDecimal("1250.0")));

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
        assertEquals(0, new BigDecimal("24.5678").compareTo(result.invoice().total()));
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
        verifyNoInteractions(sequenceRepository, customerClient, eventPublisher);
        verify(paymentEvents).existsById(42L);
    }

    @Test
    void rejectsConfirmedTotalsOutsideTheDecimalDomain() {
        when(salesSource.requireConfirmed(18L, "Bearer session"))
                .thenReturn(new SalesInvoiceSourceClient.Source(18L, "Confirmada", true,
                        new BigDecimal("1000000000000000")));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.issueFromSale(18L, 7L, "Bearer session"));
        verify(invoiceRepository, never()).save(any());
        verifyNoInteractions(sequenceRepository, eventPublisher, paymentEvents);
    }

    @Test
    void queuesOnePaymentReceiptOnTheFirstTransitionToPaid() {
        var invoice = existingInvoice("Pendiente");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));

        var first = invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada"));
        assertEquals("Pagada", first.paymentStatus());
        assertEquals(true, first.paymentRegistered());

        var event = org.mockito.ArgumentCaptor.forClass(PaymentReceiptEvent.class);
        verify(paymentEvents).save(event.capture());
        assertEquals(7L, event.getValue().getCustomerId());
        assertEquals("FAC-00042", event.getValue().getInvoiceNumber());
        assertEquals(0, new BigDecimal("1250.0").compareTo(event.getValue().getTotal()));
        when(paymentEvents.findById(42L)).thenReturn(Optional.of(event.getValue()));
        assertEquals(true, invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada")).paymentRegistered());
        verify(paymentEvents).save(any());
    }

    @Test
    void doesNotIssueAnotherReceiptAfterAnExistingPaymentWasRegistered() {
        var invoice = existingInvoice("Pendiente");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));
        when(paymentEvents.findById(42L)).thenReturn(Optional.of(new PaymentReceiptEvent(invoice)));

        assertEquals(true, invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada")).paymentRegistered());

        verify(paymentEvents, never()).save(any());
    }

    @Test
    void treatsPendingAndUnknownStatusAsNonPayment() {
        var invoice = existingInvoice("Pendiente");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));

        invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pendiente"));
        assertThrows(IllegalArgumentException.class,
                () -> invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Autorizada")));
        verify(paymentEvents).findById(42L);
        verify(paymentEvents, never()).save(any());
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

    @Test
    void protectsPaidAndPreviouslyPaidInvoicesEvenAfterStatusCorrection() {
        var invoice = existingInvoice("Pagada");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));
        var event = new PaymentReceiptEvent(invoice);
        when(paymentEvents.findById(42L)).thenReturn(Optional.of(event));
        when(paymentEvents.existsById(42L)).thenReturn(true);

        for (String state : new String[]{"Pagada", "Pendiente"}) {
            var current = invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest(state));
            assertEquals(true, current.paymentRegistered());
            assertEquals(state, current.paymentStatus());
            assertEquals(org.springframework.http.HttpStatus.CONFLICT,
                    assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                        () -> invoiceService.updateInvoice(42L, new InvoiceCreateRequest(8L, new BigDecimal("9000.0")))).status());
            assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                    () -> invoiceService.deleteInvoice(42L));
            assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                    () -> invoiceService.updateInvoiceStatus(42L, new InvoiceStatusUpdateRequest("Anulada")));
            assertEquals(7L, invoice.getCustomerId());
            assertEquals(0, new BigDecimal("1250.0").compareTo(invoice.getTotal()));
        }
        verify(invoiceRepository, never()).delete(any());
        verify(paymentEvents, never()).save(any());
        assertEquals("Pagada", invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada")).paymentStatus());
    }

    @Test
    void refusesToReopenUndatedLegacyPaymentOrReconfirmMismatchedSnapshot() {
        var invoice = existingInvoice("Pagada");
        when(invoiceRepository.findByIdForPaymentUpdate(42L)).thenReturn(Optional.of(invoice));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pendiente")));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.updateInvoice(42L, new InvoiceCreateRequest(7L, new BigDecimal("5000.0"))));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class, () -> invoiceService.deleteInvoice(42L));

        var event = new PaymentReceiptEvent(invoice);
        invoice.setTotal(new BigDecimal("1500.0"));
        invoice.setPaymentStatus("Pendiente");
        when(paymentEvents.findById(42L)).thenReturn(Optional.of(event));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.updatePaymentStatus(42L, new PaymentStatusUpdateRequest("Pagada")));
        verify(paymentEvents, never()).save(any());
        assertEquals("Pendiente", invoice.getPaymentStatus());
    }

    @Test
    void receiptRecoveryRequiresPaidInvoiceAndMatchingRegisteredPaymentSnapshot() {
        var invoice = existingInvoice("Pendiente");
        when(invoiceRepository.findById(42L)).thenReturn(Optional.of(invoice));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class, () -> invoiceService.receiptSource(42L));

        var event = new PaymentReceiptEvent(invoice);
        when(paymentEvents.findById(42L)).thenReturn(Optional.of(event));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class, () -> invoiceService.receiptSource(42L));
        var delayed = invoiceService.recordedPaymentSource(42L);
        assertEquals(event.getConfirmedAt(), delayed.confirmedAt());
        assertEquals(7L, delayed.customerId());

        invoice.setPaymentStatus("Pagada");
        var source = invoiceService.receiptSource(42L);
        assertEquals(42L, source.invoiceId());
        assertEquals(7L, source.customerId());
        assertEquals("CLP", source.currency());
        assertEquals(0, new BigDecimal("1250.0").compareTo(source.total()));
        assertEquals(event.getConfirmedAt(), source.confirmedAt());

        invoice.setTotal(new BigDecimal("99.0"));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class, () -> invoiceService.receiptSource(42L));
        assertThrows(SalesInvoiceSourceClient.SourceRejected.class, () -> invoiceService.recordedPaymentSource(42L));
        verify(paymentEvents, never()).save(any());
    }

    @Test
    void refusesDirectInvoiceForArchivedCustomerBeforeNumberAllocation() {
        when(customerClient.findById(7L)).thenReturn(new CustomerIntegrationClient.Customer(
                7L, "Cliente archivado", "1-9", "cliente@example.test", false));
        var rejected = assertThrows(SalesInvoiceSourceClient.SourceRejected.class,
                () -> invoiceService.createInvoice(new InvoiceCreateRequest(7L, new BigDecimal("1250.0"))));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, rejected.status());
        verifyNoInteractions(invoiceRepository, sequenceRepository, eventPublisher, paymentEvents);
    }

    private InvoiceEntity existingInvoice(String paymentStatus) {
        var invoice = new InvoiceEntity(7L, "Cliente", "FAC-00042", "Pendiente", new BigDecimal("1250.0"), paymentStatus, "17/12/2026");
        org.springframework.test.util.ReflectionTestUtils.setField(invoice, "id", 42L);
        return invoice;
    }
}
