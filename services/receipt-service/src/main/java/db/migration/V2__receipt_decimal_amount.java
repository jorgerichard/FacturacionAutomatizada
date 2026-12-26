package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.ResultSet;

/** Offline, fail-closed conversion of the original receipt amount. */
public final class V2__receipt_decimal_amount extends BaseJavaMigration {
    private static final BigDecimal MAX = new BigDecimal("999999999999999.9999");

    @Override public boolean canExecuteInTransaction() { return false; }
    @Override public Integer getChecksum() { return 2001; }

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();
        if (!connection.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL")) {
            throw new SQLException("V2 requires the supported MySQL database.");
        }
        try (Statement s = connection.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
            s.setFetchSize(Integer.MIN_VALUE);
            try (ResultSet rs = s.executeQuery("SELECT id, amount, CAST(amount AS DECIMAL(19,4)) FROM receipt_entity")) {
                while (rs.next()) {
                    String id = rs.getString(1);
                    double stored = rs.getDouble(2);
                    boolean missing = rs.wasNull();
                    BigDecimal candidate = rs.getBigDecimal(3);
                    if (missing || !Double.isFinite(stored) || candidate == null) throw incompatible(id);
                    BigDecimal original = BigDecimal.valueOf(stored);
                    if (original.abs().compareTo(MAX) > 0 || original.stripTrailingZeros().scale() > 4
                            || original.compareTo(candidate) != 0) throw incompatible(id);
                }
            }
        }
        try (Statement s = connection.createStatement()) {
            s.execute("ALTER TABLE receipt_entity MODIFY COLUMN amount DECIMAL(19,4) NOT NULL");
        }
    }

    private static SQLException incompatible(String id) {
        return new SQLException("Receipt decimal migration blocked; reconcile receipt " + id + " before retrying. No value was rounded.");
    }
}
