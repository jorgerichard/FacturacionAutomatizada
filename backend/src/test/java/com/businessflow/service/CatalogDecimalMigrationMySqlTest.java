package com.businessflow.service;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CatalogDecimalMigrationMySqlTest {
    private static final String GOOD = "catalog_decimal_qa_good", BAD = "catalog_decimal_qa_bad";
    private static String url(String schema) {
        return "jdbc:mysql://127.0.0.1:3311/" + schema + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC";
    }
    private static Flyway flyway(String schema, String target) {
        return Flyway.configure().dataSource(url(schema), "businessflow", System.getenv("DB_PASSWORD"))
                .locations("classpath:db/migration").target(target).load();
    }
    private static Connection connect(String schema) throws SQLException {
        return DriverManager.getConnection(url(schema), "businessflow", System.getenv("DB_PASSWORD"));
    }
    @Test void migratesV14AndRejectsInexactLegacyBeforeAnyDdl() throws Exception {
        assumeTrue("true".equals(System.getenv("BF_CATALOG_DECIMAL_QA")));
        assertEquals("true", System.getenv("GITHUB_ACTIONS"));
        assertEquals("businessflow-master-data-ci", System.getenv("COMPOSE_PROJECT_NAME"));
        for (String schema : new String[]{GOOD, BAD}) {
            flyway(schema,"14").migrate();
            try (Connection c = connect(schema); Statement s = c.createStatement()) {
                s.executeUpdate("INSERT INTO product_entity(id,name,sku,price) VALUES (1,'QA','A',24.5678),(2,'QA null','B',NULL),(3,'QA hist','C',-9)");
                s.executeUpdate("INSERT INTO inventory_item_entity(id,name,sku,stock,price) VALUES(1,'QA stock','A',7,999999999999999),(2,'QA stock null','B',0,NULL)");
                s.executeUpdate("INSERT INTO quotation_entity(id,customer_name,product_name,quantity,total,product_id,product_sku,unit_price,quoted_total) "
                        + "VALUES(1,'QA','QA',2," + (schema.equals(GOOD) ? "49.1356" : "0.00001") + ",1,'A',24.5678,49.1356),(2,'Legacy','QA',1,NULL,NULL,NULL,NULL,NULL)");
                checkColumns(s,"double");
            }
        }
        flyway(GOOD,"15").migrate();
        try (Connection c = connect(GOOD); Statement s = c.createStatement()) {
            checkColumns(s,"decimal");
            check(s,"SELECT price FROM product_entity WHERE id=1", "24.5678");
            check(s,"SELECT price FROM product_entity WHERE id=2", null);
            check(s,"SELECT price FROM product_entity WHERE id=3", "-9.0000");
            check(s,"SELECT price FROM inventory_item_entity WHERE id=1 AND sku='A' AND stock=7", "999999999999999.0000");
            check(s,"SELECT price FROM inventory_item_entity WHERE id=2 AND stock=0", null);
            check(s,"SELECT total FROM quotation_entity WHERE id=1 AND product_id=1 AND unit_price=24.5678 AND quoted_total=49.1356", "49.1356");
            check(s,"SELECT total FROM quotation_entity WHERE id=2 AND product_id IS NULL AND quoted_total IS NULL", null);
        }
        FlywayException ex = assertThrows(FlywayException.class, () -> flyway(BAD,"15").migrate());
        boolean blocked = false;
        for (Throwable t=ex; t!=null; t=t.getCause())
            if (t.getMessage()!=null && t.getMessage().contains("Catalog decimal migration blocked")) blocked=true;
        assertTrue(blocked, ex.toString());
        try (Connection c=connect(BAD); Statement s=c.createStatement()) {
            checkColumns(s,"double");
            try (ResultSet rs=s.executeQuery("SELECT total FROM quotation_entity WHERE id=1")) {
                assertTrue(rs.next()); assertEquals(0.00001,rs.getDouble(1));
            }
        }
        System.out.println("QA_CATALOG_DECIMAL_MIGRATION PASS MySQL V14 to V15 preserves historical prices, null, stock, quotation snapshots and links; inexact last column blocks all DDL");
    }
    private static void check(Statement s,String sql,String expected) throws SQLException {
        try (ResultSet rs=s.executeQuery(sql)) {
            assertTrue(rs.next());
            if (expected==null) assertNull(rs.getBigDecimal(1));
            else assertEquals(new BigDecimal(expected),rs.getBigDecimal(1));
            assertFalse(rs.next());
        }
    }
    private static void checkColumns(Statement s,String type) throws SQLException {
        try (ResultSet rs=s.executeQuery("SELECT DATA_TYPE,NUMERIC_PRECISION,NUMERIC_SCALE,IS_NULLABLE FROM information_schema.columns "
                + "WHERE table_schema=DATABASE() AND ((table_name IN ('product_entity','inventory_item_entity') AND column_name='price') OR (table_name='quotation_entity' AND column_name='total'))")) {
            int count=0;
            while (rs.next()) {
                count++; assertEquals(type,rs.getString(1)); assertEquals("YES",rs.getString(4));
                if ("decimal".equals(type)) { assertEquals(19,rs.getInt(2)); assertEquals(4,rs.getInt(3)); }
            }
            assertEquals(3,count);
        }
    }
}
