package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;
import static org.springframework.http.HttpStatus.*;

import dev.apiforge.common.Grant;
import java.time.*;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Component
class Authentication implements GlobalFilter, Ordered {
  static final Pattern FORMAT =
      Pattern.compile(
          "apf_(live|test)_([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})_([0-9A-Za-z]{44})");
  final ReactiveStringRedisTemplate redis;
  final com.github.benmanes.caffeine.cache.Cache<String, Grant> recent =
      com.github.benmanes.caffeine.cache.Caffeine.newBuilder()
          .maximumSize(50000)
          .expireAfterWrite(Duration.ofSeconds(4))
          .build();
  final JsonMapper json;
  final String pepper;
  final Bearer bearer;

  @Value("${forge.previous-pepper:}")
  String previous;

  Authentication(
      ReactiveStringRedisTemplate redis,
      JsonMapper json,
      Bearer bearer,
      @Value("${forge.pepper:}") String pepper) {
    this.redis = redis;
    this.json = json;
    this.bearer = bearer;
    this.pepper = pepper;
  }

  public int getOrder() {
    return -100;
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var req = exchange.getRequest();
    var values = req.getHeaders().get("X-API-Key");
    UUID tenant = UUID.fromString(route.getMetadata().get("tenant").toString());
    var authorization = req.getHeaders().get("Authorization");
    if (authorization != null) {
      if (values != null || authorization.size() != 1)
        return Mono.error(new ResponseStatusException(UNAUTHORIZED));
      return bearer
          .authenticate(authorization.getFirst(), tenant)
          .switchIfEmpty(Mono.error(new ResponseStatusException(UNAUTHORIZED)))
          .flatMap(id -> authorize(exchange, chain, tenant, id, "live", null));
    }
    if (values == null || values.size() != 1)
      return Mono.error(new ResponseStatusException(UNAUTHORIZED));
    var match = FORMAT.matcher(values.getFirst());
    if (!match.matches()) return Mono.error(new ResponseStatusException(UNAUTHORIZED));
    return authorize(
        exchange, chain, tenant, UUID.fromString(match.group(2)), match.group(1), match.group(3));
  }

  private Mono<Void> authorize(
      ServerWebExchange exchange,
      GatewayFilterChain chain,
      UUID tenant,
      UUID id,
      String environment,
      String secret) {
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var req = exchange.getRequest();
    return redis
        .opsForValue()
        .get(Grant.key(tenant, id))
        .map(raw -> json.readValue(raw, Grant.class))
        .doOnSuccess(
            g -> {
              if (g == null) recent.invalidate(Grant.key(tenant, id));
              else recent.put(Grant.key(tenant, id), g);
            })
        .onErrorResume(
            error ->
                Mono.justOrEmpty(recent.getIfPresent(Grant.key(tenant, id)))
                    .switchIfEmpty(Mono.error(error)))
        .onErrorMap(e -> new ResponseStatusException(SERVICE_UNAVAILABLE))
        .switchIfEmpty(Mono.error(new ResponseStatusException(UNAUTHORIZED)))
        .flatMap(
            g -> {
              if (!g.tenant().equals(tenant)
                  || !g.environment().equals(environment)
                  || g.expires() <= Instant.now().getEpochSecond()
                  || secret != null
                      && !(g.matches(secret, pepper)
                          || previous.length() >= 32 && g.matches(secret, previous)))
                return Mono.error(new ResponseStatusException(UNAUTHORIZED));
              if (!g.version().toString().equals(route.getMetadata().get("version"))
                  || !Arrays.asList(g.methods().split(",")).contains(req.getMethod().name())
                  || g.environment().equals("test")
                      && !"mock.apiforge.test".equals(route.getUri().getHost()))
                return Mono.error(new ResponseStatusException(FORBIDDEN));
              exchange.getAttributes().put("grant", g);
              exchange.getAttributes().put("keyId", id);
              return redis
                  .opsForValue()
                  .set("used:" + tenant + ":" + id, Instant.now().toString(), Duration.ofDays(30))
                  .onErrorComplete()
                  .then(Mono.defer(() -> chain.filter(exchange)));
            });
  }
}
