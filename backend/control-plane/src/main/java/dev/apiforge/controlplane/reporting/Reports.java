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
  final JsonMapper json;

  Reports(
      Identity auth,
      JsonMapper json,
      @Value("${forge.clickhouse:http://127.0.0.1:8123/}") String url,
      @Value("${forge.clickhouse-password:local-only}") String password) {
    store = new ClickHouse(url, password);
    this.auth = auth;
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

  @GetMapping("/logs")
  public Object logs(
      @PathVariable UUID tenant,
      @RequestParam(required = false) UUID requestId,
      @RequestParam(required = false) Integer status,
      @RequestParam(required = false) UUID subscription,
      @RequestParam(required = false) UUID version) {
    var params = new HashMap<String, Object>();
    String where = "";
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
}
