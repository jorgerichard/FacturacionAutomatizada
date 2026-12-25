package com.businessflow.salesaudit;

import com.businessflow.entity.SalesOrderEntity;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SalesAuditOutboxTest {
    private final SalesConfirmedOutboxRepository repo = mock(SalesConfirmedOutboxRepository.class);
    private final SalesOrderEntity order = mock(SalesOrderEntity.class);

    @Test
    void disabledFlagDoesNotAddRows() {
        new SalesAuditOutbox(repo, false).recordConfirmation(order);
        verifyNoInteractions(repo);
    }

    @Test
    void capturesPendingEventWithAnOpaqueIdAndOnlyProductAndQuantity() {
        when(order.getId()).thenReturn(4L);
        when(order.getProductId()).thenReturn(5L);
        when(order.getQuantity()).thenReturn(6);
        new SalesAuditOutbox(repo, true).recordConfirmation(order);

        var capture = ArgumentCaptor.forClass(SalesConfirmedOutboxEvent.class);
        verify(repo).save(capture.capture());
        var event = capture.getValue();
        assertThat(UUID.fromString(event.getEventId())).isNotNull();
        assertThat(event.getSaleId()).isEqualTo(4L);
        assertThat(event.getProductId()).isEqualTo(5L);
        assertThat(event.getQuantity()).isEqualTo(6);
        assertThat(event.getOccurredAt()).isNotNull();
        assertThat(event.getSentAt()).isNull();
    }
}
