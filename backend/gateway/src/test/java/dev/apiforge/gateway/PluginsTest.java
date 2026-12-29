package dev.apiforge.gateway;

import static org.junit.jupiter.api.Assertions.*;

import dev.apiforge.common.GatewayPlugin;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PluginsTest {
  @Test
  void settingsFailClosed() {
    assertTrue(GatewayPlugin.allowed("").isEmpty());
    assertThrows(IllegalArgumentException.class, () -> new Plugins("trace-tag,trace-tag"));
    assertThrows(IllegalArgumentException.class, () -> new Plugins("example.Plugin"));
    assertThrows(IllegalStateException.class, () -> new Plugins("unknown"));
    assertDoesNotThrow(() -> new Plugins("trace-tag, require-idempotency"));
  }

  @Test
  void tagsAndDecisionsAreConstrained() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new GatewayPlugin.Decision(0, Map.of("a", "x\r\nCookie: test"), Map.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> new GatewayPlugin.Decision(0, Map.of(), Map.of("bad:name", "test")));
    assertThrows(IllegalArgumentException.class, () -> GatewayPlugin.Decision.reject(200));
  }
}
