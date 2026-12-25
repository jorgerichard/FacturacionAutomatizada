package com.businessflow.repository;

import com.businessflow.entity.SalesOrderEntity;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import org.springframework.data.domain.Pageable;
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

    @Query("""
           select s from SalesOrderEntity s
           where s.inventoryApplied = true and s.status in ('Confirmada','Anulada')
             and (:status = 'Todos' or s.status = :status)
             and (:customerId = 0 or s.customerId = :customerId)
             and s.confirmedAt >= :from and s.confirmedAt < :until
           order by s.confirmedAt desc, s.id desc
           """)
    List<SalesOrderEntity> reportRows(@Param("from") LocalDateTime from, @Param("until") LocalDateTime until,
            @Param("customerId") Long customerId, @Param("status") String status, Pageable page);

    @Query("""
           select count(s) from SalesOrderEntity s
           where s.inventoryApplied = true and s.status = :status
             and (:customerId = 0 or s.customerId = :customerId)
             and s.confirmedAt >= :from and s.confirmedAt < :until
           """)
    long reportCount(@Param("from") LocalDateTime from, @Param("until") LocalDateTime until,
            @Param("customerId") Long customerId, @Param("status") String status);

    @Query("""
           select sum(s.total) from SalesOrderEntity s
           where s.inventoryApplied = true and s.status = :status
             and (:customerId = 0 or s.customerId = :customerId)
             and s.confirmedAt >= :from and s.confirmedAt < :until
           """)
    BigDecimal reportTotal(@Param("from") LocalDateTime from, @Param("until") LocalDateTime until,
            @Param("customerId") Long customerId, @Param("status") String status);

    @Query("""
           select count(s) from SalesOrderEntity s
           where s.inventoryApplied = true and s.status in ('Confirmada','Anulada')
             and (:status = 'Todos' or s.status = :status)
             and (:customerId = 0 or s.customerId = :customerId)
             and s.confirmedAt is null
           """)
    long reportUndated(@Param("customerId") Long customerId, @Param("status") String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select sale from SalesOrderEntity sale where sale.id = :id")
    Optional<SalesOrderEntity> lockById(@Param("id") Long id);
}
