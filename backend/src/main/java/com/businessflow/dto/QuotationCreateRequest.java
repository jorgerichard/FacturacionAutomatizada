package com.businessflow.dto;

import java.math.BigDecimal;

public record QuotationCreateRequest(String customerName, BigDecimal productId, BigDecimal quantity, BigDecimal customerId) {}
