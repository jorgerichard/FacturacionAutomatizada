package com.businessflow.dto;

import java.math.BigDecimal;
public record ProductUpdateRequest(String name, String sku, BigDecimal price) {
}
