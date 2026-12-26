package com.businessflow.dto;

import java.math.BigDecimal;
import com.fasterxml.jackson.databind.JsonNode;

public record InventoryItemCreateRequest(String name, String sku, JsonNode stock, BigDecimal price) {
}
