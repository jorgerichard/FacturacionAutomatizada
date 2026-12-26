package com.businessflow.billing.service;

import java.math.BigDecimal;

/** Positive CLP amount in the shared Billing/Receipt DECIMAL(19,4) domain. Never round. */
final class MoneyPrecision {
    private static final BigDecimal MAX = new BigDecimal("999999999999999.9999");

    private MoneyPrecision() { }

    static boolean isRepresentable(BigDecimal value) {
        return value != null && value.signum() > 0 && value.compareTo(MAX) <= 0
                && value.stripTrailingZeros().scale() <= 4;
    }

    static boolean isStoredAmountValid(BigDecimal value) {
        return isRepresentable(value);
    }
}
