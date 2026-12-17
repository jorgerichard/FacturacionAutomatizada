package com.businessflow.billing.repository;

import com.businessflow.billing.entity.PaymentReceiptEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface PaymentReceiptEventRepository extends JpaRepository<PaymentReceiptEvent, Long> {
    List<PaymentReceiptEvent> findTop10ByPublishedAtIsNullOrderByInvoiceIdAsc();
}
