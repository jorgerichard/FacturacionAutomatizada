package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import java.math.BigDecimal;
import java.sql.*;

/** Offline conversion. Validate ALL affected columns before any MySQL DDL. */
public final class V15__catalog_decimal_prices extends BaseJavaMigration {
    private static final BigDecimal MAX = new BigDecimal("999999999999999.9999");
    private static final String[][] COLUMNS = {
        {"product_entity", "price"}, {"inventory_item_entity", "price"}, {"quotation_entity", "total"}
    };
    @Override public boolean canExecuteInTransaction() { return false; }
    @Override public Integer getChecksum() { return 15001; }
    @Override public void migrate(Context context) throws Exception {
        Connection c = context.getConnection();
        if (!"MySQL".equalsIgnoreCase(c.getMetaData().getDatabaseProductName())) {
            throw new SQLException("V15 requires supported MySQL.");
        }
        for (String[] column : COLUMNS) {
            String table = column[0], field = column[1];
            try (Statement s = c.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                s.setFetchSize(Integer.MIN_VALUE);
                try (ResultSet rs = s.executeQuery("SELECT id," + field + ",CAST(" + field + " AS DECIMAL(19,4)) FROM " + table)) {
                    while (rs.next()) {
                        long id = rs.getLong(1);
                        double stored = rs.getDouble(2);
                        boolean missing = rs.wasNull();
                        BigDecimal candidate = rs.getBigDecimal(3);
                        if (missing && candidate == null) continue; // retain historical NULL
                        if (missing || !Double.isFinite(stored) || candidate == null) throw incompatible(table, id);
                        BigDecimal original = BigDecimal.valueOf(stored);
                        if (original.abs().compareTo(MAX) > 0 || original.stripTrailingZeros().scale() > 4
                                || original.compareTo(candidate) != 0) throw incompatible(table, id);
                    }
                }
            }
        }
        // No application writers may run during preflight and all three ALTERs.
        // MySQL DDL implicitly commits; restore a verified backup if any ALTER fails.
        try (Statement s = c.createStatement()) {
            for (String[] column : COLUMNS) {
                s.execute("ALTER TABLE " + column[0] + " MODIFY COLUMN " + column[1] + " DECIMAL(19,4) NULL");
            }
        }
    }
    private static SQLException incompatible(String table, long id) {
        return new SQLException("Catalog decimal migration blocked; reconcile " + table + " id=" + id + " before retrying. No value was rounded.");
    }
}
