package dev.apiforge.gateway;

import static org.junit.jupiter.api.Assertions.*;

import dev.apiforge.common.Policy;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

class ProtectionTest {
  @Test
  void faultsAreIsolatedAndRecover() throws Exception {
    var guard = new Protection("", 200);
    var policy = new Policy(100, 1024, 1, "", java.util.List.of(), java.util.List.of());
    for (int i = 0; i < 4; i++) {
      Mono<Void> fault =
          i % 2 == 0
              ? Mono.never()
              : Mono.error(
                  new ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY));
      assertThrows(ResponseStatusException.class, () -> guard.protect("a", policy, fault).block());
    }
    assertEquals("OPEN", guard.state("a"));
    assertEquals(
        503,
        assertThrows(
                ResponseStatusException.class,
                () -> guard.protect("a", policy, Mono.empty()).block())
            .getStatusCode()
            .value());
    guard.protect("b", policy, Mono.empty()).block();
    assertEquals("CLOSED", guard.state("b"));
    Thread.sleep(250);
    guard.protect("a", policy, Mono.empty()).block();
    assertEquals("CLOSED", guard.state("a"));
  }
}
