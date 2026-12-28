package dev.apiforge.controlplane;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {
  public static void main(String[] args) {
    if ("true".equalsIgnoreCase(System.getenv("FORGE_MIGRATE_ONLY"))) {
      org.flywaydb.core.Flyway.configure()
          .dataSource(
              System.getenv("SPRING_FLYWAY_URL"),
              System.getenv("SPRING_FLYWAY_USER"),
              System.getenv("SPRING_FLYWAY_PASSWORD"))
          .defaultSchema("public")
          .load()
          .migrate();
      return;
    }
    SpringApplication.run(Application.class, args);
  }
}
