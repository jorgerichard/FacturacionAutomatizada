package com.businessflow.billing.dto;

import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonProperty;

public record CollectionsSummary(BigDecimal collectedThisMonth, long paidWithoutRegisteredDate) {
    @JsonProperty("collectedThisMonthExact")
    public String collectedThisMonthExact() {
        return collectedThisMonth == null ? null : collectedThisMonth.stripTrailingZeros().toPlainString();
    }
}
