package com.businessflow.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

public record QuotationResponse(Long id, String customerName, String productName, Integer quantity, BigDecimal total,
                                Long productId, String sku, BigDecimal unitPrice, Long saleId, boolean convertible, Long customerId) {
    @JsonProperty("unitPriceExact") public String unitPriceExact() { return unitPrice == null ? null : unitPrice.stripTrailingZeros().toPlainString(); }
    @JsonProperty("totalExact") public String totalExact() { return total == null ? null : total.stripTrailingZeros().toPlainString(); }
}
