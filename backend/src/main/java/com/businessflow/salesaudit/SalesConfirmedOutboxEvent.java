package com.businessflow.salesaudit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

@Entity
@Table(name = "sales_confirmed_outbox")
public class SalesConfirmedOutboxEvent {
    @Id
    @Column(name = "event_id", length = 36, nullable = false)
    private String eventId;

    @Column(name = "sale_id", nullable = false)
    private Long saleId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "occurred_at", nullable = false)
    private LocalDateTime occurredAt;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    protected SalesConfirmedOutboxEvent() { }

    SalesConfirmedOutboxEvent(String eventId, Long saleId, Long productId, int quantity, LocalDateTime occurredAt) {
        this.eventId = eventId;
        this.saleId = saleId;
        this.productId = productId;
        this.quantity = quantity;
        this.occurredAt = occurredAt;
    }

    public String getEventId() { return eventId; }
    public Long getSaleId() { return saleId; }
    public Long getProductId() { return productId; }
    public int getQuantity() { return quantity; }
    public LocalDateTime getOccurredAt() { return occurredAt; }
    public LocalDateTime getSentAt() { return sentAt; }
}
