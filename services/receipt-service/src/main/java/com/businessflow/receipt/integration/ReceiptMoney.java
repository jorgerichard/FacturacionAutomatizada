package com.businessflow.receipt.integration;

import java.math.BigDecimal;

public final class ReceiptMoney {
    private static final BigDecimal MAX = new BigDecimal("999999999999999.9999");
    private ReceiptMoney() { }
    public static boolean isValid(BigDecimal amount) {
        return amount != null && amount.signum() > 0 && amount.compareTo(MAX) <= 0
                && amount.stripTrailingZeros().scale() <= 4;
    }
}
