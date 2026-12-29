package dev.apiforge.common;

import java.util.*;

/**
 * Operator-installed, thread-safe provider discovered through ServiceLoader. Each instance is
 * shared across tenants. Do not retain request data.
 */
public interface GatewayPlugin {
  String id();

  Decision apply(Request request);

  record Request(
      UUID tenant,
      UUID version,
      String method,
      String route,
      String requestId,
      String contentType,
      String idempotencyKey,
      Map<String, String> tags) {
    public Request {
      tags = Map.copyOf(tags);
    }
  }

  /** Zero continues the chain. Tags become X-Forge-Plugin-* headers. */
  record Decision(int rejection, Map<String, String> upstream, Map<String, String> response) {
    public Decision {
      if (!Set.of(0, 400, 403, 409, 429, 503).contains(rejection))
        throw new IllegalArgumentException("Invalid rejection");
      upstream = checked(upstream);
      response = checked(response);
    }

    private static Map<String, String> checked(Map<String, String> tags) {
      if (tags.size() > 8
          || tags.entrySet().stream()
              .anyMatch(e -> !validId(e.getKey()) || !e.getValue().matches("[ -~]{1,128}")))
        throw new IllegalArgumentException("Invalid plugin tag");
      return Map.copyOf(tags);
    }

    public static Decision allow() {
      return new Decision(0, Map.of(), Map.of());
    }

    public static Decision reject(int status) {
      return new Decision(status, Map.of(), Map.of());
    }
  }

  static boolean validId(String id) {
    return id != null && id.matches("[a-z][a-z0-9-]{0,47}");
  }

  static List<String> allowed(String value) {
    if (value.isBlank()) return List.of();
    var ids = Arrays.stream(value.split(",", -1)).map(String::trim).toList();
    if (ids.stream().anyMatch(id -> !validId(id)) || new HashSet<>(ids).size() != ids.size())
      throw new IllegalArgumentException("Invalid or duplicate gateway plugin ID");
    return ids;
  }
}
