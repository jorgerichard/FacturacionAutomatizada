package com.businessflow.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
public record InventoryItemResponse(Long id, String name, String sku, Integer stock, BigDecimal price) {
    @JsonProperty("priceExact") public String priceExact() {
        return price == null ? null : price.stripTrailingZeros().toPlainString();
    }
}
