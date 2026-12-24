package com.businessflow.service;

import com.businessflow.dto.ProductResponse;
import com.businessflow.dto.ProductUpdateRequest;
import com.businessflow.entity.ProductEntity;
import com.businessflow.repository.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
public class ProductService {

    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public List<ProductResponse> listProducts() {
        return productRepository.findAll().stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public ProductResponse updateProduct(Long id, ProductUpdateRequest request) {
        if (request == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Producto requerido.");
        productRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Producto no encontrado."));
        String name = MasterDataValidation.required(request.name(), "Nombre");
        String sku = MasterDataValidation.required(request.sku(), "SKU");
        Double price = MasterDataValidation.price(request.price());
        if (productRepository.existsBySkuIgnoreCaseAndIdNot(sku, id)) {
            throw MasterDataValidation.duplicateSku();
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
