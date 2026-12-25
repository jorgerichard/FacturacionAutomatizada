package com.businessflow.repository;

import com.businessflow.entity.QuotationEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.Optional;
import org.springframework.stereotype.Repository;

@Repository
public interface QuotationRepository extends JpaRepository<QuotationEntity, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select q from QuotationEntity q where q.id = :id")
    Optional<QuotationEntity> lockById(@Param("id") Long id);
}
