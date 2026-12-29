package dev.apiforge.gateway;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.http.*;

class ResponseCacheTest {
  @Test
  void restrictiveFreshness() {
    var h = new HttpHeaders();
    h.setContentLength(40);
    h.setContentType(MediaType.APPLICATION_JSON);
    for (String directive :
        new String[] {
          "no-store", "private", "max-age=10", "public, max-age=0", "public, max-age=12, no-cache"
        }) {
      h.setCacheControl(directive);
      assertEquals(0, ResponseCache.lifetime(h, 30, 100000));
    }
    h.setCacheControl("public, max-age=20");
    h.setDate(95000);
    assertEquals(15, ResponseCache.lifetime(h, 30, 100000));
    h.setVary(
        java.util.List.of(
            "Origin", "Access-Control-Request-Method", "Access-Control-Request-Headers"));
    assertEquals(15, ResponseCache.lifetime(h, 30, 100000));
    h.remove("Vary");
    assertEquals(4, ResponseCache.lifetime(h, 4, 100000));
    assertEquals(0, ResponseCache.lifetime(h, 30, 116000));
    for (String field : new String[] {"Vary", "Age", "Set-Cookie", "Content-Encoding"}) {
      h.set(field, "1");
      assertEquals(0, ResponseCache.lifetime(h, 30, 100000));
      h.remove(field);
    }
    h.setContentLength(65537);
    assertEquals(0, ResponseCache.lifetime(h, 30, 100000));
  }

  final ResponseCache cache = new ResponseCache();
  int sent;

  String call(String key, int revision, String query, HttpMethod method) {
    var policy =
        new dev.apiforge.common.Policy(
            200,
            1000,
            10,
            "",
            java.util.List.of(),
            java.util.List.of(),
            null,
            0,
            10,
            false,
            0,
            false,
            java.util.List.of());
    var route =
        org.springframework.cloud.gateway.route.Route.async()
            .id("test")
            .uri("https://example.org")
            .predicate(e -> true)
            .metadata("policy", policy)
            .metadata("tenant", "a")
            .metadata("version", "v")
            .metadata("revision", revision)
            .metadata("major", 1)
            .build();
    var ex =
        org.springframework.mock.web.server.MockServerWebExchange.from(
            org.springframework.mock.http.server.reactive.MockServerHttpRequest.method(
                    method, "https://a.localhost/pets?q=" + query)
                .build());
    ex.getAttributes()
        .put(
            org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR,
            route);
    ex.getAttributes().put("keyId", key);
    cache
        .filter(
            ex,
            e -> {
              sent++;
              var r = e.getResponse();
              r.getHeaders().setContentType(MediaType.APPLICATION_JSON);
              r.getHeaders().setContentLength(2);
              r.getHeaders().setCacheControl("public, max-age=15");
              return r.writeWith(
                  reactor.core.publisher.Mono.just(r.bufferFactory().wrap("{}".getBytes())));
            })
        .block();
    assertEquals("{}", ex.getResponse().getBodyAsString().block());
    return ex.getResponse().getHeaders().getFirst("X-Forge-Cache");
  }

  @Test
  void perKeyAndRevisionWithWriteInvalidation() {
    assertEquals("MISS", call("alice", 1, "a", HttpMethod.GET));
    assertEquals("HIT", call("alice", 1, "a", HttpMethod.GET));
    assertEquals(1, sent);
    assertEquals("MISS", call("bob", 1, "a", HttpMethod.GET));
    assertEquals("MISS", call("alice", 2, "a", HttpMethod.GET));
    assertEquals("MISS", call("alice", 2, "b", HttpMethod.GET));
    call("bob", 2, "b", HttpMethod.POST);
    assertEquals("MISS", call("alice", 2, "b", HttpMethod.GET));
  }
}
