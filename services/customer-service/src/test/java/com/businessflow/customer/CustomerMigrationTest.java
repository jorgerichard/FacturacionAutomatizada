package com.businessflow.customer;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CustomerMigrationTest {

    @Test
    void adoptsPreviouslyCreatedSchemaWithoutChangingItsCustomerRecords() throws Exception {
        String url = "jdbc:h2:mem:customers-existing-" + UUID.randomUUID() + ";MODE=MySQL";
        try (var connection = DriverManager.getConnection(url, "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE customers (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        name VARCHAR(255) NOT NULL,
                        rut VARCHAR(255) NOT NULL UNIQUE,
                        email VARCHAR(255) NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    INSERT INTO customers (id, name, rut, email)
                    VALUES (17, 'Cliente existente', '1-9', 'existing@example.test')
                    """);

            var flyway = Flyway.configure().dataSource(url, "sa", "")
                    .baselineOnMigrate(true).baselineVersion("0").load();
            assertThat(flyway.migrate().migrationsExecuted).isEqualTo(2);
            assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("2");
            assertThat(flyway.migrate().migrationsExecuted).isZero();

            try (var rows = statement.executeQuery("SELECT id, name, rut, email, active FROM customers")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getLong("id")).isEqualTo(17L);
                assertThat(rows.getString("name")).isEqualTo("Cliente existente");
                assertThat(rows.getString("rut")).isEqualTo("1-9");
                assertThat(rows.getString("email")).isEqualTo("existing@example.test");
                assertThat(rows.getBoolean("active")).isTrue();
                assertThat(rows.next()).isFalse();
            }
        }
    }
}
