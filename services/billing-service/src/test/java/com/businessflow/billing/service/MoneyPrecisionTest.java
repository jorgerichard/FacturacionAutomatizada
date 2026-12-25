package com.businessflow.billing.service;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MoneyPrecisionTest {
    @Test
    void acceptsExactDecimalDomainWithoutSilentRounding() {
        for (String value : new String[]{"0.0001", "24.5678", "1250.500000", "999999999999999", "900719925474099.1234", "999999999999999.9999"}) {
            assertTrue(MoneyPrecision.isRepresentable(new BigDecimal(value)), value);
        }
        for (String value : new String[]{"0", "-1", "0.00001", "1250.50000000000001",
                "999999999999999.99991", "1000000000000000", "1e1000", "1e-1000"}) {
            assertFalse(MoneyPrecision.isRepresentable(new BigDecimal(value)), value);
        }
        assertFalse(MoneyPrecision.isRepresentable(null));
        assertFalse(MoneyPrecision.isStoredAmountValid(null));
        assertFalse(MoneyPrecision.isStoredAmountValid(new BigDecimal("0.00001")));
    }
}
