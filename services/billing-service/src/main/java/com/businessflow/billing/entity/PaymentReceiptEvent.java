package com.businessflow.billing.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.math.BigDecimal;

@Entity
@Table(name = "billing_payment_receipt_outbox")
public class PaymentReceiptEvent {
    @Id
    @Column(name = "invoice_id")
    private Long invoiceId;
    private String invoiceNumber;
    private Long customerId;
    private String customerName;
    @Column(precision = 19, scale = 4, nullable = false)
    private BigDecimal total;
    private Instant confirmedAt;
    private Instant publishedAt;

    protected PaymentReceiptEvent() {
    }

    public PaymentReceiptEvent(InvoiceEntity invoice) {
        this.invoiceId = invoice.getId();
        this.invoiceNumber = invoice.getNumber();
        this.customerId = invoice.getCustomerId();
        this.customerName = invoice.getCustomerName();
        this.total = invoice.getTotal();
        this.confirmedAt = Instant.now();
    }

    public Long getInvoiceId() { return invoiceId; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public Long getCustomerId() { return customerId; }
    public String getCustomerName() { return customerName; }
    public BigDecimal getTotal() { return total; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public void markPublished() { this.publishedAt = Instant.now(); }
}
