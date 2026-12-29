package example;

import dev.apiforge.common.GatewayPlugin;
import java.util.Map;

/** Example external provider. Install it after trace-tag. */
public final class ExamplePlugin implements GatewayPlugin {
  public String id() {
    return "verify-trace";
  }

  public Decision apply(Request request) {
    if (!request.requestId().equals(request.tags().get("trace"))) return Decision.reject(403);
    return new Decision(0, Map.of("verified", "yes"), Map.of("result", "verified"));
  }
}
