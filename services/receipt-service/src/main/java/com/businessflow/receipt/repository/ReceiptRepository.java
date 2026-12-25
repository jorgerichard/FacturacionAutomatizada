package com.businessflow.receipt.repository;

import com.businessflow.receipt.model.Receipt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ReceiptRepository extends JpaRepository<Receipt, String> {
    boolean existsByInvoiceIdAndIdNot(String invoiceId, String id);
}
