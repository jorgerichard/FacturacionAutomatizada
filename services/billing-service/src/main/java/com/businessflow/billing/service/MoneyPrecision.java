package com.businessflow.billing.service;

import java.math.BigDecimal;

/**
 * Transitional guard while Receipt still uses DOUBLE.
 * Match the DECIMAL(19,4) domain of confirmed sales and reject, never round,
 * values that cannot survive the current downstream receipt contract.
 */
final class MoneyPrecision {
    private static final BigDecimal MAX = new BigDecimal("999999999999999.9999");

    private MoneyPrecision() { }

    static boolean isRepresentable(BigDecimal value) {
        if (value == null || value.signum() <= 0 || value.compareTo(MAX) > 0
                || value.stripTrailingZeros().scale() > 4) {
            return false;
        }
        double legacy = value.doubleValue();
        return Double.isFinite(legacy) && legacy > 0
                && BigDecimal.valueOf(legacy).compareTo(value) == 0;
    }

    static boolean isStoredAmountValid(BigDecimal value) {
        return isRepresentable(value);
    }
}
