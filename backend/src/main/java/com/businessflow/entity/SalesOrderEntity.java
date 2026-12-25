package com.businessflow.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

@Entity
@Table(name = "sales_order_entity")
public class SalesOrderEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "quotation_id", unique = true)
    private Long quotationId;

    @Column(name = "customer_id")
    private Long customerId;

    @Column(name = "customer_name", nullable = false)
    private String customerName;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "product_name", nullable = false)
    private String productName;

    @Column(name = "product_sku", nullable = false)
    private String productSku;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "unit_price", nullable = false, precision = 19, scale = 4)
    private BigDecimal unitPrice;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal total;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "inventory_applied", nullable = false)
    private boolean inventoryApplied;

    @Column(name = "cancellation_guard_enabled", nullable = false)
    private boolean cancellationGuardEnabled;

    @Column(name = "confirmed_at")
    private LocalDateTime confirmedAt;

    @Column(name = "stock_item_id")
    private Long stockItemId;

    @Column(name = "invoice_reserved_customer_id")
    private Long invoiceReservedCustomerId;

    @Column(name = "invoice_reserved_at")
    private LocalDateTime invoiceReservedAt;

    protected SalesOrderEntity() { }

    public SalesOrderEntity(String customerName, Long productId, String productName, String productSku,
                            int quantity, BigDecimal unitPrice, BigDecimal total, String status) {
        this.customerName = customerName;
        this.productId = productId;
        this.productName = productName;
        this.productSku = productSku;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.total = total;
        this.status = status;
        this.cancellationGuardEnabled = true;
    }

    public static SalesOrderEntity forBuyer(Long customerId, String customer, Long productId, String productName,
                                           String sku, int quantity, BigDecimal unitPrice, BigDecimal total, String status) {
        var sale = new SalesOrderEntity(customer, productId, productName, sku, quantity, unitPrice, total, status);
        sale.customerId = customerId;
        return sale;
    }

    public static SalesOrderEntity fromQuotation(Long quotationId, Long customerId, String customer, Long productId,
                                                String productName, String sku, int quantity,
                                                BigDecimal unitPrice, BigDecimal total) {
        var sale = forBuyer(customerId, customer, productId, productName, sku, quantity, unitPrice, total, "Borrador");
        sale.quotationId = quotationId;
        return sale;
    }

    public Long getCustomerId() { return customerId; }
    public Long getQuotationId() { return quotationId; }
    public Long getId() { return id; }
    public String getCustomerName() { return customerName; }
    public Long getProductId() { return productId; }
    public String getProductName() { return productName; }
    public String getProductSku() { return productSku; }
    public int getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getTotal() { return total; }
    public String getTotalExact() { return total == null ? null : total.stripTrailingZeros().toPlainString(); }
    public String getUnitPriceExact() { return unitPrice == null ? null : unitPrice.stripTrailingZeros().toPlainString(); }
    public String getStatus() { return status; }
    public boolean isInventoryApplied() { return inventoryApplied; }

    public boolean isCancellationGuardEnabled() { return cancellationGuardEnabled; }
    public LocalDateTime getConfirmedAt() { return confirmedAt; }
    public Long getStockItemId() { return stockItemId; }
    public Long getInvoiceReservedCustomerId() { return invoiceReservedCustomerId; }

    public void markConfirmedWithInventory(Long itemId) {
        status = "Confirmada";
        inventoryApplied = true;
        stockItemId = itemId;
        if (confirmedAt == null) confirmedAt = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);
    }

    public void reserveInvoiceCustomer(Long customerId, LocalDateTime reservedAt) {
        invoiceReservedCustomerId = customerId;
        invoiceReservedAt = reservedAt;
    }

    public void markCancelled() {
        status = "Anulada";
    }
}
