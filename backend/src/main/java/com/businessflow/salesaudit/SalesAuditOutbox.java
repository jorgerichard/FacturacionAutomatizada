package com.businessflow.salesaudit;

import com.businessflow.entity.SalesOrderEntity;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SalesAuditOutbox {
    private final SalesConfirmedOutboxRepository outbox;
    private final boolean enabled;

    public SalesAuditOutbox(SalesConfirmedOutboxRepository outbox,
                            @Value("${businessflow.kafka.sales.enabled:false}") boolean enabled) {
        this.outbox = outbox;
        this.enabled = enabled;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordConfirmation(SalesOrderEntity order) {
        if (!enabled) return;
        outbox.save(new SalesConfirmedOutboxEvent(UUID.randomUUID().toString(), order.getId(),
                order.getProductId(), order.getQuantity(),
                LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS)));
    }
}
