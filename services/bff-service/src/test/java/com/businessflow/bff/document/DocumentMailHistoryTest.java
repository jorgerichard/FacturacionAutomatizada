package com.businessflow.bff.document;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentMailHistoryTest {
    @TempDir Path temp;

    @Test
    void reopensExistingHistoryAndKeepsUnconfirmedStatesDistinct() throws Exception {
        String url = "jdbc:h2:file:" + temp.resolve("history");
        var history = new DocumentMailHistory(url);
        UUID accepted = UUID.randomUUID();
        UUID unfinished = UUID.randomUUID();
        UUID unconfirmed = UUID.randomUUID();
        history.start(accepted, "invoices", "1", 0);
        history.finish(accepted, DocumentMailHistory.State.SMTP_ACCEPTED);
        history.start(unfinished, "invoices", "1", 1);
        history.start(unconfirmed, "receipts", "1", 0);
        history.finish(unconfirmed, DocumentMailHistory.State.SMTP_UNCONFIRMED);

        var reopened = new DocumentMailHistory(url);
        assertThat(reopened.recent("invoices", "1")).extracting(DocumentMailHistory.Entry::state)
                .containsExactlyInAnyOrder(DocumentMailHistory.State.SMTP_ACCEPTED, DocumentMailHistory.State.STARTED);
        assertThat(reopened.recent("receipts", "1")).extracting(DocumentMailHistory.Entry::state)
                .containsExactly(DocumentMailHistory.State.SMTP_UNCONFIRMED);
        assertThat(reopened.recent("invoices", "2")).isEmpty();
        assertThat(reopened.snapshot("invoices", "1").pending()).isTrue();
        assertThatThrownBy(() -> reopened.start(UUID.randomUUID(), "invoices", "1", 2))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        assertThat(reopened.recent("invoices", "1")).hasSize(2);
        assertThat(reopened.snapshot("receipts", "1").pending()).isTrue();
        assertThatThrownBy(() -> reopened.start(UUID.randomUUID(), "receipts", "1", 1))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        // A different document remains available after the interrupted send.
        UUID other = UUID.randomUUID();
        reopened.start(other, "invoices", "2", 0);
        reopened.finish(other, DocumentMailHistory.State.SMTP_ACCEPTED);
        assertThatThrownBy(() -> reopened.finish(accepted, DocumentMailHistory.State.SMTP_UNCONFIRMED))
                .isInstanceOf(java.sql.SQLException.class);
    }

    @Test
    void twoIndependentWritersCannotStartFromTheSamePreviewRevision() throws Exception {
        String url = "jdbc:h2:file:" + temp.resolve("concurrent");
        var first = new DocumentMailHistory(url);
        var second = new DocumentMailHistory(url);
        // Initialize both connections before the race. Each models a distinct caller.
        assertThat(first.snapshot("invoices", "17").revision()).isZero();
        assertThat(second.snapshot("invoices", "17").revision()).isZero();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        var go = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var one = executor.submit(() -> tryStart(first, a, go));
            var two = executor.submit(() -> tryStart(second, b, go));
            go.countDown();
            UUID winner = one.get(10, TimeUnit.SECONDS);
            UUID other = two.get(10, TimeUnit.SECONDS);
            assertThat(winner == null ^ other == null).isTrue();
            UUID accepted = winner == null ? other : winner;
            assertThat(first.recent("invoices", "17")).hasSize(1);
            first.finish(accepted, DocumentMailHistory.State.SMTP_ACCEPTED);
            assertThatThrownBy(() -> second.start(UUID.randomUUID(), "invoices", "17", 0))
                    .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
            assertThat(first.snapshot("invoices", "17").revision()).isEqualTo(1);
            UUID intentional = UUID.randomUUID();
            second.start(intentional, "invoices", "17", 1);
            second.finish(intentional, DocumentMailHistory.State.SMTP_UNCONFIRMED);
            assertThat(first.recent("invoices", "17")).hasSize(2);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void historicalStartedAttemptWithoutGuardIsPreservedAndBlocksNewSend() throws Exception {
        String url = "jdbc:h2:file:" + temp.resolve("legacy");
        var history = new DocumentMailHistory(url);
        assertThat(history.snapshot("receipts", "legacy-id").revision()).isZero();
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var q = conn.prepareStatement("""
                     INSERT INTO document_mail_attempts (attempt_id, document_kind, document_id, state, started_at)
                     VALUES (?, 'receipts', 'legacy-id', 'STARTED', 1)
                     """)) {
            q.setString(1, UUID.randomUUID().toString());
            q.executeUpdate();
        }
        var reopened = new DocumentMailHistory(url);
        assertThat(reopened.snapshot("receipts", "legacy-id").pending()).isTrue();
        assertThatThrownBy(() -> reopened.start(UUID.randomUUID(), "receipts", "legacy-id", 1))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        assertThat(reopened.recent("receipts", "legacy-id")).extracting(DocumentMailHistory.Entry::state)
                .containsExactly(DocumentMailHistory.State.STARTED);
    }

    private static UUID tryStart(DocumentMailHistory history, UUID id, CountDownLatch go) throws Exception {
        go.await(5, TimeUnit.SECONDS);
        try {
            history.start(id, "invoices", "17", 0);
            return id;
        } catch (DocumentMailHistory.HistoryConflict conflict) {
            return null;
        }
    }
}
