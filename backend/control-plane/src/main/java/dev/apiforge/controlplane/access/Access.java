package dev.apiforge.controlplane.access;

import static dev.apiforge.controlplane.identity.Identity.Role.*;
import static dev.apiforge.controlplane.identity.Identity.actor;
import static org.springframework.http.HttpStatus.*;

import dev.apiforge.common.Grant;
import dev.apiforge.controlplane.identity.Identity;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/tenants/{t}")
@Transactional
public class Access {
  private final Identity auth;
  private final JdbcClient db;
  private final StringRedisTemplate redis;
  private final JsonMapper json;
  private final String pepper;

  Access(
      Identity auth,
      JdbcClient db,
      StringRedisTemplate redis,
      JsonMapper json,
      @Value("${forge.pepper:}") String pepper) {
    this.auth = auth;
    this.db = db;
    this.redis = redis;
    this.json = json;
    this.pepper = pepper;
  }

  public record Plan(
      UUID version,
      String name,
      boolean approval,
      Integer rate,
      Integer burst,
      Long quota,
      Boolean soft,
      dev.apiforge.controlplane.billing.Pricing pricing) {
    public Plan {
      if (soft == null) soft = false;
      if (rate == null) rate = 10;
      if (burst == null) burst = 20;
      if (quota == null) quota = 10000L;
    }
  }

  public record Subscription(UUID application, UUID plan) {}

  public record Key(String environment, String methods, int days) {}

  static ResponseStatusException missing() {
    return new ResponseStatusException(NOT_FOUND);
  }

  static void check(boolean valid) {
    if (!valid) throw new ResponseStatusException(BAD_REQUEST);
  }

  @PostMapping("/plans")
  public UUID plan(@PathVariable UUID t, @RequestBody Plan p) {
    auth.require(t, OWNER, PUBLISHER);
    check(
        p.rate() > 0
            && p.rate() <= 100000
            && p.burst() > 0
            && p.burst() <= 100000
            && p.quota() > 0
            && p.quota() <= 1000000000000L);
    if (p.pricing() != null
        && p.pricing().model() == dev.apiforge.controlplane.billing.Pricing.Model.TOKENS)
      check(
          Boolean.TRUE.equals(
              db.sql(
                      "select coalesce((policy->>'ai')::boolean,false) from forge.versions where id=? for update")
                  .param(p.version())
                  .query(Boolean.class)
                  .optional()
                  .orElse(false)));
    check(p.name() != null && !p.name().isBlank() && p.name().length() <= 100);
    UUID id =
        db.sql(
                "insert into forge.plans(tenant_id,version_id,name,approval,rate,burst,quota,soft,pricing) select tenant_id,id,?,?,?,?,?,?,? from forge.versions where id=? and state='PUBLISHED' returning id")
            .params(
                p.name(),
                p.approval(),
                p.rate(),
                p.burst(),
                p.quota(),
                p.soft(),
                p.pricing() == null ? "{}" : json.writeValueAsString(p.pricing()),
                p.version())
            .query(UUID.class)
            .optional()
            .orElseThrow(Access::missing);
    auth.audit("plan", id.toString(), null, p.name());
    return id;
  }

  @GetMapping("/catalog")
  public List<Map<String, Object>> catalog(
      @PathVariable UUID t, @RequestParam(defaultValue = "") String q) {
    var role = auth.require(t);
    return db.sql(
            "select p.id,a.name,a.slug,v.major,a.description,v.operations::text,v.examples::text,v.spec,p.name as plan,p.pricing,p.approval from forge.plans p join forge.versions v on v.id=p.version_id join forge.apis a on a.id=v.api_id where v.state='PUBLISHED' and (a.visibility='PUBLIC' or ?) and a.name ilike ? order by a.slug")
        .params(role == OWNER || role == PUBLISHER, "%" + q + "%")
        .query()
        .listOfRows();
  }

