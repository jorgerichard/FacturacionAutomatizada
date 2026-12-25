package com.businessflow.receipt;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.sql.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ReceiptDecimalMigrationMySqlTest {
    private static final String BASE = "jdbc:mysql://127.0.0.1:3311/";
    private static final String GOOD = "receipt_decimal_qa_good";
    private static final String BAD = "receipt_decimal_qa_bad";
    private static final String OPTIONS = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    @Test
    void upgradesV1AndBlocksInexactHistoryBeforeDdl() throws Exception {
        assumeTrue("true".equals(System.getenv("BF_RECEIPT_DECIMAL_QA")), "Dedicated MySQL migration rehearsal only");
        assertEquals("true", System.getenv("GITHUB_ACTIONS"));
        assertEquals("businessflow-master-data-ci", System.getenv("COMPOSE_PROJECT_NAME"));
        for (String schema : new String[]{GOOD, BAD}) {
            flyway(schema, "1").migrate();
            try (Connection connection = connect(schema); Statement s = connection.createStatement()) {
                s.executeUpdate("INSERT INTO receipt_entity(id,invoice_id,customer_id,customer_name,amount,currency,status,notes,created_at,updated_at) "
                        + "VALUES('receipt-old-1','17','7','Cliente QA'," + (schema.equals(GOOD) ? "24.5678" : "0.00001")
                        + ",'CLP','VALIDATED','Histórica','2026-12-20 10:02:00.123456','2026-12-20 10:03:00.123456'),"
                        + "('receipt-old-2','19','7','Cliente QA',999999999999999,'CLP','VALIDATED','Histórica',NULL,NULL)");
                assertColumn(s, "double");
            }
        }
        flyway(GOOD, "2").migrate();
        try (Connection connection = connect(GOOD); Statement s = connection.createStatement()) {
            assertColumn(s, "decimal");
            try (ResultSet rs = s.executeQuery("SELECT id,invoice_id,customer_id,amount,status,created_at,updated_at FROM receipt_entity ORDER BY id")) {
                assertTrue(rs.next()); assertEquals("receipt-old-1", rs.getString(1));
                assertEquals("17", rs.getString(2)); assertEquals("7", rs.getString(3));
                assertEquals(new BigDecimal("24.5678"), rs.getBigDecimal(4));
                assertEquals("VALIDATED", rs.getString(5));
                assertEquals("2026-12-20 10:02:00.123456", rs.getString(6));
                assertEquals("2026-12-20 10:03:00.123456", rs.getString(7));
                assertTrue(rs.next()); assertEquals("receipt-old-2", rs.getString(1));
                assertEquals(new BigDecimal("999999999999999.0000"), rs.getBigDecimal(4));
                assertNull(rs.getString(6)); assertNull(rs.getString(7)); assertFalse(rs.next());
            }
        }
        FlywayException rejected = assertThrows(FlywayException.class, () -> flyway(BAD, "2").migrate());
        boolean found = false;
        for (Throwable cause = rejected; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains("Receipt decimal migration blocked")) found = true;
        }
        assertTrue(found, rejected.toString());
        try (Connection connection = connect(BAD); Statement s = connection.createStatement()) {
            assertColumn(s, "double");
            try (ResultSet rs = s.executeQuery("SELECT amount FROM receipt_entity WHERE id='receipt-old-1'")) {
                assertTrue(rs.next()); assertEquals(0.00001, rs.getDouble(1));
            }
        }
        System.out.println("QA_RECEIPT_DECIMAL_MIGRATION PASS MySQL V1 to V2, historical amount, IDs/status/timestamps preserved, inexact history blocked before DDL");
    }

    private static Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(BASE + schema + OPTIONS, "businessflow", System.getenv("DB_PASSWORD"))
                .locations("classpath:db/migration").target(target).load();
    }
    private static Connection connect(String schema) throws SQLException {
        return DriverManager.getConnection(BASE + schema + OPTIONS, "businessflow", System.getenv("DB_PASSWORD"));
    }
    private static void assertColumn(Statement s, String type) throws SQLException {
        try (ResultSet rs = s.executeQuery("SELECT DATA_TYPE,NUMERIC_PRECISION,NUMERIC_SCALE,IS_NULLABLE FROM information_schema.columns "
                + "WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='receipt_entity' AND COLUMN_NAME='amount'")) {
            assertTrue(rs.next()); assertEquals(type, rs.getString(1)); assertEquals("NO", rs.getString(4));
            if ("decimal".equals(type)) { assertEquals(19, rs.getInt(2)); assertEquals(4, rs.getInt(3)); }
        }
    }
}
