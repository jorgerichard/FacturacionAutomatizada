package com.businessflow.repository;

import com.businessflow.entity.SalesOrderEntity;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SalesOrderRepository extends JpaRepository<SalesOrderEntity, Long> {
    Optional<SalesOrderEntity> findByQuotationId(Long quotationId);
    List<SalesOrderEntity> findByQuotationIdIn(List<Long> quotationIds);
    boolean existsByProductId(Long productId);
    boolean existsByProductSkuIgnoreCase(String sku);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select sale from SalesOrderEntity sale where sale.id = :id")
    Optional<SalesOrderEntity> lockById(@Param("id") Long id);
}
