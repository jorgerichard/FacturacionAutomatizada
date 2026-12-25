package com.businessflow.billing.controller;

import com.businessflow.billing.dto.CollectionsSummary;
import com.businessflow.billing.dto.InvoiceCreateRequest;
import com.businessflow.billing.dto.InvoiceResponse;
import com.businessflow.billing.dto.InvoiceStatusUpdateRequest;
import com.businessflow.billing.dto.PaymentStatusUpdateRequest;
import com.businessflow.billing.service.InvoiceService;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/invoices")
public class InvoiceController {

    private final InvoiceService invoiceService;

    public InvoiceController(InvoiceService invoiceService) {
        this.invoiceService = invoiceService;
    }

    @GetMapping
    public List<InvoiceResponse> listInvoices() {
        return invoiceService.listInvoices();
    }

    @GetMapping("/pending-count")
    public Map<String, Long> countPendingInvoices() {
        return Map.of("count", invoiceService.countPendingInvoices());
    }

    @GetMapping("/collections-summary")
    public CollectionsSummary collectionsSummary() {
        return invoiceService.collectionsSummary();
    }

    @GetMapping("/{id}")
    public InvoiceResponse getInvoice(@PathVariable Long id) {
        return invoiceService.getInvoice(id);
    }

    @GetMapping("/{id}/receipt-source")
    public InvoiceService.ReceiptSource receiptSource(@PathVariable Long id) {
        return invoiceService.receiptSource(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceResponse createInvoice(@RequestBody InvoiceCreateRequest request) {
        return invoiceService.createInvoice(request);
    }

    @PostMapping("/from-sale/{saleId}")
    public ResponseEntity<InvoiceResponse> issueFromSale(
            @PathVariable Long saleId,
            @RequestBody SaleInvoiceRequest request,
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        Long customerId;
        try {
            customerId = request.customerId() == null ? null : request.customerId().longValueExact();
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("El cliente debe identificarse con un número entero.");
        }
        var issued = invoiceService.issueFromSale(saleId, customerId, authorization);
        return ResponseEntity.status(issued.created() ? HttpStatus.CREATED : HttpStatus.OK).body(issued.invoice());
    }

    public record SaleInvoiceRequest(BigDecimal customerId) { }

    @PutMapping("/{id}")
    public InvoiceResponse updateInvoice(@PathVariable Long id, @RequestBody InvoiceCreateRequest request) {
        return invoiceService.updateInvoice(id, request);
    }

    @PutMapping("/{id}/status")
    public InvoiceResponse updateInvoiceStatus(@PathVariable Long id, @RequestBody InvoiceStatusUpdateRequest request) {
        return invoiceService.updateInvoiceStatus(id, request);
    }

    @PutMapping("/{id}/payment-status")
    public InvoiceResponse updatePaymentStatus(@PathVariable Long id, @RequestBody PaymentStatusUpdateRequest request) {
        return invoiceService.updatePaymentStatus(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteInvoice(@PathVariable Long id) {
        invoiceService.deleteInvoice(id);
    }
}
