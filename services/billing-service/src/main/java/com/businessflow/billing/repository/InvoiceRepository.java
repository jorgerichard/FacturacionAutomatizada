package com.businessflow.billing.repository;

import com.businessflow.billing.entity.InvoiceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.List;
import java.time.LocalDateTime;
import org.springframework.data.domain.Pageable;

@Repository
public interface InvoiceRepository extends JpaRepository<InvoiceEntity, Long> {
    Optional<InvoiceEntity> findBySaleOrderId(Long saleOrderId);

    @Query("select count(invoice) from InvoiceEntity invoice where invoice.paymentStatus is null "
            + "or invoice.paymentStatus <> 'Pagada'")
    long countUnpaid();

    @Query("""
            select count(invoice) from InvoiceEntity invoice
            where invoice.paymentStatus = 'Pagada' and not exists (
                select event.invoiceId from PaymentReceiptEvent event
                where event.invoiceId = invoice.id and event.confirmedAt is not null
            )
            """)
    long countPaidWithoutRegisteredDate();

    @Query("""
            select i from InvoiceEntity i
            where i.issuedAt >= :from and i.issuedAt < :until
              and (:customerId = 0 or i.customerId = :customerId)
            order by i.issuedAt desc, i.id desc
            """)
    List<InvoiceEntity> reportIssued(@Param("from") LocalDateTime from, @Param("until") LocalDateTime until,
            @Param("customerId") Long customerId, Pageable page);

    @Query("select count(i) from InvoiceEntity i where i.issuedAt is null "
            + "and (:customerId = 0 or i.customerId = :customerId)")
    long countUndatedIssued(@Param("customerId") Long customerId);

    @Query("""
            select count(i) from InvoiceEntity i
            where i.paymentStatus = 'Pagada' and (:customerId = 0 or i.customerId = :customerId)
              and not exists (select e.invoiceId from PaymentReceiptEvent e
                              where e.invoiceId = i.id and e.confirmedAt is not null)
            """)
    long countUndatedPaid(@Param("customerId") Long customerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select invoice from InvoiceEntity invoice where invoice.id = :id")
    Optional<InvoiceEntity> findByIdForPaymentUpdate(@Param("id") Long id);
}
