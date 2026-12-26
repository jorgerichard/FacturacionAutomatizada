package com.businessflow.service;

import java.math.BigDecimal;
import com.businessflow.dto.ProductResponse;
import com.businessflow.dto.ProductUpdateRequest;
import com.businessflow.entity.ProductEntity;
import com.businessflow.repository.ProductRepository;
import com.businessflow.repository.InventoryRepository;
import com.businessflow.repository.SalesOrderRepository;
import org.springframework.transaction.annotation.Isolation;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ProductService {

    private final ProductRepository productRepository;
    private final InventoryRepository inventoryRepository;
    private final SalesOrderRepository salesOrderRepository;

    public ProductService(ProductRepository productRepository, InventoryRepository inventoryRepository,
                          SalesOrderRepository salesOrderRepository) {
        this.productRepository = productRepository;
        this.inventoryRepository = inventoryRepository;
        this.salesOrderRepository = salesOrderRepository;
    }

    public List<ProductResponse> listProducts() {
        return productRepository.findAll().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ProductResponse updateProduct(Long id, ProductUpdateRequest request) {
        if (request == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Producto requerido.");
        ProductEntity current = productRepository.lockById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Producto no encontrado."));
        String name = MasterDataValidation.required(request.name(), "Nombre");
        String sku = MasterDataValidation.required(request.sku(), "SKU");
        BigDecimal price = MasterDataValidation.price(request.price());
        if (productRepository.existsBySkuIgnoreCaseAndIdNot(sku, id)) {
            throw MasterDataValidation.duplicateSku();
        }
        if (!Objects.equals(current.getSku(), sku)) {
            // Keep the code stable once inventory or a sale has used its identity.
            // Prevent claiming an existing inventory or historical sales code as well.
            if (salesOrderRepository.existsByProductId(id)
                    || (current.getSku() != null && (inventoryRepository.existsBySkuIgnoreCase(current.getSku())
                        || salesOrderRepository.existsByProductSkuIgnoreCase(current.getSku())))
                    || inventoryRepository.existsBySkuIgnoreCase(sku)
                    || salesOrderRepository.existsByProductSkuIgnoreCase(sku)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "No se puede cambiar un SKU vinculado a inventario o ventas. Requiere conciliación.");
            }
        }
        ProductEntity entity = new ProductEntity(name, sku, price);
        entity.setId(id);
        try {
            return toResponse(productRepository.saveAndFlush(entity));
        } catch (DataIntegrityViolationException ex) {
            // The MySQL unique index also arbitrates concurrent updates.
            throw MasterDataValidation.duplicateSku();
        }
    }

    private ProductResponse toResponse(ProductEntity entity) {
        return new ProductResponse(entity.getId(), entity.getName(), entity.getSku(), entity.getPrice());
    }
}
