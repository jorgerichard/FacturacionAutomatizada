package com.businessflow.billing.service;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class BillingDecimalMigrationMySqlTest {
    private static final String BASE = "jdbc:mysql://127.0.0.1:3311/";
    private static final String GOOD = "billing_decimal_qa_good";
    private static final String BAD = "billing_decimal_qa_bad";
    private static final String OPTIONS = "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";

    @Test
    void upgradesPopulatedV6AndRefusesInexactHistoryWithoutChangingEitherColumn() throws Exception {
        assumeTrue("true".equals(System.getenv("BF_BILLING_DECIMAL_QA")), "Dedicated MySQL migration rehearsal only");
        assertEquals("true", System.getenv("GITHUB_ACTIONS"));
        assertEquals("businessflow-master-data-ci", System.getenv("COMPOSE_PROJECT_NAME"));

        for (String schema : new String[]{GOOD, BAD}) {
            flyway(schema, "6").migrate();
            try (Connection connection = connect(schema); Statement s = connection.createStatement()) {
                s.executeUpdate("INSERT INTO billing_invoices(id,customer_id,customer_name,number,payment_status,status,total,issued_at) VALUES "
                    + "(17,7,'Cliente QA','FAC-00017','Pagada','Pendiente',24.5678,'2026-12-20 10:00:00.123456'),"
                    + "(18,7,'Cliente QA','FAC-00018','Pendiente','Pendiente',NULL,NULL),"
                    + "(19,7,'Cliente QA','FAC-00019','Pendiente','Pendiente',999999999999999,NULL),"
                    + "(20,7,'Cliente QA','FAC-00020','Pendiente','Pendiente',0,NULL)");
                s.executeUpdate("INSERT INTO billing_payment_receipt_outbox(invoice_id,invoice_number,customer_id,customer_name,total,confirmed_at,published_at) "
                    + "VALUES(17,'FAC-00017',7,'Cliente QA',"
                    + (schema.equals(GOOD) ? "24.5678" : "0.00001")
                    + ",'2026-12-20 10:02:00.123456','2026-12-20 10:03:00.123456')");
                assertColumn(s, "billing_invoices", "double");
                assertColumn(s, "billing_payment_receipt_outbox", "double");
            }
        }

        flyway(GOOD, "7").migrate();
        try (Connection connection = connect(GOOD); Statement s = connection.createStatement()) {
            assertColumn(s, "billing_invoices", "decimal");
            assertColumn(s, "billing_payment_receipt_outbox", "decimal");
            try (ResultSet rs = s.executeQuery("SELECT id,total,number,payment_status,issued_at FROM billing_invoices ORDER BY id")) {
                assertTrue(rs.next()); assertEquals(17, rs.getInt("id"));
                assertEquals(new BigDecimal("24.5678"), rs.getBigDecimal("total"));
                assertEquals("FAC-00017", rs.getString("number")); assertEquals("Pagada", rs.getString("payment_status"));
                assertTrue(rs.getString("issued_at").startsWith("2026-12-20 10:00:00.123456"));
                assertTrue(rs.next()); assertEquals(18, rs.getInt("id")); assertNull(rs.getBigDecimal("total"));
                assertTrue(rs.next()); assertEquals(19, rs.getInt("id")); assertEquals(new BigDecimal("999999999999999.0000"), rs.getBigDecimal("total"));
                assertTrue(rs.next()); assertEquals(20, rs.getInt("id")); assertEquals(new BigDecimal("0.0000"), rs.getBigDecimal("total"));
                assertFalse(rs.next());
            }
            try (ResultSet rs = s.executeQuery("SELECT total,invoice_id,customer_id,confirmed_at,published_at FROM billing_payment_receipt_outbox")) {
                assertTrue(rs.next()); assertEquals(new BigDecimal("24.5678"), rs.getBigDecimal("total"));
                assertEquals(17, rs.getInt("invoice_id")); assertEquals(7, rs.getInt("customer_id"));
                assertTrue(rs.getString("confirmed_at").startsWith("2026-12-20 10:02:00.123456"));
                assertTrue(rs.getString("published_at").startsWith("2026-12-20 10:03:00.123456"));
                assertFalse(rs.next());
            }
        }
        var error = assertThrows(FlywayException.class, () -> flyway(BAD, "7").migrate());
        assertTrue(hasCause(error, "Decimal migration blocked"), error.toString());
        try (Connection connection = connect(BAD); Statement s = connection.createStatement()) {
            // The outbox fails preflight, so even the otherwise valid invoice column must stay DOUBLE.
            assertColumn(s, "billing_invoices", "double");
            assertColumn(s, "billing_payment_receipt_outbox", "double");
            try (ResultSet rs = s.executeQuery("SELECT total FROM billing_payment_receipt_outbox")) {
                assertTrue(rs.next()); assertEquals(0.00001, rs.getDouble(1));
            }
        }
        System.out.println("QA_BILLING_DECIMAL_MIGRATION PASS MySQL V6 to V7, precise values and historic null/status/timestamps preserved, inexact outbox blocks both DDL");
    }

    private static boolean hasCause(Throwable error, String text) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause.getMessage() != null && cause.getMessage().contains(text)) return true;
        }
        return false;
    }

    private static Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(BASE + schema + OPTIONS, "businessflow", System.getenv("DB_PASSWORD"))
                .locations("classpath:db/migration").target(target).load();
    }
    private static Connection connect(String schema) throws Exception {
        return DriverManager.getConnection(BASE + schema + OPTIONS, "businessflow", System.getenv("DB_PASSWORD"));
    }
    private static void assertColumn(Statement s, String table, String expected) throws Exception {
        try (ResultSet rs = s.executeQuery("SELECT DATA_TYPE,NUMERIC_PRECISION,NUMERIC_SCALE FROM information_schema.columns "
                + "WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='" + table + "' AND COLUMN_NAME='total'")) {
            assertTrue(rs.next());
            assertEquals(expected, rs.getString(1));
            if ("decimal".equals(expected)) { assertEquals(19, rs.getInt(2)); assertEquals(4, rs.getInt(3)); }
        }
    }
}
