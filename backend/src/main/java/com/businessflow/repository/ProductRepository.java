package com.businessflow.repository;

import com.businessflow.entity.ProductEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ProductRepository extends JpaRepository<ProductEntity, Long> {
    boolean existsBySkuIgnoreCaseAndIdNot(String sku, Long id);
}
