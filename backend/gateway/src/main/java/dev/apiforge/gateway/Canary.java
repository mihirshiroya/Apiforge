package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.*;

import dev.apiforge.common.Policy;
import java.net.URI;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(name = "forge.canary.enabled", havingValue = "true")
class Canary implements GlobalFilter, Ordered {
  public int getOrder() {
    return 10001;
  }

  static URI target(URI original, Policy p, int bucket) {
    if (p == null
        || p.weight() <= bucket
        || !p.valid()
        || "mock.apiforge.test".equals(original.getHost())) return original;
    return URI.create(
        p.canary()
            + original.getRawPath()
            + (original.getRawQuery() == null ? "" : "?" + original.getRawQuery()));
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    URI url = exchange.getRequiredAttribute(GATEWAY_REQUEST_URL_ATTR);
    exchange
        .getAttributes()
        .put(
            GATEWAY_REQUEST_URL_ATTR,
            target(
                url,
                (Policy) route.getMetadata().get("policy"),
                ThreadLocalRandom.current().nextInt(100)));
    return chain.filter(exchange);
  }
}
