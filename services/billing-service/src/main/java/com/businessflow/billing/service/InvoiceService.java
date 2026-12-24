package com.businessflow.billing.service;

import com.businessflow.billing.dto.CollectionsSummary;
import com.businessflow.billing.dto.InvoiceCreateRequest;
import com.businessflow.billing.dto.InvoiceResponse;
import com.businessflow.billing.dto.InvoiceStatusUpdateRequest;
import com.businessflow.billing.dto.PaymentStatusUpdateRequest;
import com.businessflow.billing.entity.InvoiceEntity;
import com.businessflow.billing.entity.InvoiceSequenceEntity;
import com.businessflow.billing.entity.PaymentReceiptEvent;
import com.businessflow.billing.integration.CustomerIntegrationClient;
import com.businessflow.billing.integration.InvoiceEventPublisher;
import com.businessflow.billing.integration.SalesInvoiceSourceClient.SourceRejected;
import com.businessflow.billing.integration.SalesInvoiceSourceClient;
import com.businessflow.billing.repository.InvoiceRepository;
import com.businessflow.billing.repository.InvoiceSequenceRepository;
import com.businessflow.billing.repository.PaymentReceiptEventRepository;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;

@Service
public class InvoiceService {

    private final InvoiceRepository invoiceRepository;
    private final InvoiceSequenceRepository invoiceSequenceRepository;
    private final InvoiceEventPublisher invoiceEventPublisher;
    private final CustomerIntegrationClient customerIntegrationClient;
    private final PaymentReceiptEventRepository paymentReceiptEvents;
    private final SalesInvoiceSourceClient salesSource;

    public InvoiceService(InvoiceRepository invoiceRepository,
                          InvoiceSequenceRepository invoiceSequenceRepository,
                          InvoiceEventPublisher invoiceEventPublisher,
                          CustomerIntegrationClient customerIntegrationClient,
                          PaymentReceiptEventRepository paymentReceiptEvents,
                          SalesInvoiceSourceClient salesSource) {
        this.invoiceRepository = invoiceRepository;
        this.invoiceSequenceRepository = invoiceSequenceRepository;
        this.invoiceEventPublisher = invoiceEventPublisher;
        this.customerIntegrationClient = customerIntegrationClient;
        this.paymentReceiptEvents = paymentReceiptEvents;
        this.salesSource = salesSource;
    }

    public long countPendingInvoices() {
        return invoiceRepository.countUnpaid();
    }

