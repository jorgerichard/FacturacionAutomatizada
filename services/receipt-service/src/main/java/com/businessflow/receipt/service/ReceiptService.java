package com.businessflow.receipt.service;

import com.businessflow.receipt.model.Receipt;
import com.businessflow.receipt.integration.BillingIntegrationClient;
import com.businessflow.receipt.integration.RabbitEventPublisher;
import com.businessflow.receipt.integration.ReceiptMoney;
import com.businessflow.receipt.repository.ReceiptRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import jakarta.persistence.EntityManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import com.businessflow.receipt.integration.BillingIntegrationClient.ReceiptSource;
import java.util.Objects;
import java.math.BigDecimal;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ReceiptService {
    private final ReceiptRepository receiptRepository;
    private final BillingIntegrationClient billingIntegrationClient;
    private final RabbitEventPublisher rabbitEventPublisher;
    private final EntityManager entityManager;
    private final TransactionTemplate transactions;

    public ReceiptService(ReceiptRepository receiptRepository,
                          BillingIntegrationClient billingIntegrationClient,
                          RabbitEventPublisher rabbitEventPublisher,
                          EntityManager entityManager,
                          PlatformTransactionManager transactionManager) {
        this.receiptRepository = receiptRepository;
        this.billingIntegrationClient = billingIntegrationClient;
        this.rabbitEventPublisher = rabbitEventPublisher;
        this.entityManager = entityManager;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public record ManualRequest(String invoiceId, String customerId, BigDecimal amount, String currency) { }

    public Creation create(ManualRequest request) {
        var source = billingIntegrationClient.requireReceiptSource(request.invoiceId());
        // A manual request can recover a registered payment, never choose its identity or amount.
        // Omitted fields are allowed; supplied fields must match the authoritative record.
        if ((request.customerId() != null && !request.customerId().equals(source.customerId().toString()))
                || (request.amount() != null && request.amount().compareTo(source.total()) != 0)
                || (request.currency() != null && !source.currency().equals(request.currency()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El cliente, importe o moneda no coincide con el pago registrado.");
        }
        var receipt = canonicalReceipt(source.invoiceId(), source.invoiceNumber(), source.customerId(),
                source.customerName(), source.total(), source.currency(), source.confirmedAt());
        Creation result;
        try {
            result = transactions.execute(tx -> findOrInsert(receipt));
        } catch (ResponseStatusException conflict) {
            throw conflict;
        } catch (RuntimeException failure) {
            // A simultaneous broker delivery or manual retry may have won the primary key.
            // Only return the existing record if every canonical field matches; never overwrite it.
            var existing = receiptRepository.findById(receipt.getId());
            if (existing.isEmpty()) throw failure;
            result = new Creation(requireMatching(existing.get(), receipt), false);
        }
        if (result.created()) rabbitEventPublisher.publishReceiptCreated(result.receipt());
        return result;
    }

    public record Creation(Receipt receipt, boolean created) { }

    @Transactional
    public void createFromPaymentEvent(long invoiceId, String invoiceNumber, long customerId,
                                       String customerName, BigDecimal amount, String currency, Instant confirmedAt) {
        var receipt = canonicalReceipt(invoiceId, invoiceNumber, customerId, customerName, amount, currency, confirmedAt);
        try {
            var result = findOrInsert(receipt);
            if (result.created()) rabbitEventPublisher.publishReceiptCreated(result.receipt());
        } catch (ResponseStatusException conflict) {
            throw new AmqpRejectAndDontRequeueException("Existe una boleta incompatible; requiere conciliación.", conflict);
        }
    }

    private Creation findOrInsert(Receipt receipt) {
        if (receiptRepository.existsByInvoiceIdAndIdNot(receipt.getInvoiceId(), receipt.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Existe una boleta histórica con otro identificador; requiere conciliación.");
        }
        var existing = receiptRepository.findById(receipt.getId());
        if (existing.isPresent()) return new Creation(requireMatching(existing.get(), receipt), false);
        // INSERT only; a simultaneous attempt cannot replace the winning row.
        entityManager.persist(receipt);
        entityManager.flush();
        return new Creation(receipt, true);
    }

    private Receipt requireMatching(Receipt existing, Receipt expected) {
        if (!Objects.equals(existing.getInvoiceId(), expected.getInvoiceId())
                || !Objects.equals(existing.getCustomerId(), expected.getCustomerId())
                || !Objects.equals(existing.getCustomerName(), expected.getCustomerName())
                || existing.getAmount() == null || existing.getAmount().compareTo(expected.getAmount()) != 0
                || !Objects.equals(existing.getCurrency(), expected.getCurrency())
                || !Objects.equals(existing.getStatus(), expected.getStatus())
                || !Objects.equals(existing.getNotes(), expected.getNotes())
                || existing.getCreatedAt() == null
                || !existing.getCreatedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS)
                        .equals(expected.getCreatedAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Existe una boleta incompatible; requiere conciliación.");
        }
        return existing;
    }

    private Receipt canonicalReceipt(long invoiceId, String invoiceNumber, long customerId,
                                     String customerName, BigDecimal amount, String currency, Instant confirmedAt) {
        if (!ReceiptMoney.isValid(amount)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "El importe de pago no pertenece al dominio decimal.");
        }
        String receiptId = UUID.nameUUIDFromBytes(("businessflow:invoice-paid:" + invoiceId)
                .getBytes(StandardCharsets.UTF_8)).toString();
        Receipt receipt = new Receipt(Long.toString(invoiceId), Long.toString(customerId), amount, currency,
                "Comprobante interno de pago de factura " + invoiceNumber);
        receipt.setId(receiptId);
        receipt.setCustomerName(customerName);
        receipt.setCreatedAt(confirmedAt);
        receipt.setStatus("VALIDATED");
        return receipt;
    }

    public List<Receipt> listAll() {
        return receiptRepository.findAll();
    }

    public Receipt getById(String id) {
        return receiptRepository.findById(id).orElse(null);
    }

    public Receipt update(String id, Receipt updated) {
        if (!receiptRepository.existsById(id)) return null;
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Las boletas emitidas e históricas no pueden modificarse; requieren conciliación.");
    }

    public boolean delete(String id) {
        if (!receiptRepository.existsById(id)) return false;
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Las boletas emitidas e históricas no pueden eliminarse; requieren conciliación.");
    }
}
