package com.businessflow.dto;

import com.fasterxml.jackson.databind.JsonNode;

public record InventoryMovementRequest(String sku, String type, JsonNode quantity) {
}
