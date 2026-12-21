package com.businessflow.billing.repository;

import com.businessflow.billing.entity.InvoiceEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import java.util.Optional;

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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select invoice from InvoiceEntity invoice where invoice.id = :id")
    Optional<InvoiceEntity> findByIdForPaymentUpdate(@Param("id") Long id);
}
