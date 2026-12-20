package com.businessflow.service;

import com.businessflow.dto.InventoryItemCreateRequest;
import com.businessflow.dto.InventoryItemResponse;
import com.businessflow.dto.InventoryMovementRequest;
import com.businessflow.entity.InventoryItemEntity;
import com.businessflow.repository.InventoryRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class InventoryService {

    private final InventoryRepository inventoryRepository;

    public InventoryService(InventoryRepository inventoryRepository) {
        this.inventoryRepository = inventoryRepository;
    }

    public List<InventoryItemResponse> listInventory() {
        return inventoryRepository.findAll().stream()
                .map(this::toResponse)
                .toList();
    }

    public InventoryItemResponse createInventoryItem(InventoryItemCreateRequest request) {
        InventoryItemEntity entity = inventoryRepository.save(new InventoryItemEntity(request.name(), request.sku(), request.stock(), request.price()));
        return toResponse(entity);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public InventoryItemResponse registerMovement(InventoryMovementRequest request) {
        if (request == null || request.sku() == null || request.sku().isBlank()
                || request.sku().trim().length() > 255) {
            throw new MovementRejected(HttpStatus.BAD_REQUEST, "Ingresa un SKU válido.");
        }
        if (!"IN".equals(request.type()) && !"OUT".equals(request.type())) {
            throw new MovementRejected(HttpStatus.BAD_REQUEST, "Selecciona ingreso o salida.");
        }
        if (request.quantity() == null || !request.quantity().isIntegralNumber()
                || !request.quantity().canConvertToInt() || request.quantity().intValue() <= 0) {
            throw new MovementRejected(HttpStatus.BAD_REQUEST, "Ingresa una cantidad entera mayor que cero.");
        }

        String sku = request.sku().trim();
        // The database collation can be case-insensitive. Keep the lock but require exact SKU equality.
        var matches = inventoryRepository.lockSkuMatches(sku).stream()
                .filter(item -> sku.equals(item.getSku()))
                .toList();
        if (matches.isEmpty()) {
            throw new MovementRejected(HttpStatus.NOT_FOUND, "No se encontró el SKU indicado.");
        }
        if (matches.size() != 1) {
            throw new MovementRejected(HttpStatus.CONFLICT, "El SKU está duplicado; corrígelo antes de mover stock.");
        }
        InventoryItemEntity item = matches.get(0);
        Integer stock = item.getStock();
        if (stock == null || stock < 0) {
            throw new MovementRejected(HttpStatus.CONFLICT, "El stock actual no es válido.");
        }

        long quantity = request.quantity().intValue();
        long updated = stock + ("IN".equals(request.type()) ? quantity : -quantity);
        if (updated < 0) {
            throw new MovementRejected(HttpStatus.CONFLICT, "Stock insuficiente para registrar la salida.");
        }
        if (updated > Integer.MAX_VALUE) {
            throw new MovementRejected(HttpStatus.CONFLICT, "El ingreso supera el límite de stock.");
        }

        item.setStock((int) updated);
        // This corrects the current balance; it does not create a movement-history record.
        return toResponse(item);
    }

    public static final class MovementRejected extends RuntimeException {
        private final HttpStatus status;

        private MovementRejected(HttpStatus status, String message) {
            super(message);
            this.status = status;
        }

        public HttpStatus status() {
            return status;
        }
    }

    private InventoryItemResponse toResponse(InventoryItemEntity entity) {
        return new InventoryItemResponse(entity.getId(), entity.getName(), entity.getSku(), entity.getStock(), entity.getPrice());
    }
}
