package dev.apiforge.controlplane.registry;

import static dev.apiforge.common.Snapshot.*;

import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "forge.relay", havingValue = "true")
class Relay {
  final JdbcTemplate jdbc;
  final TransactionTemplate tx;
  final StringRedisTemplate redis;
  final KafkaTemplate<String, String> events;

  Relay(
      @Value("${spring.datasource.url}") String url,
      @Value("${forge.relay-password:local-relay-only}") String password,
      StringRedisTemplate redis,
      KafkaTemplate<String, String> events) {
    var source = new DriverManagerDataSource(url, "forge_relay", password);
    jdbc = new JdbcTemplate(source);
    tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    this.redis = redis;
    this.events = events;
  }

  @Scheduled(fixedDelay = 500)
  void flush() {
    tx.executeWithoutResult(
        status -> {
          if (!Boolean.TRUE.equals(
              jdbc.queryForObject("select pg_try_advisory_xact_lock(8743201)", Boolean.class)))
            return;
          for (var row : jdbc.queryForList("select * from forge.pending_routes limit 100")) {
            String id = row.get("id").toString();
            redis.opsForHash().put(HASH, id, row.get("payload").toString());
            try {
              events.send(TOPIC, id, id).get(3, TimeUnit.SECONDS);
            } catch (Exception e) {
              throw new IllegalStateException("Configuration delivery pending", e);
            }
            jdbc.queryForList(
                "select forge.delivered(?,?,?)",
                row.get("tenant_id"),
                row.get("id"),
                row.get("revision"));
          }
        });
  }
}
