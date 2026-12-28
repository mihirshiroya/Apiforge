package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

import dev.apiforge.common.Policy;
import java.util.List;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;

@Component
class Perimeter implements GlobalFilter, Ordered {
  private static final RedisScript<Long> CEILING =
      RedisScript.of(
          "local n=redis.call('incr',KEYS[1]); if n==1 then redis.call('expire',KEYS[1],1) end;return n",
          Long.class);
  final ReactiveStringRedisTemplate redis;

  Perimeter(ReactiveStringRedisTemplate redis) {
    this.redis = redis;
  }

  public int getOrder() {
    return -200;
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var metadata = route.getMetadata();
    Policy policy = (Policy) metadata.get("policy");
    var address = exchange.getRequest().getRemoteAddress();
    String ip = address == null ? "" : address.getAddress().getHostAddress();
    if (policy.deny().contains(ip) || (!policy.allow().isEmpty() && !policy.allow().contains(ip)))
      return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
    var origin = exchange.getRequest().getHeaders().getOrigin();
    if (origin != null && !origin.equals(policy.origin()))
      return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
    return redis
        .execute(CEILING, List.of("ceiling:" + metadata.get("tenant")))
        .single()
        .onErrorReturn(0L)
        .flatMap(
            count -> {
              return redis
                  .opsForValue()
                  .get("ceiling-limit:" + metadata.get("tenant"))
                  .defaultIfEmpty("5000")
                  .onErrorReturn("5000")
                  .flatMap(
                      value -> {
                        if (Integer.parseInt(value) > 0 && count <= Integer.parseInt(value))
                          return chain.filter(exchange);
                        exchange.getResponse().getHeaders().set("Retry-After", "1");
                        return Mono.error(
                            new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS));
                      });
            });
  }
}
