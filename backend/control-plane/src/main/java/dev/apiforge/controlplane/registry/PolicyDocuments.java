package dev.apiforge.controlplane.registry;

import static org.springframework.http.HttpStatus.*;

import dev.apiforge.common.Policy;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/v1/tenants/{tenant}/versions/{id}/configuration")
@ConditionalOnProperty(name = "forge.config.enabled", havingValue = "true")
@Transactional
public class PolicyDocuments {
  private final Registry registry;
  private final JdbcClient db;
  private final JsonMapper json;

  PolicyDocuments(Registry registry, JdbcClient db, JsonMapper json) {
    this.registry = registry;
    this.db = db;
    this.json = json;
  }

  record Document(String format, UUID version, String revision, Policy policy) {}

  record Change(String field, JsonNode before, JsonNode after) {}

  private Document current(UUID tenant, UUID id, boolean lock) {
    registry.publisher(tenant);
    return db.sql(
            "select revision,policy::text from forge.versions where id=? and state!='RETIRED'"
                + (lock ? " for update" : ""))
        .param(id)
        .query(
            (row, n) ->
                new Document(
                    "apiforge.policy/v1",
                    id,
                    row.getString(1),
                    row.getString(2) == null
                        ? Policy.DEFAULT
                        : json.readValue(row.getString(2), Policy.class)))
        .optional()
        .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
  }

  @GetMapping
  public Document export(@PathVariable UUID tenant, @PathVariable UUID id) {
    return current(tenant, id, false);
  }

  @PostMapping("/preview")
  public List<Change> preview(
      @PathVariable UUID tenant, @PathVariable UUID id, @RequestBody JsonNode desired) {
    return compare(tenant, id, desired, false);
  }

  @PutMapping
  public List<Change> apply(
      @PathVariable UUID tenant, @PathVariable UUID id, @RequestBody JsonNode desired) {
    return compare(tenant, id, desired, true);
  }

  private List<Change> compare(UUID tenant, UUID id, JsonNode desired, boolean apply) {
    var live = current(tenant, id, apply);
    Document next;
    try {
      next = json.treeToValue(desired, Document.class);
    } catch (RuntimeException invalid) {
      throw new ResponseStatusException(BAD_REQUEST);
    }
    Registry.check(
        next != null
            && live.format.equals(next.format)
            && id.equals(next.version)
            && next.policy != null
            && registry.supported(next.policy)
            && desired.equals(json.valueToTree(next)));
    if (!live.revision.equals(next.revision)) throw new ResponseStatusException(CONFLICT);
    JsonNode before = json.valueToTree(live.policy);
    JsonNode after = desired.get("policy");
    var changes = new ArrayList<Change>();
    for (String field : before.propertyNames()) {
      if (!Objects.equals(before.get(field), after.get(field)))
        changes.add(new Change(field, before.get(field), after.get(field)));
    }
    if (apply && !changes.isEmpty()) registry.configure(tenant, id, next.policy);
    return changes;
  }
}
