package com.businessflow.dto;

import com.fasterxml.jackson.databind.JsonNode;

public record InventoryItemCreateRequest(String name, String sku, JsonNode stock, Double price) {
}
