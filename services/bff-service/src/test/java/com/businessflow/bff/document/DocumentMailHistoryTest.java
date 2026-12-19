package com.businessflow.bff.document;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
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
        history.start(accepted, "invoices", "1");
        history.finish(accepted, DocumentMailHistory.State.SMTP_ACCEPTED);
        history.start(unfinished, "invoices", "1");
        history.start(unconfirmed, "receipts", "1");
        history.finish(unconfirmed, DocumentMailHistory.State.SMTP_UNCONFIRMED);

        var reopened = new DocumentMailHistory(url);
        assertThat(reopened.recent("invoices", "1")).extracting(DocumentMailHistory.Entry::state)
                .containsExactlyInAnyOrder(DocumentMailHistory.State.SMTP_ACCEPTED, DocumentMailHistory.State.STARTED);
        assertThat(reopened.recent("receipts", "1")).extracting(DocumentMailHistory.Entry::state)
                .containsExactly(DocumentMailHistory.State.SMTP_UNCONFIRMED);
        assertThat(reopened.recent("invoices", "2")).isEmpty();
        assertThatThrownBy(() -> reopened.finish(accepted, DocumentMailHistory.State.SMTP_UNCONFIRMED))
                .isInstanceOf(java.sql.SQLException.class);
    }
}
