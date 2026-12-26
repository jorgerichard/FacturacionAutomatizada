package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Offline schema upgrade: drain old writers before starting Billing.
 * Verify BOTH legacy columns before issuing any DDL. Preserve NULL invoice
 * amounts and exactly representable historical zero/negative values for
 * reconciliation; do not silently round any existing stored amount.
 */
public final class V7__billing_decimal_amounts extends BaseJavaMigration {
    private static final BigDecimal MAX = new BigDecimal("999999999999999.9999");

    @Override
    public boolean canExecuteInTransaction() { return false; }

    @Override
    public Integer getChecksum() { return 7001; }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        boolean mysql = connection.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL");
        if (!mysql) throw new SQLException("V7 requires the supported MySQL database.");
        check(connection, "billing_invoices", "id", true);
        check(connection, "billing_payment_receipt_outbox", "invoice_id", false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE billing_invoices MODIFY COLUMN total DECIMAL(19,4) NULL");
            statement.execute("ALTER TABLE billing_payment_receipt_outbox MODIFY COLUMN total DECIMAL(19,4) NOT NULL");
        }
    }

    private static void check(Connection connection, String table, String idColumn, boolean allowNull) throws SQLException {
        String sql = "SELECT " + idColumn + ", total, CAST(total AS DECIMAL(19,4)) FROM " + table;
        try (Statement statement = connection.createStatement(java.sql.ResultSet.TYPE_FORWARD_ONLY,
                java.sql.ResultSet.CONCUR_READ_ONLY)) {
            // MySQL Connector/J streaming prevents materializing the whole history.
            statement.setFetchSize(Integer.MIN_VALUE);
            try (var rows = statement.executeQuery(sql)) {
                while (rows.next()) {
                    long id = rows.getLong(1);
                    double old = rows.getDouble(2);
                    boolean missing = rows.wasNull();
                    BigDecimal candidate = rows.getBigDecimal(3);
                    if (missing && allowNull && candidate == null) continue;
                    if (missing || !Double.isFinite(old) || candidate == null) {
                        throw incompatible(table, id);
                    }
                    BigDecimal original = BigDecimal.valueOf(old);
                    if (original.abs().compareTo(MAX) > 0 || original.stripTrailingZeros().scale() > 4
                            || original.compareTo(candidate) != 0) {
                        throw incompatible(table, id);
                    }
                    // Also enforce the target scale without rounding.
                    original.setScale(4, RoundingMode.UNNECESSARY);
                }
            }
        }
    }

    private static SQLException incompatible(String table, long id) {
        return new SQLException("Decimal migration blocked; reconcile " + table + " row " + id
                + " before retrying. No value was rounded.");
    }
}
