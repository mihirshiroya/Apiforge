package dev.apiforge.controlplane.registry;

import static dev.apiforge.controlplane.identity.Identity.Role.*;
import static org.springframework.http.HttpStatus.*;

import dev.apiforge.controlplane.identity.Identity;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import java.net.URI;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}")
@Transactional
public class Registry {
  @org.springframework.beans.factory.annotation.Value("${forge.ai.enabled:false}")
  boolean aiEnabled;

  @org.springframework.beans.factory.annotation.Value("${forge.streams.enabled:false}")
  boolean streamsEnabled;

  @org.springframework.beans.factory.annotation.Value("${forge.grpc.enabled:false}")
  boolean grpcEnabled;

  private List<String> pluginIds = List.of();

  @org.springframework.beans.factory.annotation.Value("${forge.plugins.allowed:}")
  void plugins(String ids) {
    pluginIds = dev.apiforge.common.GatewayPlugin.allowed(ids);
  }

  boolean supported(dev.apiforge.common.Policy policy) {
    return policy.valid()
        && pluginIds.containsAll(policy.plugins())
        && (!policy.grpc() || grpcEnabled)
        && (!policy.ai() || aiEnabled)
        && (policy.streamSeconds() == 0 || streamsEnabled);
  }

  @org.springframework.beans.factory.annotation.Value("${forge.config.enabled:false}")
  boolean configEnabled;

  private final Identity identity;
  private final JdbcClient db;
  private final JsonMapper json;

  final org.springframework.data.redis.core.StringRedisTemplate redis;

  @GetMapping("/versions/{id}/deployment")
  public Set<String> deployment(@PathVariable UUID tenant, @PathVariable UUID id) {
    publisher(tenant);
    if (db.sql("select count(*) from forge.versions where id=?")
            .param(id)
            .query(Integer.class)
            .single()
        == 0) throw new ResponseStatusException(NOT_FOUND);
    return redis
        .opsForZSet()
        .rangeByScore("loaded:" + id, System.currentTimeMillis() - 10000, Double.POSITIVE_INFINITY);
  }

  Registry(
      org.springframework.data.redis.core.StringRedisTemplate redis,
      Identity identity,
      JdbcClient db,
      JsonMapper json) {
    this.identity = identity;
    this.db = db;
    this.json = json;
    this.redis = redis;
  }

  public enum Visibility {
    PUBLIC,
    PRIVATE,
    INVITE
  }

  public record Api(String name, String slug, String description, Visibility visibility) {}

  public record Version(int major, String upstream, String specification) {}

  public enum State {
    DRAFT,
    PUBLISHED,
    DEPRECATED,
    RETIRED
  }

  void publisher(UUID tenant) {
    identity.require(tenant, OWNER, PUBLISHER);
  }

  static void check(boolean ok) {
    if (!ok) throw new ResponseStatusException(BAD_REQUEST);
  }

  @GetMapping("/apis")
  public List<Map<String, Object>> apis(@PathVariable UUID tenant) {
    publisher(tenant);
    return db.sql("select id,name,slug,description,visibility from forge.apis order by slug")
        .query()
        .listOfRows();
  }

  @PostMapping("/apis")
  public UUID register(@PathVariable UUID tenant, @RequestBody Api body) {
    publisher(tenant);
    check(
        body.name() != null
            && !body.name().isBlank()
            && body.name().length() <= 100
            && body.slug() != null
            && body.slug().matches("[a-z][a-z0-9-]{0,62}")
            && body.visibility() != null
            && body.description() != null
            && body.description().length() <= 4000);
    UUID id =
        db.sql(
                "insert into forge.apis(tenant_id,name,slug,description,visibility) values(forge.tenant(),?,?,?,?) on conflict do nothing returning id")
            .params(body.name(), body.slug(), body.description(), body.visibility().name())
            .query(UUID.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(CONFLICT));
    identity.audit("register", id.toString(), null, body.slug());
    return id;
  }

  @GetMapping("/apis/{api}/versions")
  public List<Map<String, Object>> versions(@PathVariable UUID tenant, @PathVariable UUID api) {
    publisher(tenant);
    return db.sql(
            "select id,major,state,upstream,operations::text,policy::text,revision,? as configurable,? as ai_enabled, ? as streams_enabled, ? as grpc_enabled, ? as plugin_ids from forge.versions where api_id=? order by major desc")
        .params(
            configEnabled, aiEnabled, streamsEnabled, grpcEnabled, String.join(",", pluginIds), api)
        .query()
        .listOfRows();
  }

