package com.businessflow.billing.repository;

import com.businessflow.billing.entity.InvoiceSequenceEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface InvoiceSequenceRepository extends JpaRepository<InvoiceSequenceEntity, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select sequence from InvoiceSequenceEntity sequence where sequence.name = :name")
    Optional<InvoiceSequenceEntity> findByNameForUpdate(@Param("name") String name);
}
