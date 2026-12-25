package com.businessflow.repository;

import com.businessflow.entity.SalesOrderCancellationEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SalesOrderCancellationRepository extends JpaRepository<SalesOrderCancellationEntity, Long> { }
