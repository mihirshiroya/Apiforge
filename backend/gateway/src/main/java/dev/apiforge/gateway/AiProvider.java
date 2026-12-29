package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.*;

import dev.apiforge.common.Policy;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

@Component
@ConditionalOnProperty(name = "forge.ai.enabled", havingValue = "true")
class AiProvider implements GlobalFilter, Ordered {
  final String version, endpoint, token;

  AiProvider(
      @Value("${forge.ai.version:}") String version,
      @Value("${forge.ai.endpoint:}") String endpoint,
      @Value("${forge.ai.token:}") String token) {
    this.version = version;
    this.endpoint = endpoint;
    this.token = token;
  }

  public int getOrder() {
    return 10002;
  }

  boolean matches(Object id, URI target, HttpMethod method) {
    return !token.isBlank()
        && !version.isBlank()
        && version.equals(id)
        && method == HttpMethod.POST
        && "https".equals(target.getScheme())
        && endpoint.equals(target.toString());
  }

  public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
    Route route = ex.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    URI target = ex.getRequiredAttribute(GATEWAY_REQUEST_URL_ATTR);
    if (((Policy) route.getMetadata().get("policy")).ai()
        && matches(route.getMetadata().get("version"), target, ex.getRequest().getMethod())) {
      return chain.filter(ex.mutate().request(r -> r.headers(h -> h.setBearerAuth(token))).build());
    }
    return chain.filter(ex);
  }
}
