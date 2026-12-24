package com.businessflow.dtelab;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Local fixture ledger only. No provider URL, remote JDBC, customer details, XML, CAF or token.
 * The database row lock and primary key serialize capacity and duplicate references.
 */
final class FixtureDteStore {
    private static final int LIMIT = 500;
    private final String jdbcUrl;

    FixtureDteStore(String setting) {
        final String initialUrl;
        if ("memory".equals(setting)) {
            initialUrl = "jdbc:h2:mem:dte-fixture-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
        } else {
            if (setting == null || setting.isBlank() || setting.codePoints().anyMatch(Character::isISOControl)
                    || setting.contains(";") || setting.startsWith("jdbc:")) {
                throw new IllegalStateException("DTE_FIXTURE_STORE_REQUIRED: select an absolute local database path");
            }
            Path path;
            try {
                path = Path.of(setting);
            } catch (java.nio.file.InvalidPathException invalid) {
                throw new IllegalStateException("DTE_FIXTURE_STORE_REQUIRED: invalid local database path");
            }
            if (!path.isAbsolute() || path.getParent() == null || !Files.isDirectory(path.getParent())) {
                throw new IllegalStateException("DTE_FIXTURE_STORE_REQUIRED: use an existing local parent directory");
            }
            // Construct the URL locally rather than accepting a user-provided JDBC URL/options.
            String normalized = path.normalize().toString().replace('\\', '/');
            if (normalized.startsWith("//") || normalized.contains(";")) {
                throw new IllegalStateException("DTE_FIXTURE_STORE_REQUIRED: remote paths/options are not allowed");
            }
            initialUrl = "jdbc:h2:file:" + normalized;
        }
        try (Connection c = DriverManager.getConnection(initialUrl, "sa", ""); var statement = c.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS fixture_reference (reference_id VARCHAR(43) PRIMARY KEY)");
            statement.execute("CREATE TABLE IF NOT EXISTS fixture_capacity (id INT PRIMARY KEY)");
            statement.execute("MERGE INTO fixture_capacity KEY(id) VALUES (1)");
        } catch (SQLException failure) {
            throw new IllegalStateException("DTE_FIXTURE_STORE_UNAVAILABLE", failure);
        }
        // Runtime requests must not silently recreate a missing persistent ledger.
        jdbcUrl = "memory".equals(setting) ? initialUrl : initialUrl + ";IFEXISTS=TRUE";
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, "sa", "");
    }

    void verifyAvailable() throws SQLException {
        try (Connection c = connect(); var statement = c.createStatement();
             var result = statement.executeQuery("SELECT id FROM fixture_capacity WHERE id=1")) {
            if (!result.next()) throw new SQLException("Missing fixture capacity guard");
        }
    }

    boolean exists(String reference) throws SQLException {
        try (Connection c = connect()) {
            return exists(c, reference);
        }
    }

    private boolean exists(Connection c, String reference) throws SQLException {
        try (var lookup = c.prepareStatement("SELECT reference_id FROM fixture_reference WHERE reference_id=?")) {
            lookup.setString(1, reference);
            try (var result = lookup.executeQuery()) {
                return result.next();
            }
        }
    }

    // True = durable reference exists following the transaction. False = capacity limit.
    boolean submit(String reference) throws SQLException {
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                try (var lock = c.prepareStatement("SELECT id FROM fixture_capacity WHERE id=1 FOR UPDATE");
                     var row = lock.executeQuery()) {
                    if (!row.next()) throw new SQLException("Missing fixture capacity guard");
                }
                if (exists(c, reference)) {
                    c.commit();
                    return true;
                }
                try (var count = c.createStatement();
                     var rows = count.executeQuery("SELECT COUNT(*) FROM fixture_reference")) {
                    rows.next();
                    if (rows.getInt(1) >= LIMIT) {
                        c.rollback();
                        return false;
                    }
                }
                try (var insert = c.prepareStatement("INSERT INTO fixture_reference(reference_id) VALUES (?)")) {
                    insert.setString(1, reference);
                    insert.executeUpdate();
                }
                c.commit();
                return true;
            } catch (SQLException failure) {
                c.rollback();
                throw failure;
            }
        }
    }
}
