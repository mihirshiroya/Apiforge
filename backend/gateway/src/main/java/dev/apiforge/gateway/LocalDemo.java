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
    exchange.getAttributes().put("forwarded", true);
    if (exchange.getRequest().getPath().value().equals("/pets/fault"))
      return Mono.error(
          new org.springframework.web.server.ResponseStatusException(
              org.springframework.http.HttpStatus.BAD_GATEWAY));
    var response = exchange.getResponse();
    response.getHeaders().set("X-API-Version", "v" + route.getMetadata().get("major"));
    response.getHeaders().setContentType(MediaType.TEXT_PLAIN);
    byte[] bytes = exchange.getRequest().getPath().value().getBytes(StandardCharsets.UTF_8);
    return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
  }
}
