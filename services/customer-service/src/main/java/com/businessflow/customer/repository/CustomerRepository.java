package com.businessflow.customer.repository;

import com.businessflow.customer.entity.CustomerEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CustomerRepository extends JpaRepository<CustomerEntity, Long> {
    boolean existsByRut(String rut);

    @Query(value = "SELECT COUNT(*) FROM customers WHERE UPPER(REPLACE(REPLACE(rut, '.', ''), '-', '')) = :canonical AND id <> :id", nativeQuery = true)
    long countOtherCanonicalRut(@Param("canonical") String canonical, @Param("id") Long id);
}
