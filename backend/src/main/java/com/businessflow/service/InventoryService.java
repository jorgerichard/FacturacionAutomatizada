package com.businessflow.service;

import com.businessflow.dto.InventoryItemCreateRequest;
import com.businessflow.dto.InventoryItemResponse;
import com.businessflow.dto.InventoryMovementRequest;
import com.businessflow.entity.InventoryItemEntity;
import com.businessflow.repository.InventoryRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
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

        return applyMovement(request.sku().trim(), "IN".equals(request.type()), request.quantity().intValue(), null);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Long deductForConfirmedSale(String sku, int quantity) {
        if (sku == null || sku.isBlank() || sku.length() > 255 || quantity <= 0) {
            throw new MovementRejected(HttpStatus.CONFLICT, "La orden no tiene SKU o cantidad válidos para descontar stock.");
        }
        return applyMovement(sku, false, quantity, null).id();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void restoreFromCancelledSale(String sku, Long itemId, int quantity) {
        if (sku == null || sku.isBlank() || sku.length() > 255 || itemId == null || quantity <= 0) {
            throw new MovementRejected(HttpStatus.CONFLICT, "No existe un descuento verificable para reponer esta orden.");
        }
        applyMovement(sku, true, quantity, itemId);
    }

    private InventoryItemResponse applyMovement(String sku, boolean incoming, int quantity, Long expectedItemId) {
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
        if (expectedItemId != null && !expectedItemId.equals(item.getId())) {
            throw new MovementRejected(HttpStatus.CONFLICT, "El SKU ya no corresponde al registro original de inventario.");
        }
        Integer stock = item.getStock();
        if (stock == null || stock < 0) {
            throw new MovementRejected(HttpStatus.CONFLICT, "El stock actual no es válido.");
        }

        long updated = (long) stock + (incoming ? quantity : -quantity);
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
