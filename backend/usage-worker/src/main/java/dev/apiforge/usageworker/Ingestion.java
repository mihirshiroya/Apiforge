package dev.apiforge.usageworker;

import dev.apiforge.common.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class Ingestion {
  final ClickHouse store;
  final JsonMapper json;
  final KafkaTemplate<String, String> kafka;

  Ingestion(
      @Value("${forge.clickhouse:http://127.0.0.1:8123/}") String url,
      @Value("${forge.clickhouse-password:local-only}") String password,
      JsonMapper json,
      KafkaTemplate<String, String> kafka) {
    store = new ClickHouse(url, password);
    this.json = json;
    this.kafka = kafka;
    store.execute(
        """
 CREATE TABLE IF NOT EXISTS request_events(
 event_id UUID,request_id String,ts Int64,tenant_id UUID,version_id UUID,subscription_id Nullable(UUID),
 key_id Nullable(UUID),method LowCardinality(String),path_template String,status UInt16,latency_ms UInt64,
 request_bytes Int64,response_bytes Int64,billable Bool,
 at DateTime('UTC') MATERIALIZED toDateTime(intDiv(ts,1000)))
 ENGINE=ReplacingMergeTree PARTITION BY toYYYYMM(at)
 ORDER BY (tenant_id,ts,event_id) TTL at + INTERVAL 90 DAY
 """,
        Map.of());
    store.execute(
        "ALTER TABLE request_events ADD COLUMN IF NOT EXISTS input_tokens UInt64 DEFAULT 0, ADD COLUMN IF NOT EXISTS output_tokens UInt64 DEFAULT 0, ADD COLUMN IF NOT EXISTS token_status LowCardinality(String) DEFAULT 'off'",
        Map.of());
    try (var input = getClass().getResourceAsStream("/analytics.sql")) {
      String ddl = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
      for (String unit : List.of("Minute", "Hour"))
        store.execute(ddl.replace("UNIT", unit), Map.of());
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @KafkaListener(topics = RequestEvent.TOPIC, groupId = "forge-ingest-v1", batch = "true")
  void consume(List<String> records) {
    StringBuilder rows = new StringBuilder();
    for (String raw : records) {
      try {
        var e = json.readValue(raw, RequestEvent.class);
        if (e.event_id() == null
            || e.tenant_id() == null
            || e.version_id() == null
            || e.path_template() == null
            || e.request_id() == null
            || e.method() == null
            || e.status() < 100
            || e.status() > 599
            || e.latency_ms() < 0) throw new IllegalArgumentException();
        rows.append(json.writeValueAsString(e)).append('\n');
      } catch (RuntimeException malformed) {
        kafka.send(RequestEvent.TOPIC + ".dlq", raw).join();
      }
    }
    if (!rows.isEmpty())
      store.execute("INSERT INTO request_events FORMAT JSONEachRow\n" + rows, Map.of());
  }
}
