package com.businessflow.billing.repository;

import com.businessflow.billing.entity.PaymentReceiptEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.data.domain.Pageable;

public interface PaymentReceiptEventRepository extends JpaRepository<PaymentReceiptEvent, Long> {
    @Query("""
            select event.total from PaymentReceiptEvent event
            where event.confirmedAt >= :from and event.confirmedAt < :until
              and exists (select invoice.id from InvoiceEntity invoice
                          where invoice.id = event.invoiceId and invoice.paymentStatus = 'Pagada')
            """)
    List<BigDecimal> findCollectedTotals(@Param("from") Instant from, @Param("until") Instant until);

    @Query("""
            select e from PaymentReceiptEvent e
            where e.confirmedAt >= :from and e.confirmedAt < :until
              and (:customerId = 0 or e.customerId = :customerId)
              and exists (select i.id from InvoiceEntity i where i.id = e.invoiceId and i.paymentStatus = 'Pagada')
            order by e.confirmedAt desc, e.invoiceId desc
            """)
    List<PaymentReceiptEvent> reportPaid(@Param("from") Instant from, @Param("until") Instant until,
            @Param("customerId") Long customerId, Pageable page);

    @Query("select e.invoiceId from PaymentReceiptEvent e")
    List<Long> findRegisteredInvoiceIds();

    List<PaymentReceiptEvent> findTop10ByPublishedAtIsNullOrderByInvoiceIdAsc();
}
