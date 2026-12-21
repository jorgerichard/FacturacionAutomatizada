package com.businessflow.billing.repository;

import com.businessflow.billing.entity.PaymentReceiptEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface PaymentReceiptEventRepository extends JpaRepository<PaymentReceiptEvent, Long> {
    @Query("""
            select event.total from PaymentReceiptEvent event
            where event.confirmedAt >= :from and event.confirmedAt < :until
              and exists (select invoice.id from InvoiceEntity invoice
                          where invoice.id = event.invoiceId and invoice.paymentStatus = 'Pagada')
            """)
    List<Double> findCollectedTotals(@Param("from") Instant from, @Param("until") Instant until);

    List<PaymentReceiptEvent> findTop10ByPublishedAtIsNullOrderByInvoiceIdAsc();
}
