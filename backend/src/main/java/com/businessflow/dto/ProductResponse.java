package com.businessflow.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
public record ProductResponse(Long id, String name, String sku, BigDecimal price) {
    @JsonProperty("priceExact") public String priceExact() {
        return price == null ? null : price.stripTrailingZeros().toPlainString();
    }
}
