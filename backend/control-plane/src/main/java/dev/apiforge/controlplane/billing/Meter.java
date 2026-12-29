package dev.apiforge.controlplane.billing;

import dev.apiforge.common.ClickHouse;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Component
public class Meter {
  final JdbcClient db, discovery;
  final TransactionTemplate tx;
  final ClickHouse store;
  final JsonMapper json;

  Meter(
      JdbcClient db,
      TransactionTemplate tx,
      JsonMapper json,
      @Value("${spring.datasource.url}") String url,
      @Value("${forge.relay-password:local-relay-only}") String pass,
      @Value("${forge.clickhouse:http://127.0.0.1:8123/}") String ch,
      @Value("${forge.clickhouse-password:local-only}") String password) {
    this.db = db;
    this.tx = tx;
    this.json = json;
    discovery = JdbcClient.create(new DriverManagerDataSource(url, "forge_relay", pass));
    store = new ClickHouse(ch, password);
  }

  @Scheduled(cron = "0 5 * * * *", zone = "UTC")
  void hourly() {
    for (UUID tenant :
        discovery.sql("select tenant_id from forge.billing_workspaces").query(UUID.class).list()) {
      tx.executeWithoutResult(
          s -> {
            db.sql("select set_config('forge.tenant',?,true)")
                .param(tenant.toString())
                .query()
                .singleRow();
            if (!db.sql("select pg_try_advisory_xact_lock(hashtext(?))")
                .param(tenant.toString())
                .query(Boolean.class)
                .single()) return;
            var now = Instant.now();
            var events =
                store.execute(
                    "SELECT subscription_id,intDiv(ts,3600000) AS h,count() AS n,sum(input_tokens) AS inputs,sum(output_tokens) AS outputs FROM request_events FINAL WHERE billable AND tenant_id={tenant:UUID} AND subscription_id IS NOT NULL AND ts<{boundary:Int64} GROUP BY subscription_id,h FORMAT JSON",
                    Map.of(
                        "tenant",
                        tenant,
                        "boundary",
                        now.truncatedTo(java.time.temporal.ChronoUnit.HOURS).toEpochMilli()));
            for (var e : json.readTree(events).get("data"))
              record(
                  UUID.fromString(e.get("subscription_id").asString()),
                  e.get("h").asLong(),
                  e.get("n").asLong(),
                  e.get("inputs").asLong(),
                  e.get("outputs").asLong());
            close(now);
          });
    }
  }

  public void record(UUID sub, long hour, long count, long input, long output) {
    db.sql(
            "insert into forge.usage_hourly(tenant_id,subscription_id,hour,calls,input_tokens,output_tokens) select tenant_id,id,?,?,?,? from forge.subscriptions where id=? on conflict(tenant_id,subscription_id,hour) do update set calls=excluded.calls,input_tokens=excluded.input_tokens,output_tokens=excluded.output_tokens")
        .params(hour, count, input, output, sub)
        .update();
  }

  public void close(Instant now) {
    var month = YearMonth.from(now.minusSeconds(21600).atZone(ZoneOffset.UTC)).minusMonths(1);
    for (var row :
        db.sql(
                "select s.id,s.started,s.ended,p.pricing from forge.subscriptions s join forge.plans p on p.id=s.plan_id where started is not null")
            .query()
            .listOfRows()) {
      var id = (UUID) row.get("id");
      long start = ((java.sql.Timestamp) row.get("started")).getTime();
      long end =
          row.get("ended") == null
              ? Long.MAX_VALUE
              : ((java.sql.Timestamp) row.get("ended")).getTime();
      String price = row.get("pricing").toString();
      for (var m = YearMonth.from(Instant.ofEpochMilli(start).atZone(ZoneOffset.UTC));
          !m.isAfter(month);
          m = m.plusMonths(1)) {
        long a = m.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long b = m.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long active = Math.max(0, Math.min(end, b) - Math.max(start, a));
        var totals =
            db.sql(
                    """
 select sum(calls),sum(input_tokens),sum(output_tokens) from (
 select calls,input_tokens,output_tokens from forge.usage_hourly where subscription_id=? and hour<?
 union all select -calls,-input_tokens,-output_tokens from forge.invoices where subscription_id=? and period<?) items
 """)
                .params(id, b / 3600000, id, m.atDay(1))
                .query(
                    (r, i) ->
                        new long[] {
                          Math.max(0, r.getLong(1)),
                          Math.max(0, r.getLong(2)),
                          Math.max(0, r.getLong(3))
                        })
                .single();
        long calls = totals[0], input = totals[1], output = totals[2];
        if (active == 0 && calls == 0 && input == 0 && output == 0) continue;
        var amount = json.readValue(price, Pricing.class).rate(calls, active, b - a, input, output);
        db.sql(
                "insert into forge.invoices(tenant_id,subscription_id,period,calls,pricing,total,input_tokens,output_tokens) values(forge.tenant(),?,?,?,?,?,?,?) on conflict do nothing")
            .params(id, m.atDay(1), calls, price, amount, input, output)
            .update();
      }
    }
  }
}