  static List<String> parse(String spec, Map<String, Map<String, String>> examples) {
    check(spec != null && spec.length() <= 1000000);
    ParseOptions options = new ParseOptions();
    options.setResolve(false);
    options.setResolveFully(false);
    var result = new OpenAPIV3Parser().readContents(spec, null, options);
    var doc = result.getOpenAPI();
    check(
        doc != null
            && doc.getOpenapi() != null
            && doc.getOpenapi().startsWith("3.")
            && doc.getPaths() != null
            && result.getMessages().isEmpty());
    List<String> operations = new ArrayList<>();
    doc.getPaths()
        .forEach(
            (path, item) -> {
              check(path.startsWith("/") && item != null && item.get$ref() == null);
              item.readOperationsMap()
                  .forEach(
                      (verb, op) -> {
                        String key = verb + " " + path;
                        operations.add(key);
                        if (examples != null) {
                          var scenarios = Examples.extract(op);
                          if (!scenarios.isEmpty()) examples.put(key, scenarios);
                        }
                      });
            });
    check(!operations.isEmpty());
    return operations;
  }

  @PostMapping("/apis/{api}/versions")
  public UUID upload(@PathVariable UUID tenant, @PathVariable UUID api, @RequestBody Version body) {
    publisher(tenant);
    check(body.major() > 0 && body.upstream() != null);
    URI uri;
    try {
      uri = URI.create(body.upstream());
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(BAD_REQUEST);
    }
    check(
        uri.getHost() != null
            && uri.getUserInfo() == null
            && uri.getFragment() == null
            && uri.getQuery() == null
            && Set.of("http", "https").contains(uri.getScheme()));
    check(dev.apiforge.common.Addresses.safe(uri));
    var examples = new TreeMap<String, Map<String, String>>();
    var operations =
        parse(body.specification(), "mock.apiforge.test".equals(uri.getHost()) ? examples : null);
    var encoded = json.writeValueAsString(examples);
    check(encoded.length() <= 262144);
    if (db.sql("select count(*) from forge.apis where id=?")
            .param(api)
            .query(Integer.class)
            .single()
        == 0) throw new ResponseStatusException(NOT_FOUND);
    UUID id =
        db.sql(
                "insert into forge.versions(tenant_id,api_id,major,upstream,spec,operations,examples) values(forge.tenant(),?,?,?,?,?::jsonb,?::jsonb) on conflict do nothing returning id")
            .params(
                api,
                body.major(),
                body.upstream(),
                body.specification(),
                json.writeValueAsString(operations),
                encoded)
            .query(UUID.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(CONFLICT));
    identity.audit("import", id.toString(), null, "DRAFT");
    return id;
  }

  @PostMapping("/versions/{id}/publish")
  public void publish(@PathVariable UUID tenant, @PathVariable UUID id) {
    transition(tenant, id, State.PUBLISHED);
  }

  @PostMapping("/versions/{id}/state")
  public void transition(
      @PathVariable UUID tenant, @PathVariable UUID id, @RequestBody State state) {
    publisher(tenant);
    State old =
        db.sql("select state from forge.versions where id=? for update")
            .param(id)
            .query(State.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    if (state.ordinal() != old.ordinal() + 1) throw new ResponseStatusException(CONFLICT);
    db.sql(
            "update forge.versions set state=?,deprecated_at=case when state='PUBLISHED' then now() else deprecated_at end,revision=revision+1 where id=?")
        .params(state.name(), id)
        .update();
    db.sql(
            "insert into forge.outbox(tenant_id,version_id,revision,state) select tenant_id,id,revision,state from forge.versions where id=?")
        .param(id)
        .update();
    identity.audit("transition", id.toString(), old.name(), state.name());
  }

  @PutMapping("/versions/{id}/policy")
  public void configure(
      @PathVariable UUID tenant,
      @PathVariable UUID id,
      @RequestBody dev.apiforge.common.Policy policy) {
    publisher(tenant);
    check(supported(policy));
    String previous =
        db.sql(
                "select coalesce(policy::text,'{}') from forge.versions where id=? and state!='RETIRED' for update")
            .param(id)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    if (!policy.ai()
        && db.sql(
                "select exists(select 1 from forge.plans where version_id=? and pricing::jsonb->>'model'='TOKENS')")
            .param(id)
            .query(Boolean.class)
            .single()) throw new ResponseStatusException(CONFLICT);
    String value = json.writeValueAsString(policy);
    db.sql("update forge.versions set policy=?::jsonb,revision=revision+1 where id=?")
        .params(value, id)
        .update();
    db.sql(
            "insert into forge.outbox(tenant_id,version_id,revision,state) select tenant_id,id,revision,state from forge.versions where id=?")
        .param(id)
        .update();
    identity.audit("policy", id.toString(), previous, value);
  }
}
