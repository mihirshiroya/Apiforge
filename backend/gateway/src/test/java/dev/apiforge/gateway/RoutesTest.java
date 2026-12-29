package dev.apiforge.gateway;

import static org.junit.jupiter.api.Assertions.*;

import dev.apiforge.common.*;
import java.net.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class RoutesTest {
  @Test
  void rejectsLocalAndReservedDestinations() throws Exception {
    for (String host :
        List.of(
            "localhost",
            "127.0.0.1",
            "127.1",
            "10.1.2.3",
            "169.254.169.254",
            "192.168.0.1",
            "100.64.0.2",
            "172.18.1.1",
            "[::1]",
            "[::ffff:127.0.0.1]",
            "2130706433",
            "168.63.129.16")) {
      assertFalse(Addresses.safe(URI.create("http://" + host)), host);
    }
    assertFalse(Addresses.allowed(InetAddress.getLoopbackAddress()));
    assertTrue(Addresses.allowed(InetAddress.getByName("8.8.8.8")));
  }

  @Test
  void routeIsScoped() {
    UUID tenant = UUID.randomUUID();
    var snapshot =
        new Snapshot(
            tenant,
            UUID.randomUUID(),
            "pets",
            1,
            "https://example.org",
            List.of("GET /pets/{id}"),
            "PUBLISHED",
            1,
            null,
            null,
            null);
    var route = Routes.routes(snapshot).getFirst();
    assertEquals(tenant.toString(), route.getMetadata().get("tenant"));
    assertEquals(3, route.getPredicates().size());
    assertTrue(route.getPredicates().getLast().getArgs().containsValue("/pets/v1/pets/{id}"));
  }
}
