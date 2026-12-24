package com.businessflow.dto;

import java.math.BigDecimal;

public record QuotationResponse(Long id, String customerName, String productName, Integer quantity, BigDecimal total,
                                Long productId, String sku, BigDecimal unitPrice, Long saleId, boolean convertible, Long customerId) {}
