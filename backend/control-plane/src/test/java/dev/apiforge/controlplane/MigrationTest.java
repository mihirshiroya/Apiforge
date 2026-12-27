package dev.apiforge.controlplane;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

class MigrationTest {
  @Test
  void freshDatabaseCanBeMigratedTwice() {
    try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
      postgres.start();
      var flyway =
          Flyway.configure()
              .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
              .load();
      flyway.migrate();
      assertEquals(0, flyway.migrate().migrationsExecuted);
      flyway.validate();
      assertEquals("1", flyway.info().current().getVersion().getVersion());
    }
  }
}
