package dev.apiforge.controlplane;

import static org.springframework.http.HttpStatus.*;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/tenants")
@PreAuthorize("hasAuthority('SCOPE_platform-admin')")
class Admin {
  final JdbcClient db;
  final StringRedisTemplate redis;

  Admin(
      @Value("${spring.datasource.url}") String url,
      @Value("${forge.relay-password:local-relay-only}") String pass,
      StringRedisTemplate redis) {
    db = JdbcClient.create(new DriverManagerDataSource(url, "forge_relay", pass));
    this.redis = redis;
  }

  @GetMapping
  public Map<UUID, String> tenants() {
    var result = new LinkedHashMap<UUID, String>();
    for (var id :
        db.sql("select tenant_id from forge.billing_workspaces").query(UUID.class).list()) {
      result.put(
          id, Objects.requireNonNullElse(redis.opsForValue().get("ceiling-limit:" + id), "5000"));
    }
    return result;
  }

  @PutMapping("/{id}")
  public void update(@PathVariable UUID id, @RequestBody int ceiling) {
    if (ceiling < 0 || ceiling > 50000) throw new ResponseStatusException(BAD_REQUEST);
    if (db.sql("select count(*) from forge.billing_workspaces where tenant_id=?")
            .param(id)
            .query(Integer.class)
            .single()
        != 1) throw new ResponseStatusException(NOT_FOUND);
    redis.opsForValue().set("ceiling-limit:" + id, Integer.toString(ceiling));
  }
}
