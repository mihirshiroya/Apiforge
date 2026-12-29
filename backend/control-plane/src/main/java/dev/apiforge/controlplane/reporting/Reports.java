package dev.apiforge.controlplane.reporting;

import static dev.apiforge.controlplane.identity.Identity.Role.*;

import dev.apiforge.common.ClickHouse;
import dev.apiforge.controlplane.identity.Identity;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}")
@Transactional(readOnly = true)
class Reports {
  final ClickHouse store;
  final Identity auth;
  final org.springframework.jdbc.core.simple.JdbcClient db;
  final JsonMapper json;

  Reports(
      org.springframework.jdbc.core.simple.JdbcClient db,
      Identity auth,
      JsonMapper json,
      @Value("${forge.clickhouse:http://127.0.0.1:8123/}") String url,
      @Value("${forge.clickhouse-password:local-only}") String password) {
    store = new ClickHouse(url, password);
    this.auth = auth;
    this.db = db;
    this.json = json;
  }

  Object query(
      UUID tenant, String fields, String table, String clause, Map<String, Object> params) {
    auth.require(tenant, OWNER, PUBLISHER, ANALYST);
    params.put("tenant", tenant);
    String data =
        store.execute(
            "SELECT "
                + fields
                + " FROM "
                + table
                + " FINAL WHERE tenant_id={tenant:UUID} "
                + clause
                + " FORMAT JSON",
            params);
    return json.readTree(data).get("data");
  }

  @GetMapping("/analytics/tokens")
  public Object tokens(@PathVariable UUID tenant) {
    return query(
        tenant,
        "version_id,count() AS calls,sum(input_tokens) AS inputs,sum(output_tokens) AS outputs,countIf(token_status='unavailable') AS missing",
        "request_events",
        "AND at>=now()-INTERVAL 30 DAY AND token_status!='off' GROUP BY version_id ORDER BY inputs+outputs DESC LIMIT 100",
        new HashMap<>());
  }

  @Value("${forge.anomalies.enabled:false}")
  boolean anomaliesEnabled;

  @Value("classpath:anomalies.sql")
  org.springframework.core.io.Resource detection;

  @GetMapping("/analytics/anomalies")
  public Object anomalies(
      @PathVariable UUID tenant,
      @RequestParam(defaultValue = "50") int minimum,
      @RequestParam(defaultValue = "3") int factor)
      throws java.io.IOException {
    auth.require(tenant, OWNER, PUBLISHER, ANALYST);
    if (!anomaliesEnabled)
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.NOT_FOUND);
    if (minimum < 5 || minimum > 1000000 || factor < 2 || factor > 20)
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.BAD_REQUEST);
    long endMs = System.currentTimeMillis();
    var data =
        store.execute(
            detection.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),
            Map.of("tenant", tenant, "minimum", minimum, "factor", factor, "endMs", endMs));
    return Map.of("endMs", endMs, "rows", json.readTree(data).get("data"));
  }

  @GetMapping("/logs")
  public Object logs(
      @PathVariable UUID tenant,
      @RequestParam(required = false) UUID keyId,
      @RequestParam(required = false) Long endMs,
      @RequestParam(required = false) UUID requestId,
      @RequestParam(required = false) Integer status,
      @RequestParam(required = false) UUID subscription,
      @RequestParam(required = false) UUID version) {
    var params = new HashMap<String, Object>();
    String where = "";
    if (keyId != null) {
      where += " AND key_id={keyId:UUID}";
      params.put("keyId", keyId);
    }
    if (endMs != null) {
      if (endMs < 300000)
        throw new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.BAD_REQUEST);
      where += " AND ts>={begin:Int64} AND ts<{end:Int64}";
      params.put("begin", endMs - 300000);
      params.put("end", endMs);
    }
    if (requestId != null) {
      where += " AND request_id={id:String}";
      params.put("id", requestId);
    }
    if (status != null) {
      where += " AND status={status:UInt16}";
      params.put("status", status);
    }
    if (subscription != null) {
      where += " AND subscription_id={sub:UUID}";
      params.put("sub", subscription);
    }
    if (version != null) {
      where += " AND version_id={version:UUID}";
      params.put("version", version);
    }
    return query(tenant, "*", "request_events", where + " ORDER BY ts DESC LIMIT 100", params);
  }

  enum Group {
    TIME,
    VERSION,
    CONSUMER
  }

  @GetMapping("/analytics/timeseries")
  public Object analytics(
      @PathVariable UUID tenant,
      @RequestParam(defaultValue = "1") int days,
      @RequestParam(defaultValue = "TIME") Group group) {
    return json.readTree(series(tenant, days, group, "JSON")).get("data");
  }

  @GetMapping(value = "/analytics/export", produces = "text/csv")
  public String export(@PathVariable UUID tenant, @RequestParam(defaultValue = "30") int days) {
    return series(tenant, days, Group.TIME, "CSVWithNames");
  }

  String series(UUID tenant, int days, Group group, String format) {
    if (days < 1 || days > 90)
      throw new org.springframework.web.server.ResponseStatusException(
          org.springframework.http.HttpStatus.BAD_REQUEST);
    var role = auth.require(tenant);
    Map<String, Object> params = new HashMap<>();
    params.put("tenant", tenant);
    params.put("days", days);
    String scope = "";
    if (role == DEVELOPER) {
      var subs =
          db.sql(
                  "select s.id from forge.subscriptions s join forge.applications a on s.app_id=a.id where a.subject=?")
              .param(Identity.actor())
              .query(UUID.class)
              .list();
      scope = " AND consumer IN {subscriptions:Array(UUID)} ";
      params.put(
          "subscriptions",
          subs.stream()
              .map(id -> "'" + id + "'")
              .collect(java.util.stream.Collectors.joining(",", "[", "]")));
    }
    String dimension =
        switch (group) {
          case TIME -> "bucket";
          case VERSION -> "version_id";
          case CONSUMER -> "consumer";
        };
    String view = days == 1 ? "traffic_Minute" : "traffic_Hour";
    String order = group == Group.TIME ? "label" : "requests DESC LIMIT 10";
    return store.execute(
        "SELECT "
            + dimension
            + " AS label,uniqExactMerge(calls) AS requests,uniqExactIfMerge(failures) AS errors,quantilesTDigestMerge(0.5,0.95,0.99)(latency) AS ms FROM "
            + view
            + " WHERE tenant_id={tenant:UUID} AND bucket>=now()-toIntervalDay({days:UInt8}) "
            + scope
            + " GROUP BY label ORDER BY "
            + order
            + " FORMAT "
            + format,
        params);
  }
}
