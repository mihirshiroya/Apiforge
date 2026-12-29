package dev.apiforge.gateway;

import org.springframework.cloud.gateway.filter.*;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
class UpstreamMarker implements GlobalFilter, Ordered {
  public int getOrder() {
    return Integer.MAX_VALUE - 2;
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    exchange.getAttributes().put("forwarded", true);
    return chain.filter(exchange);
  }
}
