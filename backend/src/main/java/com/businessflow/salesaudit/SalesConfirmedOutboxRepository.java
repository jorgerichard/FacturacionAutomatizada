package com.businessflow.salesaudit;

import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface SalesConfirmedOutboxRepository extends JpaRepository<SalesConfirmedOutboxEvent, String> {
    Optional<SalesConfirmedOutboxEvent> findFirstBySentAtIsNullOrderByOccurredAtAscEventIdAsc();

    @Modifying
    @Transactional
    @Query("update SalesConfirmedOutboxEvent pending set pending.sentAt = :now where pending.eventId = :id and pending.sentAt is null")
    int markSent(@Param("id") String id, @Param("now") LocalDateTime now);
}
