package com.businessflow.bff.document;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Component
public class DocumentMailHistory {
    enum State { STARTED, SMTP_ACCEPTED, SMTP_UNCONFIRMED }

    enum Resolution { PROVIDER_ACCEPTED, PROVIDER_NOT_ACCEPTED }

    private final String url;
    private volatile boolean initialized;

    public DocumentMailHistory(@Value("${businessflow.document-mail.history-url:jdbc:h2:file:./data/document-mail-history}") String url) {
        this.url = url;
    }

    private Connection connect() throws SQLException {
        initialize();
        return DriverManager.getConnection(url, "sa", "");
    }

    // Keep the embedded database open throughout a live SMTP call. A separate
    // maintenance process cannot obtain the file lock during that interval.
    Connection openSendLease() throws SQLException {
        return connect();
    }

    private synchronized void initialize() throws SQLException {
        if (initialized) return;
        try (var conn = DriverManager.getConnection(url, "sa", "");
             var statement = conn.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS document_mail_attempts (
                        attempt_id VARCHAR(36) PRIMARY KEY,
                        document_kind VARCHAR(8) NOT NULL,
                        document_id VARCHAR(36) NOT NULL,
                        state VARCHAR(20) NOT NULL,
                        started_at BIGINT NOT NULL,
                        finished_at BIGINT
                    )
                    """);
            // Additive upgrade. Historical attempts must retain NULL rather
            // than pretending that a correlation header existed previously.
            statement.execute("""
                    ALTER TABLE document_mail_attempts ADD COLUMN IF NOT EXISTS message_id VARCHAR(320)
                    """);
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS document_mail_attempts_by_document
                    ON document_mail_attempts (document_kind, document_id, started_at DESC)
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS document_mail_pending (
                        document_kind VARCHAR(8) NOT NULL,
                        document_id VARCHAR(36) NOT NULL,
                        attempt_id VARCHAR(36) NOT NULL UNIQUE,
                        PRIMARY KEY (document_kind, document_id)
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS document_mail_reconciliation (
                        attempt_id VARCHAR(36) PRIMARY KEY REFERENCES document_mail_attempts(attempt_id),
                        resolution VARCHAR(24) NOT NULL,
                        operator_id VARCHAR(100) NOT NULL,
                        evidence_ref VARCHAR(240) NOT NULL,
                        reconciled_at BIGINT NOT NULL
                    )
                    """);
        }
        initialized = true;
    }

    // Revision counts attempt rows and append-only reconciliations. The UI must
    // confirm a fresh preview after any intervening send or reconciliation.
    Snapshot snapshot(String kind, String document) throws SQLException {
        try (var conn = connect()) {
            return snapshot(conn, kind, document);
        }
    }

    private Snapshot snapshot(Connection conn, String kind, String document) throws SQLException {
        try (var q = conn.prepareStatement("""
                SELECT COUNT(*) + COUNT(r.attempt_id) AS revision,
                    COALESCE(SUM(CASE WHEN a.state IN ('STARTED', 'SMTP_UNCONFIRMED') AND r.attempt_id IS NULL THEN 1 ELSE 0 END), 0) AS pending
                FROM document_mail_attempts a LEFT JOIN document_mail_reconciliation r
                    ON a.attempt_id = r.attempt_id
                WHERE a.document_kind = ? AND a.document_id = ?
                """)) {
            q.setString(1, kind);
            q.setString(2, document);
            try (var rows = q.executeQuery()) {
                rows.next();
                return new Snapshot(rows.getLong("revision"), rows.getLong("pending") > 0);
            }
        }
    }

    void start(UUID attempt, String kind, String document, long expectedRevision) throws SQLException {
        // Compatibility for historical/test fixtures without a correlation ID.
        start(attempt, kind, document, expectedRevision, null);
    }

    void start(UUID attempt, String kind, String document, long expectedRevision, String messageId) throws SQLException {
        if (messageId != null && (!messageId.startsWith("<businessflow-" + attempt + "@")
                || !messageId.matches("<businessflow-[0-9a-f-]{36}@[a-zA-Z0-9.-]{1,253}>"))) {
            throw new IllegalArgumentException("Referencia SMTP inválida");
        }
        try (var conn = connect()) {
            conn.setAutoCommit(false);
            try {
                // A unique, durable guard, not a process-local mutex. Commit the
                // guard and audit entry together BEFORE making the SMTP call.
                try (var guard = conn.prepareStatement("""
                        INSERT INTO document_mail_pending (document_kind, document_id, attempt_id)
                        VALUES (?, ?, ?)
                        """)) {
                    guard.setString(1, kind);
                    guard.setString(2, document);
                    guard.setString(3, attempt.toString());
                    try {
                        guard.executeUpdate();
                    } catch (SQLException ex) {
                        if ("23505".equals(ex.getSQLState())) {
                            throw new HistoryConflict("Existe un envío pendiente de verificación");
                        }
                        throw ex;
                    }
                }
                Snapshot actual = snapshot(conn, kind, document);
                if (actual.pending()) {
                    // Includes ambiguous attempts from versions before durable blocking.
                    throw new HistoryConflict("Existe un envío pendiente de verificación");
                }
                if (actual.revision() != expectedRevision) {
                    throw new HistoryConflict("Cambió el historial de envío; revisa de nuevo");
                }
                try (var q = conn.prepareStatement("""
                        INSERT INTO document_mail_attempts (attempt_id, document_kind, document_id, state, started_at, message_id)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """)) {
                    q.setString(1, attempt.toString());
                    q.setString(2, kind);
                    q.setString(3, document);
                    q.setString(4, State.STARTED.name());
                    q.setLong(5, Instant.now().toEpochMilli());
                    q.setString(6, messageId);
                    q.executeUpdate();
                }
                conn.commit();
            } catch (SQLException ex) {
                rollback(conn, ex);
                throw ex;
            }
        }
    }

    void finish(UUID attempt, State state) throws SQLException {
        if (state != State.SMTP_ACCEPTED && state != State.SMTP_UNCONFIRMED) {
            throw new IllegalArgumentException("Se requiere un resultado de SMTP");
        }
        try (var conn = connect()) {
            conn.setAutoCommit(false);
            try {
                try (var q = conn.prepareStatement("""
                        UPDATE document_mail_attempts SET state = ?, finished_at = ?
                        WHERE attempt_id = ? AND state = 'STARTED'
                          AND NOT EXISTS (SELECT 1 FROM document_mail_reconciliation r
                              WHERE r.attempt_id = document_mail_attempts.attempt_id)
                        """)) {
                    q.setString(1, state.name());
                    q.setLong(2, Instant.now().toEpochMilli());
                    q.setString(3, attempt.toString());
                    if (q.executeUpdate() != 1) throw new SQLException("El intento no está pendiente");
                }
                if (state == State.SMTP_ACCEPTED) {
                    try (var guard = conn.prepareStatement("""
                            DELETE FROM document_mail_pending WHERE attempt_id = ?
                            """)) {
                        guard.setString(1, attempt.toString());
                        if (guard.executeUpdate() != 1) throw new SQLException("Falta el bloqueo del intento");
                    }
                } else {
                    // SMTP may have accepted DATA even if the final response was
                    // lost. Keep the guard until an explicit offline decision.
                    try (var guard = conn.prepareStatement("""
                            SELECT attempt_id FROM document_mail_pending WHERE attempt_id = ? FOR UPDATE
                            """)) {
                        guard.setString(1, attempt.toString());
                        try (var rows = guard.executeQuery()) {
                            if (!rows.next()) throw new SQLException("Falta el bloqueo del intento");
                        }
                    }
                }
                conn.commit();
            } catch (SQLException ex) {
                rollback(conn, ex);
                throw ex;
            }
        }
    }

    private static void rollback(Connection conn, SQLException original) {
        try {
            conn.rollback();
        } catch (SQLException rollbackError) {
            original.addSuppressed(rollbackError);
        }
    }

    record Snapshot(long revision, boolean pending) {}

    static final class HistoryConflict extends SQLException {
        HistoryConflict(String message) {
            super(message);
        }
    }

    // Only the offline maintenance utility may call these methods. All BFF
    // processes must be stopped before running it; SMTP may be in flight even
    // while no connection to H2 is open. Never expose this operation over HTTP.
    List<Pending> offlinePending() throws SQLException {
        try (var conn = connect(); var q = conn.prepareStatement("""
                SELECT a.attempt_id, a.document_kind, a.document_id, a.state, a.started_at, a.finished_at, a.message_id
                FROM document_mail_attempts a LEFT JOIN document_mail_reconciliation r
                    ON a.attempt_id = r.attempt_id
                WHERE a.state IN ('STARTED', 'SMTP_UNCONFIRMED') AND r.attempt_id IS NULL
                ORDER BY a.started_at, a.attempt_id
                """); var rows = q.executeQuery()) {
            var result = new ArrayList<Pending>();
            while (rows.next()) {
                Long finished = rows.getObject("finished_at", Long.class);
                result.add(new Pending(UUID.fromString(rows.getString("attempt_id")),
                        rows.getString("document_kind"), rows.getString("document_id"),
                        State.valueOf(rows.getString("state")),
                        Instant.ofEpochMilli(rows.getLong("started_at")),
                        finished == null ? null : Instant.ofEpochMilli(finished), rows.getString("message_id")));
            }
            return List.copyOf(result);
        }
    }

    void offlineReconcile(UUID attempt, Resolution resolution, String operator, String evidenceRef) throws SQLException {
        if (attempt == null || resolution == null || !validAuditText(operator, 100)
                || !validAuditText(evidenceRef, 240)) {
            throw new IllegalArgumentException("Se requiere operador y referencia verificable del proveedor");
        }
        try (var conn = connect()) {
            // Embedded H2 only. The operator must also stop every BFF writer,
            // since H2 cannot know whether a previous SMTP call is in progress.
            try (var statement = conn.createStatement()) {
                statement.execute("SET EXCLUSIVE 1");
            }
            conn.setAutoCommit(false);
            try {
                String kind;
                String document;
                try (var q = conn.prepareStatement("""
                        SELECT document_kind, document_id, state
                        FROM document_mail_attempts WHERE attempt_id = ? FOR UPDATE
                        """)) {
                    q.setString(1, attempt.toString());
                    try (var rows = q.executeQuery()) {
                        if (!rows.next() || !(State.STARTED.name().equals(rows.getString("state"))
                                || State.SMTP_UNCONFIRMED.name().equals(rows.getString("state")))) {
                            throw new HistoryConflict("El intento no está pendiente");
                        }
                        kind = rows.getString("document_kind");
                        document = rows.getString("document_id");
                    }
                }
                try (var guard = conn.prepareStatement("""
                        SELECT attempt_id FROM document_mail_pending
                        WHERE document_kind = ? AND document_id = ? FOR UPDATE
                        """)) {
                    guard.setString(1, kind);
                    guard.setString(2, document);
                    try (var rows = guard.executeQuery()) {
                        if (rows.next() && !attempt.toString().equals(rows.getString("attempt_id"))) {
                            throw new HistoryConflict("El bloqueo pertenece a otro intento");
                        }
                    }
                }
                try (var q = conn.prepareStatement("""
                        INSERT INTO document_mail_reconciliation
                            (attempt_id, resolution, operator_id, evidence_ref, reconciled_at)
                        VALUES (?, ?, ?, ?, ?)
                        """)) {
                    q.setString(1, attempt.toString());
                    q.setString(2, resolution.name());
                    q.setString(3, operator);
                    q.setString(4, evidenceRef);
                    q.setLong(5, Instant.now().toEpochMilli());
                    try {
                        q.executeUpdate();
                    } catch (SQLException ex) {
                        if ("23505".equals(ex.getSQLState())) {
                            throw new HistoryConflict("El intento ya fue reconciliado");
                        }
                        throw ex;
                    }
                }
                try (var guard = conn.prepareStatement("""
                        DELETE FROM document_mail_pending WHERE attempt_id = ?
                          AND document_kind = ? AND document_id = ?
                        """)) {
                    guard.setString(1, attempt.toString());
                    guard.setString(2, kind);
                    guard.setString(3, document);
                    guard.executeUpdate(); // Historical attempts may lack a guard.
                }
                conn.commit();
            } catch (SQLException ex) {
                rollback(conn, ex);
                throw ex;
            }
        }
    }

    private static boolean validAuditText(String value, int maxLength) {
        return value != null && !value.isBlank() && value.length() <= maxLength
                && value.chars().noneMatch(Character::isISOControl);
    }

    record Pending(UUID attemptId, String documentKind, String documentId,
                   State state, Instant startedAt, Instant finishedAt, String messageId) {}

    List<Entry> recent(String kind, String document) throws SQLException {
        try (var conn = connect(); var q = conn.prepareStatement("""
                SELECT a.attempt_id, a.message_id, a.state, a.started_at, a.finished_at, r.resolution, r.reconciled_at
                FROM document_mail_attempts a LEFT JOIN document_mail_reconciliation r
                    ON a.attempt_id = r.attempt_id
                WHERE a.document_kind = ? AND a.document_id = ?
                ORDER BY a.started_at DESC, a.attempt_id DESC LIMIT 15
                """)) {
            q.setString(1, kind);
            q.setString(2, document);
            try (var rows = q.executeQuery()) {
                var result = new ArrayList<Entry>();
                while (rows.next()) {
                    Long finished = rows.getObject("finished_at", Long.class);
                    result.add(new Entry(UUID.fromString(rows.getString("attempt_id")), rows.getString("message_id"),
                            State.valueOf(rows.getString("state")),
                            Instant.ofEpochMilli(rows.getLong("started_at")),
                            finished == null ? null : Instant.ofEpochMilli(finished),
                            rows.getString("resolution"),
                            rows.getObject("reconciled_at", Long.class) == null ? null
                                    : Instant.ofEpochMilli(rows.getLong("reconciled_at"))));
                }
                return List.copyOf(result);
            }
        }
    }

    public record Entry(UUID attemptId, String messageId, State state, Instant startedAt, Instant finishedAt,
                        String resolution, Instant reconciledAt) {}
}
