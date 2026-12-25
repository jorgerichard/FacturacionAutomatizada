package com.businessflow.billing.dto;

import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonProperty;

public record InvoiceResponse(
        Long id,
        Long customerId,
        String customerName,
        String number,
        String status,
        Double total,
        String paymentStatus,
        String dueDate,
        Long saleOrderId,
        String collectionStatus,
        boolean paymentRegistered
) {
    @JsonProperty("totalExact")
    public String totalExact() {
        return total == null || !Double.isFinite(total) ? null : BigDecimal.valueOf(total).stripTrailingZeros().toPlainString();
    }
}
