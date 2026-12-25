package com.businessflow.billing.dto;

import java.math.BigDecimal;

public record InvoiceCreateRequest(Long customerId, BigDecimal total) {
}
