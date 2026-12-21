package com.businessflow.billing.dto;

import java.math.BigDecimal;

public record CollectionsSummary(BigDecimal collectedThisMonth, long paidWithoutRegisteredDate) {}
