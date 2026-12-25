package com.businessflow.billing.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Column;
import java.time.LocalDateTime;
import java.math.BigDecimal;

@Entity
@Table(name = "billing_invoices")
public class InvoiceEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sale_order_id", unique = true)
    private Long saleOrderId;

    private Long customerId;
    private String customerName;

    @Column(unique = true)
    private String number;
    private String status;
    @Column(precision = 19, scale = 4)
    private BigDecimal total;
    private String paymentStatus;
    private String dueDate;

    @Column(name = "issued_at", updatable = false)
    private LocalDateTime issuedAt;

    public InvoiceEntity() {
    }

    public InvoiceEntity(Long customerId, String customerName, String number, String status, BigDecimal total, String paymentStatus, String dueDate) {
        this.customerId = customerId;
        this.customerName = customerName;
        this.number = number;
        this.status = status;
        this.total = total;
        this.paymentStatus = paymentStatus;
        this.dueDate = dueDate;
    }

    public LocalDateTime getIssuedAt() { return issuedAt; }
    public void recordIssuance(LocalDateTime utc) {
        if (issuedAt == null) issuedAt = java.util.Objects.requireNonNull(utc);
    }

    public Long getId() { return id; }
    public Long getSaleOrderId() { return saleOrderId; }
    public Long getCustomerId() { return customerId; }
    public String getCustomerName() { return customerName; }
    public String getNumber() { return number; }
    public String getStatus() { return status; }
    public BigDecimal getTotal() { return total; }
    public String getPaymentStatus() { return paymentStatus; }
    public String getDueDate() { return dueDate; }

    public void linkToSaleOrder(Long id) { this.saleOrderId = id; }
    public void setCustomerId(Long customerId) { this.customerId = customerId; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }
    public void setTotal(BigDecimal total) { this.total = total; }
    public void setDueDate(String dueDate) { this.dueDate = dueDate; }
    public void setStatus(String status) { this.status = status; }
    public void setPaymentStatus(String paymentStatus) { this.paymentStatus = paymentStatus; }
}
