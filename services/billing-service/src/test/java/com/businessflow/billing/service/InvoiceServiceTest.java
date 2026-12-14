package com.businessflow.billing.service;

import com.businessflow.billing.dto.InvoiceCreateRequest;
import com.businessflow.billing.entity.InvoiceEntity;
import com.businessflow.billing.entity.InvoiceSequenceEntity;
import com.businessflow.billing.integration.CustomerIntegrationClient;
import com.businessflow.billing.integration.InvoiceEventPublisher;
import com.businessflow.billing.repository.InvoiceRepository;
import com.businessflow.billing.repository.InvoiceSequenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    @BeforeEach
    void setUp() {
        invoiceRepository = mock(InvoiceRepository.class);
        sequenceRepository = mock(InvoiceSequenceRepository.class);
        eventPublisher = mock(InvoiceEventPublisher.class);
        customerClient = mock(CustomerIntegrationClient.class);
        invoiceService = new InvoiceService(invoiceRepository, sequenceRepository, eventPublisher, customerClient);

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
    }
}