  @GetMapping("/applications")
  public List<Map<String, Object>> apps(@PathVariable UUID t) {
    auth.require(t);
    return db.sql("select id,name from forge.applications where subject=?")
        .param(actor())
        .query()
        .listOfRows();
  }

  @PostMapping("/applications")
  public UUID app(@PathVariable UUID t, @RequestBody Map<String, String> body) {
    String name = body.getOrDefault("name", "");
    auth.require(t);
    check(!name.isBlank() && name.length() <= 100);
    UUID id =
        db.sql(
                "insert into forge.applications(tenant_id,subject,name) values(forge.tenant(),?,?) returning id")
            .params(actor(), name)
            .query(UUID.class)
            .single();
    auth.audit("application", id.toString(), null, name);
    return id;
  }

  @PostMapping("/subscriptions")
  public UUID subscribe(@PathVariable UUID t, @RequestBody Subscription s) {
    var role = auth.require(t);
    UUID id =
        db.sql(
                """
 insert into forge.subscriptions(tenant_id,app_id,plan_id,status)
 select forge.tenant(),a.id,p.id,case when p.approval then 'PENDING' else 'ACTIVE' end
 from forge.applications a cross join forge.plans p join forge.versions v on p.version_id=v.id join forge.apis api on api.id=v.api_id
 where a.subject=? and a.id=? and p.id=? and (api.visibility='PUBLIC' or ?) and v.state='PUBLISHED'
 on conflict do nothing returning id
 """)
            .params(actor(), s.application(), s.plan(), role == OWNER || role == PUBLISHER)
            .query(UUID.class)
            .optional()
            .orElseThrow(Access::missing);
    auth.audit("subscribe", id.toString(), null, s.plan().toString());
    return id;
  }

  @GetMapping("/subscriptions")
  public List<Map<String, Object>> subscriptions(@PathVariable UUID t) {
    var r = auth.require(t);
    var result =
        db.sql(
                "select s.id,s.status,p.rate,p.burst,p.quota,p.soft,a.name,p.name as plan,a.subject=? as mine from forge.subscriptions s join forge.applications a on s.app_id=a.id join forge.plans p on p.id=s.plan_id where a.subject=? or ?")
            .params(actor(), actor(), r == OWNER || r == PUBLISHER)
            .query()
            .listOfRows();
    for (var row : result) {
      String usage = redis.opsForValue().get(Grant.usage(t, (UUID) row.get("id")));
      row.put("used", usage == null ? 0 : Long.parseLong(usage));
    }
    return result;
  }

  @PutMapping("/subscriptions/{id}")
  public void status(
      @PathVariable UUID t, @PathVariable UUID id, @RequestBody Map<String, String> body) {
    auth.require(t, OWNER, PUBLISHER);
    String status = body.getOrDefault("status", "");
    check(Set.of("ACTIVE", "SUSPENDED", "CANCELLED").contains(status));
    String old =
        db.sql(
                "select status from forge.subscriptions where id=? and status!='CANCELLED' for update")
            .param(id)
            .query(String.class)
            .optional()
            .orElseThrow(Access::missing);
    db.sql("update forge.subscriptions set status=? where id=?").params(status, id).update();
    if (!status.equals("ACTIVE"))
      for (UUID key :
          db.sql("select id from forge.api_keys where subscription_id=? and not revoked")
              .param(id)
              .query(UUID.class)
              .list()) invalidate(t, key);
    auth.audit("status", id.toString(), old, status);
  }

