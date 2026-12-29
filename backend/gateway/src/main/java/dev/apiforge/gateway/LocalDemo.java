package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Local-only fixture. No network socket is opened for the reserved demo host. */
@Component
@ConditionalOnProperty(name = "forge.demo", havingValue = "true")
class LocalDemo implements GlobalFilter, Ordered {
  public int getOrder() {
    return 5000;
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    if (!"mock.apiforge.test".equals(route.getUri().getHost())) {
      return chain.filter(exchange);
    }

    var request = exchange.getRequest();
    var response = exchange.getResponse();
    @SuppressWarnings("unchecked")
    var examples = (java.util.Map<String, String>) route.getMetadata().get("examples");
    String requested = request.getHeaders().getFirst("X-Forge-Example");
    String selected =
        requested != null
            ? requested
            : examples.keySet().stream()
                .filter(k -> k.startsWith("2"))
                .sorted()
                .findFirst()
                .orElse(null);
    if (selected != null && !examples.containsKey(selected))
      return Mono.error(
          new org.springframework.web.server.ResponseStatusException(
              org.springframework.http.HttpStatus.BAD_REQUEST));
    exchange.getAttributes().put("forwarded", true);
    if (exchange.getRequest().getPath().value().equals("/pets/fault"))
      return Mono.error(
          new org.springframework.web.server.ResponseStatusException(
              org.springframework.http.HttpStatus.BAD_GATEWAY));

    response.getHeaders().set("X-API-Version", "v" + route.getMetadata().get("major"));
    if (selected != null) {
      response.beforeCommit(
          () -> {
            response.getHeaders().setCacheControl("private, no-store");
            return Mono.empty();
          });
      var bytes = examples.get(selected).getBytes(StandardCharsets.UTF_8);
      response.setStatusCode(
          org.springframework.http.HttpStatusCode.valueOf(
              Integer.parseInt(selected.substring(0, 3))));
      response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
      response.getHeaders().setContentLength(bytes.length);
      response
          .getHeaders()
          .setCacheControl(
              requested == null
                      && selected.startsWith("200.")
                      && ((dev.apiforge.common.Policy) route.getMetadata().get("policy"))
                              .cacheSeconds()
                          > 0
                  ? "public, max-age=60"
                  : "no-store");
      if (request.getMethod() == org.springframework.http.HttpMethod.HEAD)
        return response.setComplete();
      return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
    }
    response.getHeaders().setContentType(MediaType.TEXT_PLAIN);
    byte[] bytes = exchange.getRequest().getPath().value().getBytes(StandardCharsets.UTF_8);
    return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
  }
}
