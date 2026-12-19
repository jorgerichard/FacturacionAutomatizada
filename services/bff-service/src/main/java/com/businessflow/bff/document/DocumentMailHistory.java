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

    private final String url;
    private volatile boolean initialized;

    public DocumentMailHistory(@Value("${businessflow.document-mail.history-url:jdbc:h2:file:./data/document-mail-history}") String url) {
        this.url = url;
    }

    private Connection connect() throws SQLException {
        initialize();
        return DriverManager.getConnection(url, "sa", "");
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
            statement.execute("""
                    CREATE INDEX IF NOT EXISTS document_mail_attempts_by_document
                    ON document_mail_attempts (document_kind, document_id, started_at DESC)
                    """);
        }
        initialized = true;
    }

    void start(UUID attempt, String kind, String document) throws SQLException {
        try (var conn = connect(); var q = conn.prepareStatement("""
                INSERT INTO document_mail_attempts (attempt_id, document_kind, document_id, state, started_at)
                VALUES (?, ?, ?, ?, ?)
                """)) {
            q.setString(1, attempt.toString());
            q.setString(2, kind);
            q.setString(3, document);
            q.setString(4, State.STARTED.name());
            q.setLong(5, Instant.now().toEpochMilli());
            q.executeUpdate();
        }
    }

    void finish(UUID attempt, State state) throws SQLException {
        try (var conn = connect(); var q = conn.prepareStatement("""
                UPDATE document_mail_attempts SET state = ?, finished_at = ?
                WHERE attempt_id = ? AND state = 'STARTED'
                """)) {
            q.setString(1, state.name());
            q.setLong(2, Instant.now().toEpochMilli());
            q.setString(3, attempt.toString());
            if (q.executeUpdate() != 1) throw new SQLException("El intento no está pendiente");
        }
    }

    List<Entry> recent(String kind, String document) throws SQLException {
        try (var conn = connect(); var q = conn.prepareStatement("""
                SELECT state, started_at, finished_at FROM document_mail_attempts
                WHERE document_kind = ? AND document_id = ?
                ORDER BY started_at DESC, attempt_id DESC LIMIT 15
                """)) {
            q.setString(1, kind);
            q.setString(2, document);
            try (var rows = q.executeQuery()) {
                var result = new ArrayList<Entry>();
                while (rows.next()) {
                    Long finished = rows.getObject("finished_at", Long.class);
                    result.add(new Entry(State.valueOf(rows.getString("state")),
                            Instant.ofEpochMilli(rows.getLong("started_at")),
                            finished == null ? null : Instant.ofEpochMilli(finished)));
                }
                return List.copyOf(result);
            }
        }
    }

    public record Entry(State state, Instant startedAt, Instant finishedAt) {}
}
