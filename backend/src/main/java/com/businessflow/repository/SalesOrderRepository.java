package com.businessflow.repository;

import com.businessflow.entity.SalesOrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SalesOrderRepository extends JpaRepository<SalesOrderEntity, Long> { }
