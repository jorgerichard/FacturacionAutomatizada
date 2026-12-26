package com.businessflow.bff.document;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentMailMaintenanceTest {
    @TempDir Path temp;

    @Test
    void resolvesWithEvidenceWithoutOverwritingAttemptAndRequiresFreshPreview() throws Exception {
        Path db = temp.resolve("history");
        String url = "jdbc:h2:file:" + db;
        var h = new DocumentMailHistory(url);
        UUID attempt = UUID.randomUUID();
        h.start(attempt, "invoices", "17", 0);
        long staleRevision = h.snapshot("invoices", "17").revision();
        assertThat(run("--writers-stopped", "list", db.toString()).output()).contains(attempt.toString(), "invoices 17");
        assertThat(run("resolve", db.toString(), attempt.toString(), "PROVIDER_ACCEPTED", "admin-lab", "REF-1").code()).isEqualTo(2);
        assertThat(run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "UNKNOWN", "admin-lab", "REF-1").code()).isEqualTo(2);
        assertThat(run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "PROVIDER_ACCEPTED", "admin-lab", " ").code()).isEqualTo(2);
        assertThat(h.snapshot("invoices", "17").pending()).isTrue();

        var result = run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "PROVIDER_ACCEPTED", "admin-lab", "REF-1");
        assertThat(result.code()).isZero();
        assertThat(result.output()).contains("No se envió ningún correo");
        var reopened = new DocumentMailHistory(url);
        var entry = reopened.recent("invoices", "17").get(0);
        assertThat(entry.state()).isEqualTo(DocumentMailHistory.State.STARTED);
        assertThat(entry.finishedAt()).isNull();
        assertThat(entry.resolution()).isEqualTo("PROVIDER_ACCEPTED");
        assertThat(entry.reconciledAt()).isNotNull();
        assertThat(reopened.snapshot("invoices", "17").pending()).isFalse();
        assertThat(reopened.snapshot("invoices", "17").revision()).isEqualTo(staleRevision + 1);
        assertThat(run("--writers-stopped", "list", db.toString()).output()).doesNotContain(attempt.toString());

        assertThat(run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "PROVIDER_NOT_ACCEPTED", "other", "REF-2").code()).isEqualTo(3);
        assertThatThrownBy(() -> reopened.finish(attempt, DocumentMailHistory.State.SMTP_ACCEPTED))
                .isInstanceOf(java.sql.SQLException.class);
        assertThatThrownBy(() -> reopened.start(UUID.randomUUID(), "invoices", "17", staleRevision))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var q = conn.prepareStatement("SELECT resolution, operator_id, evidence_ref FROM document_mail_reconciliation");
             var rows = q.executeQuery()) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("resolution")).isEqualTo("PROVIDER_ACCEPTED");
            assertThat(rows.getString("operator_id")).isEqualTo("admin-lab");
            assertThat(rows.getString("evidence_ref")).isEqualTo("REF-1");
            assertThat(rows.next()).isFalse();
        }
        UUID intentional = UUID.randomUUID();
        reopened.start(intentional, "invoices", "17", staleRevision + 1);
        reopened.finish(intentional, DocumentMailHistory.State.SMTP_ACCEPTED);
        assertThat(reopened.recent("invoices", "17")).hasSize(2);
    }

    @Test
    void resolvesLegacyWithoutGuardButOtherUnresolvedAttemptStillBlocks() throws Exception {
        Path db = temp.resolve("legacy");
        String url = "jdbc:h2:file:" + db;
        var history = new DocumentMailHistory(url);
        assertThat(history.snapshot("receipts", "legacy").revision()).isZero();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var q = conn.prepareStatement("""
                     INSERT INTO document_mail_attempts (attempt_id, document_kind, document_id, state, started_at)
                     VALUES (?, 'receipts', 'legacy', 'STARTED', 1)
                     """)) {
            for (UUID id : new UUID[]{first, second}) {
                q.setString(1, id.toString());
                q.executeUpdate();
            }
        }
        assertThat(run("--writers-stopped", "resolve", db.toString(), first.toString(),
                "PROVIDER_NOT_ACCEPTED", "operator", "REF-A").code()).isZero();
        assertThat(history.snapshot("receipts", "legacy").pending()).isTrue();
        assertThatThrownBy(() -> history.start(UUID.randomUUID(), "receipts", "legacy", 3))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        assertThat(run("--writers-stopped", "resolve", db.toString(), second.toString(),
                "PROVIDER_ACCEPTED", "operator", "REF-B").code()).isZero();
        assertThat(history.snapshot("receipts", "legacy").pending()).isFalse();
        assertThat(history.snapshot("receipts", "legacy").revision()).isEqualTo(4);
    }

    @Test
    void refusesMissingDatabaseAndTerminalOrUnrelatedGuard() throws Exception {
        Path absent = temp.resolve("missing");
        assertThat(run("--writers-stopped", "list", absent.toString()).code()).isEqualTo(4);
        assertThat(java.nio.file.Files.exists(Path.of(absent + ".mv.db"))).isFalse();
        Path db = temp.resolve("other");
        String url = "jdbc:h2:file:" + db;
        var history = new DocumentMailHistory(url);
        UUID terminal = UUID.randomUUID(), blocked = UUID.randomUUID(), owner = UUID.randomUUID();
        history.start(terminal, "invoices", "1", 0);
        history.finish(terminal, DocumentMailHistory.State.SMTP_ACCEPTED);
        assertThat(run("--writers-stopped", "resolve", db.toString(), terminal.toString(),
                "PROVIDER_ACCEPTED", "operator", "REF").code()).isEqualTo(3);
        history.start(owner, "invoices", "2", 0);
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var q = conn.prepareStatement("""
                     INSERT INTO document_mail_attempts (attempt_id, document_kind, document_id, state, started_at)
                     VALUES (?, 'invoices', '2', 'STARTED', 1)
                     """)) {
            q.setString(1, blocked.toString());
            q.executeUpdate();
        }
        assertThat(run("--writers-stopped", "resolve", db.toString(), blocked.toString(),
                "PROVIDER_NOT_ACCEPTED", "operator", "REF").code()).isEqualTo(3);
        assertThat(history.snapshot("invoices", "2").pending()).isTrue();
        assertThat(history.offlinePending()).hasSize(2);
        assertThat(history.recent("invoices", "2")).allMatch(e -> e.resolution() == null);
    }

    @Test
    void separateMaintenanceProcessCannotOpenDatabaseDuringLiveSendLease() throws Exception {
        Path db = temp.resolve("live");
        var history = new DocumentMailHistory("jdbc:h2:file:" + db);
        UUID attempt = UUID.randomUUID();
        try (var lease = history.openSendLease()) {
            history.start(attempt, "invoices", "19", 0);
            String javaCommand = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            Process process = new ProcessBuilder(javaCommand, "-cp", System.getProperty("surefire.test.class.path",
                    System.getProperty("java.class.path")),
                    DocumentMailMaintenance.class.getName(), "--writers-stopped", "resolve", db.toString(),
                    attempt.toString(), "PROVIDER_NOT_ACCEPTED", "operator", "REF")
                    .redirectErrorStream(true).start();
            try {
                assertThat(process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                String output = new String(process.getInputStream().readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8);
                assertThat(process.exitValue()).isEqualTo(4);
                assertThat(output).contains("No se pudo acceder al historial");
                assertThat(history.snapshot("invoices", "19").pending()).isTrue();
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
        assertThat(run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "PROVIDER_NOT_ACCEPTED", "operator", "REF").code()).isZero();
    }

    @Test
    void smtpUnconfirmedKeepsGuardAndRequiresEvidenceBeforeNewPreview() throws Exception {
        Path db = temp.resolve("unconfirmed");
        String url = "jdbc:h2:file:" + db;
        UUID attempt = UUID.randomUUID();
        var history = new DocumentMailHistory(url);
        history.start(attempt, "invoices", "20", 0);
        history.finish(attempt, DocumentMailHistory.State.SMTP_UNCONFIRMED);
        var reopened = new DocumentMailHistory(url);
        var original = reopened.recent("invoices", "20").get(0);
        assertThat(original.state()).isEqualTo(DocumentMailHistory.State.SMTP_UNCONFIRMED);
        assertThat(original.finishedAt()).isNotNull();
        assertThat(original.resolution()).isNull();
        assertThat(reopened.snapshot("invoices", "20").pending()).isTrue();
        assertThat(run("--writers-stopped", "list", db.toString()).output())
                .contains(attempt.toString(), "SMTP_UNCONFIRMED");
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var q = conn.prepareStatement("SELECT attempt_id FROM document_mail_pending");
             var rows = q.executeQuery()) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("attempt_id")).isEqualTo(attempt.toString());
            assertThat(rows.next()).isFalse();
        }
        assertThatThrownBy(() -> reopened.start(UUID.randomUUID(), "invoices", "20", 1))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        UUID other = UUID.randomUUID();
        reopened.start(other, "invoices", "21", 0);
        reopened.finish(other, DocumentMailHistory.State.SMTP_ACCEPTED);
        assertThat(run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "PROVIDER_NOT_ACCEPTED", "operator", "REF-SMTP").code()).isZero();
        var resolved = reopened.recent("invoices", "20").get(0);
        assertThat(resolved.state()).isEqualTo(original.state());
        assertThat(resolved.finishedAt()).isEqualTo(original.finishedAt());
        assertThat(resolved.resolution()).isEqualTo("PROVIDER_NOT_ACCEPTED");
        assertThat(reopened.snapshot("invoices", "20").pending()).isFalse();
        assertThat(reopened.snapshot("invoices", "20").revision()).isEqualTo(2);
        assertThatThrownBy(() -> reopened.start(UUID.randomUUID(), "invoices", "20", 1))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        UUID fresh = UUID.randomUUID();
        reopened.start(fresh, "invoices", "20", 2);
        reopened.finish(fresh, DocumentMailHistory.State.SMTP_ACCEPTED);
        assertThat(reopened.recent("invoices", "20")).hasSize(2);
    }

    @Test
    void historicalSmtpUnconfirmedWithoutGuardIsNotSilentlyRetried() throws Exception {
        Path db = temp.resolve("legacy-unconfirmed");
        String url = "jdbc:h2:file:" + db;
        var history = new DocumentMailHistory(url);
        assertThat(history.snapshot("receipts", "legacy").revision()).isZero();
        UUID attempt = UUID.randomUUID();
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var q = conn.prepareStatement("""
                     INSERT INTO document_mail_attempts
                     (attempt_id, document_kind, document_id, state, started_at, finished_at)
                     VALUES (?, 'receipts', 'legacy', 'SMTP_UNCONFIRMED', 1, 2)
                     """)) {
            q.setString(1, attempt.toString());
            q.executeUpdate();
        }
        assertThat(history.snapshot("receipts", "legacy").pending()).isTrue();
        assertThatThrownBy(() -> history.start(UUID.randomUUID(), "receipts", "legacy", 1))
                .isInstanceOf(DocumentMailHistory.HistoryConflict.class);
        assertThat(history.offlinePending()).extracting(DocumentMailHistory.Pending::state)
                .containsExactly(DocumentMailHistory.State.SMTP_UNCONFIRMED);
        assertThat(run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "PROVIDER_ACCEPTED", "operator", "REF-LEGACY").code()).isZero();
        assertThat(history.snapshot("receipts", "legacy").pending()).isFalse();
        assertThat(history.recent("receipts", "legacy").get(0).resolution()).isEqualTo("PROVIDER_ACCEPTED");
    }

    @Test
    void upgradesLegacyHistoryWithoutInventedHeadersAndPreservesNewMessageId() throws Exception {
        Path db = temp.resolve("correlation");
        String url = "jdbc:h2:file:" + db;
        UUID legacy = UUID.randomUUID();
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var statement = conn.createStatement()) {
            statement.execute("""
                    CREATE TABLE document_mail_attempts (
                        attempt_id VARCHAR(36) PRIMARY KEY, document_kind VARCHAR(8) NOT NULL,
                        document_id VARCHAR(36) NOT NULL, state VARCHAR(20) NOT NULL,
                        started_at BIGINT NOT NULL, finished_at BIGINT)
                    """);
            try (var q = conn.prepareStatement(
                    "INSERT INTO document_mail_attempts VALUES (?, 'invoices', '51', 'SMTP_ACCEPTED', 1, 2)")) {
                q.setString(1, legacy.toString());
                q.executeUpdate();
            }
        }
        var history = new DocumentMailHistory(url);
        var old = history.recent("invoices", "51").get(0);
        assertThat(old.attemptId()).isEqualTo(legacy);
        assertThat(old.messageId()).isNull();
        UUID attempt = UUID.randomUUID();
        String messageId = "<businessflow-" + attempt + "@example.test>";
        assertThatThrownBy(() -> history.start(attempt, "receipts", "new", 0,
                "<businessflow-" + UUID.randomUUID() + "@example.test>"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(history.recent("receipts", "new")).isEmpty();
        history.start(attempt, "receipts", "new", 0, messageId);
        history.finish(attempt, DocumentMailHistory.State.SMTP_UNCONFIRMED);
        var reopened = new DocumentMailHistory(url);
        assertThat(reopened.offlinePending()).extracting(DocumentMailHistory.Pending::messageId)
                .containsExactly(messageId);
        assertThat(run("--writers-stopped", "list", db.toString()).output()).contains(messageId);
        assertThat(run("--writers-stopped", "resolve", db.toString(), attempt.toString(),
                "PROVIDER_ACCEPTED", "operator", "REF-ID").code()).isZero();
        var entry = reopened.recent("receipts", "new").get(0);
        assertThat(entry.attemptId()).isEqualTo(attempt);
        assertThat(entry.messageId()).isEqualTo(messageId);
        assertThat(entry.resolution()).isEqualTo("PROVIDER_ACCEPTED");
    }

    private static Result run(String... args) {
        var output = new ByteArrayOutputStream();
        try (var stream = new PrintStream(output)) {
            int code = DocumentMailMaintenance.run(args, stream, stream);
            return new Result(code, output.toString(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private record Result(int code, String output) {}
}
