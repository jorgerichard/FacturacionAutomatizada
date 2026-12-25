package com.businessflow.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Column;
import java.math.BigDecimal;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
public class QuotationEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String customerName;
    private Long customerId;
    private String productName;
    private Integer quantity;
    @Column(precision = 19, scale = 4)
    private BigDecimal total;
    private Long productId;
    private String productSku;
    @Column(precision = 19, scale = 4)
    private BigDecimal unitPrice;
    @Column(precision = 19, scale = 4)
    private BigDecimal quotedTotal;

    public QuotationEntity() {
    }

    public QuotationEntity(String customerName, String productName, Integer quantity, BigDecimal total) {
        this.customerName = customerName;
        this.productName = productName;
        this.quantity = quantity;
        this.total = total;
    }

    public QuotationEntity(Long customerId, String customerName, Long productId, String productName, String productSku,
                           Integer quantity, BigDecimal unitPrice, BigDecimal quotedTotal) {
        this(customerName, productName, quantity, quotedTotal);
        this.customerId = customerId;
        this.productId = productId;
        this.productSku = productSku;
        this.unitPrice = unitPrice;
        this.quotedTotal = quotedTotal;
    }

    public Long getCustomerId() { return customerId; }
    public Long getProductId() { return productId; }
    public String getProductSku() { return productSku; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getQuotedTotal() { return quotedTotal; }

    public Long getId() {
        return id;
    }

    public String getCustomerName() {
        return customerName;
    }

    public String getProductName() {
        return productName;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public BigDecimal getTotal() {
        return total;
    }
}
