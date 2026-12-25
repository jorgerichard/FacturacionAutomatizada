package com.businessflow.service;

import java.math.BigDecimal;
import com.businessflow.dto.ProductResponse;
import com.businessflow.dto.ProductUpdateRequest;
import com.businessflow.entity.ProductEntity;
import com.businessflow.repository.ProductRepository;
import com.businessflow.repository.InventoryRepository;
import com.businessflow.repository.SalesOrderRepository;
import org.springframework.web.server.ResponseStatusException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ProductServiceTest {

    @Mock
    private ProductRepository productRepository;

    @Mock private InventoryRepository inventoryRepository;
    @Mock private SalesOrderRepository salesOrderRepository;

    @InjectMocks
    private ProductService productService;

    @Test
    void updateProductPersistsChanges() {
        ProductEntity entity = new ProductEntity("Viejo", "SKU-01", new BigDecimal("100"));
        when(productRepository.lockById(1L)).thenReturn(Optional.of(entity));
        when(productRepository.saveAndFlush(any(ProductEntity.class))).thenAnswer(invocation -> invocation.getArgument(0));

        ProductResponse response = productService.updateProduct(1L, new ProductUpdateRequest("Nuevo", "SKU-02", new BigDecimal("200")));

        assertEquals("Nuevo", response.name());
        assertEquals("SKU-02", response.sku());
        assertEquals(0, new BigDecimal("200").compareTo(response.price()));
        verify(productRepository).saveAndFlush(any(ProductEntity.class));
    }
    @Test
    void linkedSkuCannotBeReassigned() {
        ProductEntity entity = new ProductEntity("En uso", "SKU-01", new BigDecimal("100"));
        when(productRepository.lockById(1L)).thenReturn(Optional.of(entity));
        when(salesOrderRepository.existsByProductId(1L)).thenReturn(true);
        var error = assertThrows(ResponseStatusException.class,
                () -> productService.updateProduct(1L, new ProductUpdateRequest("Nuevo", "SKU-02", new BigDecimal("200"))));
        assertEquals(409, error.getStatusCode().value());
        verify(productRepository, never()).saveAndFlush(any(ProductEntity.class));
    }
}
