package com.businessflow.receipt.service;

import com.businessflow.receipt.model.Receipt;
import com.businessflow.receipt.integration.BillingIntegrationClient;
import com.businessflow.receipt.integration.CustomerIntegrationClient;
import com.businessflow.receipt.integration.RabbitEventPublisher;
import com.businessflow.receipt.repository.ReceiptRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import jakarta.persistence.EntityManager;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ReceiptService {
    private final ReceiptRepository receiptRepository;
    private final BillingIntegrationClient billingIntegrationClient;
    private final CustomerIntegrationClient customerIntegrationClient;
    private final RabbitEventPublisher rabbitEventPublisher;
    private final ReceiptEmailService receiptEmailService;
    private final EntityManager entityManager;

    public ReceiptService(ReceiptRepository receiptRepository,
                          BillingIntegrationClient billingIntegrationClient,
                          CustomerIntegrationClient customerIntegrationClient,
                          RabbitEventPublisher rabbitEventPublisher,
                          ReceiptEmailService receiptEmailService,
                          EntityManager entityManager) {
        this.receiptRepository = receiptRepository;
        this.billingIntegrationClient = billingIntegrationClient;
        this.customerIntegrationClient = customerIntegrationClient;
        this.rabbitEventPublisher = rabbitEventPublisher;
        this.receiptEmailService = receiptEmailService;
        this.entityManager = entityManager;
    }

    public Receipt create(Receipt receipt) {
        receipt.setStatus("CREATED");

        boolean invoiceExists = billingIntegrationClient.validateInvoice(receipt.getInvoiceId());
        if (!invoiceExists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Factura no encontrada");
        }
        receipt.setStatus("VALIDATED");

        Receipt saved = receiptRepository.save(receipt);
        rabbitEventPublisher.publishReceiptCreated(saved);
        if (receiptEmailService.canSendAutomatically() && saved.getCustomerId() != null && !saved.getCustomerId().isBlank()) {
            receiptEmailService.send(saved, customerIntegrationClient.findById(saved.getCustomerId()));
        }
        return saved;
    }

    @Transactional
    public void createFromPaymentEvent(long invoiceId, String invoiceNumber, long customerId,
                                       String customerName, double amount, String currency, Instant confirmedAt) {
        String receiptId = UUID.nameUUIDFromBytes(("businessflow:invoice-paid:" + invoiceId)
                .getBytes(StandardCharsets.UTF_8)).toString();
        if (receiptRepository.existsById(receiptId)) {
            return;
        }
        Receipt receipt = new Receipt(Long.toString(invoiceId), Long.toString(customerId), amount, currency,
                "Comprobante interno de pago de factura " + invoiceNumber);
        receipt.setId(receiptId);
        receipt.setCustomerName(customerName);
        receipt.setCreatedAt(confirmedAt);
        receipt.setStatus("VALIDATED");
        // Insert only: simultaneous redeliveries cannot overwrite the same receipt.
        entityManager.persist(receipt);
        entityManager.flush();
        rabbitEventPublisher.publishReceiptCreated(receipt);
    }

    public List<Receipt> listAll() {
        return receiptRepository.findAll();
    }

    public Receipt getById(String id) {
        return receiptRepository.findById(id).orElse(null);
    }

    public Receipt update(String id, Receipt updated) {
        Receipt existing = receiptRepository.findById(id).orElse(null);
        if (existing == null) {
            return null;
        }
        updated.setId(id);
        updated.setCreatedAt(existing.getCreatedAt());
        updated.setUpdatedAt(java.time.Instant.now());
        Receipt saved = receiptRepository.save(updated);
        rabbitEventPublisher.publishReceiptUpdated(saved);
        return saved;
    }

    public boolean delete(String id) {
        Receipt existing = receiptRepository.findById(id).orElse(null);
        if (existing != null) {
            receiptRepository.delete(existing);
            rabbitEventPublisher.publishReceiptDeleted(id);
            return true;
        }
        return false;
    }
}