    public List<InvoiceResponse> listInvoices() {
        LocalDate today = CollectionsCalendar.day(Instant.now());
        return invoiceRepository.findAll().stream().map(row -> toResponse(row, today)).toList();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CollectionsSummary collectionsSummary() {
        var bounds = CollectionsCalendar.month(Instant.now());
        // Use the amount captured by the first explicit payment, not the editable invoice total.
        BigDecimal total = paymentReceiptEvents.findCollectedTotals(bounds.from(), bounds.until())
                .stream().map(BigDecimal::valueOf).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CollectionsSummary(total, invoiceRepository.countPaidWithoutRegisteredDate());
    }

    public InvoiceResponse getInvoice(Long id) {
        return toResponse(findById(id));
    }

    @Transactional
    public InvoiceResponse createInvoice(InvoiceCreateRequest request) {
        validateInvoice(request);
        CustomerIntegrationClient.Customer customer = customerIntegrationClient.findById(request.customerId());
        InvoiceEntity saved = savePendingInvoice(customer, request.total(), lockInvoiceSequence(), null);
        invoiceEventPublisher.publishInvoiceCreated(saved);
        return toResponse(saved);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SaleIssuance issueFromSale(Long saleId, Long customerId, String authorization) {
        if (saleId == null || saleId <= 0 || customerId == null || customerId <= 0) {
            throw new IllegalArgumentException("Se requiere una venta y un cliente registrado.");
        }
        // Always verify the caller and source with the admin-protected backend, including on replay.
        var sale = salesSource.requireConfirmed(saleId, authorization);
        if (sale.customerId() != null && !customerId.equals(sale.customerId())) {
            throw new SourceRejected(HttpStatus.CONFLICT, "La factura debe pertenecer al cliente registrado de la venta.");
        }
        var available = invoiceRepository.findBySaleOrderId(saleId);
        if (available.isPresent()) return reuseSaleInvoice(available.get(), customerId);

        double total = sale.total().doubleValue();
        if (!Double.isFinite(total) || total <= 0 || BigDecimal.valueOf(total).compareTo(sale.total()) != 0) {
            throw new SourceRejected(HttpStatus.CONFLICT, "El total confirmado no puede representarse sin pérdida en Facturación.");
        }
        var customer = customerIntegrationClient.findById(customerId);
        // A claim survives timeouts/rollbacks in Billing and never releases automatically.
        // Validate the canonical amount and customer before claiming the row.
        var reservedSale = salesSource.reserveForInvoice(saleId, customer.id(), authorization);
        if (reservedSale.total().compareTo(sale.total()) != 0 || !java.util.Objects.equals(reservedSale.customerId(), sale.customerId())) {
            throw new SourceRejected(HttpStatus.CONFLICT, "El origen reservado no coincide con la venta inicial.");
        }
        // Serialize allocation and recheck after the lock; the unique database key is a second guard.
        var sequence = lockInvoiceSequence();
        available = invoiceRepository.findBySaleOrderId(saleId);
        if (available.isPresent()) return reuseSaleInvoice(available.get(), customerId);
        return new SaleIssuance(toResponse(savePendingInvoice(customer, total, sequence, saleId)), true);
    }

    private SaleIssuance reuseSaleInvoice(InvoiceEntity existing, Long customerId) {
        if (!customerId.equals(existing.getCustomerId())) {
            throw new SourceRejected(HttpStatus.CONFLICT, "La orden ya fue facturada con otro cliente; no se emitió otra factura.");
        }
        return new SaleIssuance(toResponse(existing), false);
    }

    private InvoiceSequenceEntity lockInvoiceSequence() {
        return invoiceSequenceRepository.findByNameForUpdate("invoice")
                .orElseThrow(() -> new IllegalStateException("La secuencia de facturas no está inicializada"));
    }

    private InvoiceEntity savePendingInvoice(CustomerIntegrationClient.Customer customer, Double total,
                                             InvoiceSequenceEntity sequence, Long saleId) {
        long nextNumber = sequence.getNextValue();
        sequence.setNextValue(nextNumber + 1);
        invoiceSequenceRepository.save(sequence);
        String number = String.format("FAC-%05d", nextNumber);
        Instant issued = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        InvoiceEntity entity = new InvoiceEntity(customer.id(), customer.name(), number,
                "Pendiente", total, "Pendiente", CollectionsCalendar.day(issued).plusDays(15).format(CollectionsCalendar.DUE_FORMAT));
        entity.recordIssuance(java.time.LocalDateTime.ofInstant(issued, java.time.ZoneOffset.UTC));
        if (saleId != null) entity.linkToSaleOrder(saleId);
        return invoiceRepository.save(entity);
    }

    public record SaleIssuance(InvoiceResponse invoice, boolean created) { }

    public InvoiceResponse updateInvoice(Long id, InvoiceCreateRequest request) {
        validateInvoice(request);
        InvoiceEntity entity = findById(id);
        ensureUnlinked(entity);
        CustomerIntegrationClient.Customer customer = customerIntegrationClient.findById(request.customerId());
        entity.setCustomerId(customer.id());
        entity.setCustomerName(customer.name());
        entity.setTotal(request.total());
        entity.setDueDate(CollectionsCalendar.day(Instant.now()).plusDays(15).format(CollectionsCalendar.DUE_FORMAT));
        return toResponse(invoiceRepository.save(entity));
    }

    public InvoiceResponse updateInvoiceStatus(Long id, InvoiceStatusUpdateRequest request) {
        if (request == null || request.status() == null || request.status().isBlank()) {
            throw new IllegalArgumentException("El estado de la factura es obligatorio");
        }
        InvoiceEntity entity = findById(id);
        entity.setStatus(request.status().trim());
        return toResponse(invoiceRepository.save(entity));
    }

    @Transactional
    public InvoiceResponse updatePaymentStatus(Long id, PaymentStatusUpdateRequest request) {
        String status = request == null || request.paymentStatus() == null ? "" : request.paymentStatus().trim();
        if (!"Pendiente".equals(status) && !"Pagada".equals(status)) {
            throw new IllegalArgumentException("El estado de pago debe ser Pendiente o Pagada");
        }
        InvoiceEntity entity = invoiceRepository.findByIdForPaymentUpdate(id)
                .orElseThrow(() -> new IllegalArgumentException("Factura no encontrada: " + id));
        if ("Pagada".equals(status) && !"Pagada".equals(entity.getPaymentStatus())
                && !paymentReceiptEvents.existsById(id)) {
            if (entity.getCustomerId() == null || entity.getCustomerId() <= 0
                    || entity.getCustomerName() == null || entity.getCustomerName().isBlank()
                    || entity.getNumber() == null || entity.getNumber().isBlank()
                    || entity.getTotal() == null || !Double.isFinite(entity.getTotal()) || entity.getTotal() <= 0) {
                throw new IllegalArgumentException("La factura debe tener cliente, folio interno y total válido para registrar su pago");
            }
            paymentReceiptEvents.save(new PaymentReceiptEvent(entity));
        }
        entity.setPaymentStatus(status);
        return toResponse(invoiceRepository.save(entity));
    }

    public void deleteInvoice(Long id) {
        InvoiceEntity entity = findById(id);
        ensureUnlinked(entity);
        invoiceRepository.delete(entity);
    }

    private void ensureUnlinked(InvoiceEntity entity) {
        if (entity.getSaleOrderId() != null) {
            throw new SourceRejected(HttpStatus.CONFLICT,
                    "Una factura vinculada a una venta no admite cambiar sus datos ni eliminarse.");
        }
    }

    private InvoiceEntity findById(Long id) {
        return invoiceRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Factura no encontrada: " + id));
    }

    private void validateInvoice(InvoiceCreateRequest request) {
        if (request == null || request.customerId() == null || request.customerId() <= 0) {
            throw new IllegalArgumentException("El customerId es obligatorio");
        }
        if (request.total() == null || !Double.isFinite(request.total()) || request.total() <= 0) {
            throw new IllegalArgumentException("El total debe ser mayor que cero");
        }
    }

    private InvoiceResponse toResponse(InvoiceEntity entity) {
        return toResponse(entity, CollectionsCalendar.day(Instant.now()));
    }

    private InvoiceResponse toResponse(InvoiceEntity entity, LocalDate today) {
        return new InvoiceResponse(
                entity.getId(),
                entity.getCustomerId(),
                entity.getCustomerName(),
                entity.getNumber(),
                entity.getStatus(),
                entity.getTotal(),
                entity.getPaymentStatus(),
                entity.getDueDate(),
                entity.getSaleOrderId(),
                CollectionsCalendar.status(entity.getPaymentStatus(), entity.getDueDate(), today)
        );
    }
}
