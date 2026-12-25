package com.businessflow.controller;

import com.businessflow.dto.InventoryItemCreateRequest;
import com.businessflow.dto.InventoryItemResponse;
import com.businessflow.dto.InventoryMovementRequest;
import com.businessflow.service.InventoryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping
    public List<InventoryItemResponse> listInventory() {
        return inventoryService.listInventory();
    }

    @PostMapping("/movements")
    public InventoryItemResponse registerMovement(@RequestBody InventoryMovementRequest request) {
        return inventoryService.registerMovement(request);
    }

    @ExceptionHandler(InventoryService.MovementRejected.class)
    public ResponseEntity<Map<String, String>> movementRejected(InventoryService.MovementRejected error) {
        return ResponseEntity.status(error.status()).body(Map.of("message", error.getMessage()));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryItemResponse createInventoryItem(@RequestBody InventoryItemCreateRequest request) {
        return inventoryService.createInventoryItem(request);
    }
    // Deserialization errors must not be redispatched to a protected /error route.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> invalidBody(HttpMessageNotReadableException error) {
        return ResponseEntity.badRequest().body(Map.of("message", "Solicitud inválida. Usa valores numéricos válidos."));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of(
                "message", error.getReason() == null ? "Solicitud rechazada." : error.getReason()));
    }
}
