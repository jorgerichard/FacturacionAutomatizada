package com.businessflow.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

@Entity
@Table(name = "sales_order_cancellations")
public class SalesOrderCancellationEntity {
    @Id
    @Column(name = "sale_id")
    private Long saleId;

    @Column(nullable = false)
    private String reason;

    @Column(nullable = false)
    private String actor;

    @Column(name = "cancelled_at", nullable = false)
    private LocalDateTime cancelledAt;

    @Column(name = "stock_sku")
    private String stockSku;

    @Column(name = "stock_item_id")
    private Long stockItemId;

    @Column(name = "restored_quantity", nullable = false)
    private int restoredQuantity;

    protected SalesOrderCancellationEntity() { }

    public SalesOrderCancellationEntity(Long saleId, String reason, String actor, LocalDateTime cancelledAt,
                                        String stockSku, Long stockItemId, int restoredQuantity) {
        this.saleId = saleId;
        this.reason = reason;
        this.actor = actor;
        this.cancelledAt = cancelledAt;
        this.stockSku = stockSku;
        this.stockItemId = stockItemId;
        this.restoredQuantity = restoredQuantity;
    }

    public String getReason() { return reason; }
    public String getActor() { return actor; }
    public LocalDateTime getCancelledAt() { return cancelledAt; }
    public int getRestoredQuantity() { return restoredQuantity; }
}
