package com.businessflow.repository;

import com.businessflow.entity.InventoryItemEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface InventoryRepository extends JpaRepository<InventoryItemEntity, Long> {
    boolean existsBySkuIgnoreCase(String sku);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select item from InventoryItemEntity item where item.sku = :sku order by item.id")
    List<InventoryItemEntity> lockSkuMatches(@Param("sku") String sku);
}
