package dev.apiforge.gateway;

import dev.apiforge.common.GatewayPlugin;
import java.util.*;

public final class Builtins {
  private Builtins() {}

  public static final class Maintenance implements GatewayPlugin {
    public String id() {
      return "maintenance";
    }

    public Decision apply(Request request) {
      return Decision.reject(503);
    }
  }

  public static final class Trace implements GatewayPlugin {
    public String id() {
      return "trace-tag";
    }

    public Decision apply(Request request) {
      var tags = Map.of("trace", request.requestId());
      return new Decision(0, tags, tags);
    }
  }

  public static final class Idempotency implements GatewayPlugin {
    public String id() {
      return "require-idempotency";
    }

    public Decision apply(Request request) {
      if (!Set.of("POST", "PUT", "PATCH").contains(request.method())) return Decision.allow();
      var key = request.idempotencyKey();
      return key != null && key.matches("[A-Za-z0-9._:-]{1,128}")
          ? Decision.allow()
          : Decision.reject(400);
    }
  }
}