  @PostMapping("/subscriptions/{id}/keys")
  public Map<String, String> issue(
      @PathVariable UUID t, @PathVariable UUID id, @RequestBody Key options) {
    auth.require(t);
    check(
        options.days() > 0
            && options.days() <= 365
            && Set.of("test", "live").contains(options.environment())
            && options.methods() != null
            && options
                .methods()
                .matches(
                    "(GET|PUT|POST|DELETE|PATCH|HEAD|OPTIONS)(,(GET|PUT|POST|DELETE|PATCH|HEAD|OPTIONS))*"));
    var version =
        db
            .sql(
                "select p.version_id,p.rate,p.burst,p.quota,p.soft from forge.subscriptions s join forge.applications a on a.id=s.app_id join forge.plans p on p.id=s.plan_id where a.subject=? and s.id=? and s.status='ACTIVE' for update of s")
            .params(actor(), id)
            .query()
            .listOfRows()
            .stream()
            .findFirst()
            .orElseThrow(Access::missing);
    UUID key = UUID.randomUUID();
    String secret = Grant.secret();
    String digest = Grant.digest(secret, pepper);
    long expires = Instant.now().plus(Duration.ofDays(options.days())).getEpochSecond();
    db.sql(
            "insert into forge.api_keys(tenant_id,id,subscription_id,digest,environment,methods,expires) values(forge.tenant(),?,?,?,?,?,to_timestamp(?))")
        .params(key, id, digest, options.environment(), options.methods(), expires)
        .update();
    var grant =
        new Grant(
            t,
            (UUID) version.get("version_id"),
            id,
            options.environment(),
            options.methods(),
            expires,
            digest,
            (int) version.get("rate"),
            (int) version.get("burst"),
            (long) version.get("quota"),
            (boolean) version.get("soft"));
    auth.audit("issue", key.toString(), null, options.methods());
    redis
        .opsForValue()
        .set(Grant.key(t, key), json.writeValueAsString(grant), Duration.ofDays(options.days()));
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          public void afterCompletion(int status) {
            if (status != STATUS_COMMITTED) redis.delete(Grant.key(t, key));
          }
        });
    return Map.of("key", "apf_" + options.environment() + "_" + key + "_" + secret);
  }

  static final String OWN =
      " from forge.api_keys k join forge.subscriptions s on s.id=k.subscription_id join forge.applications a on a.id=s.app_id where a.subject=? and not k.revoked";

  @GetMapping("/keys")
  public List<Map<String, Object>> keys(@PathVariable UUID t) {
    auth.require(t);
    var keys =
        db.sql("select k.id,k.subscription_id,k.environment,k.expires,k.methods" + OWN)
            .param(actor())
            .query()
            .listOfRows();
    for (var key : keys)
      key.put("last_used", redis.opsForValue().get("used:" + t + ":" + key.get("id")));
    return keys;
  }

  void invalidate(UUID t, UUID id) {
    db.sql("update forge.api_keys set revoked=true where id=?").param(id).update();
    redis.delete(Grant.key(t, id));
    auth.audit("revoke", id.toString(), "active", "revoked");
  }

  @DeleteMapping("/keys/{id}")
  public void revoke(@PathVariable UUID t, @PathVariable UUID id) {
    auth.require(t);
    db.sql("select k.id" + OWN + " and k.id=? for update of k")
        .params(actor(), id)
        .query(UUID.class)
        .optional()
        .orElseThrow(Access::missing);
    invalidate(t, id);
  }

  @PostMapping("/keys/{id}/rotate")
  public Map<String, String> rotate(@PathVariable UUID t, @PathVariable UUID id) {
    auth.require(t);
    var old =
        db
            .sql(
                "select k.subscription_id,k.environment,k.methods"
                    + OWN
                    + " and k.id=? and k.expires>now() for update of s,k")
            .params(actor(), id)
            .query()
            .listOfRows()
            .stream()
            .findFirst()
            .orElseThrow(Access::missing);
    var result =
        issue(
            t,
            (UUID) old.get("subscription_id"),
            new Key((String) old.get("environment"), (String) old.get("methods"), 30));
    db.sql("update forge.api_keys set expires=least(expires,now()+interval '5 minutes') where id=?")
        .param(id)
        .update();
    String cache = Grant.key(t, id);
    Long ttl = redis.getExpire(cache);
    if (ttl != null && ttl > 300) redis.expire(cache, Duration.ofMinutes(5));
    auth.audit("rotate", id.toString(), "active", "overlap");
    return result;
  }
}
