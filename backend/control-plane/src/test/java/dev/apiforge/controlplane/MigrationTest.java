package dev.apiforge.controlplane;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Properties;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

class MigrationTest {
  private Flyway connect(PostgreSQLContainer postgres) throws Exception {
    var config = new Properties();
    try (var stream = getClass().getResourceAsStream("/application.properties")) {
      config.load(stream);
    }
    return Flyway.configure()
        .defaultSchema(config.getProperty("spring.flyway.default-schema"))
        .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
        .load();
  }

  @Test
  void freshDatabaseCanBeMigratedTwice() throws Exception {
    try (var postgres = new PostgreSQLContainer("postgres:17-alpine")) {
      postgres.withUsername("forge");
      postgres.start();
      connect(postgres).migrate();
      var flyway = connect(postgres);
      assertEquals(0, flyway.migrate().migrationsExecuted);
      flyway.validate();
      assertEquals("11", flyway.info().current().getVersion().getVersion());
    }
  }
}
