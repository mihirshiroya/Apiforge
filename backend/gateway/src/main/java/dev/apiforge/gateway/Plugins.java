package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import dev.apiforge.common.GatewayPlugin;
import dev.apiforge.common.GatewayPlugin.*;
import dev.apiforge.common.Policy;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Component
class Plugins implements GlobalFilter, Ordered {
  static final String PREFIX = "X-Forge-Plugin-";
  private final Map<String, GatewayPlugin> active;

  Plugins(@Value("${forge.plugins.allowed:}") String configured) {
    var allowed = GatewayPlugin.allowed(configured);
    var available = new HashMap<String, GatewayPlugin>();
    if (!allowed.isEmpty()) {
      for (var provider : ServiceLoader.load(GatewayPlugin.class)) {
        String id = provider.id();
        if (!GatewayPlugin.validId(id) || available.putIfAbsent(id, provider) != null)
          throw new IllegalStateException("Invalid or duplicate gateway plugin ID");
      }
      if (!available.keySet().containsAll(allowed))
        throw new IllegalStateException("Missing gateway plugin provider");
      available.keySet().retainAll(allowed);
    }
    active = Map.copyOf(available);
  }

  public int getOrder() {
    return -92;
  }

  private Decision evaluate(ServerWebExchange ex, Map<String, Object> meta, List<String> ids) {
    var req = ex.getRequest();
    var h = req.getHeaders();
    var upstream = new LinkedHashMap<String, String>();
    var response = new LinkedHashMap<String, String>();
    var keys = h.get("Idempotency-Key");
    for (String id : ids) {
      var context =
          new Request(
              UUID.fromString(meta.get("tenant").toString()),
              UUID.fromString(meta.get("version").toString()),
              req.getMethod().name(),
              meta.get("path").toString(),
              h.getFirst("X-Request-ID"),
              h.getFirst("Content-Type"),
              keys != null && keys.size() == 1 ? keys.getFirst() : null,
              upstream);
      var result = active.get(id).apply(context);
      if (result.rejection() != 0) return result;
      upstream.putAll(result.upstream());
      response.putAll(result.response());
    }
    return new Decision(0, upstream, response);
  }

  public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
    Route route = ex.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var meta = route.getMetadata();
    var policy = (Policy) meta.get("policy");
    var ids = policy.plugins();
    var input =
        ex.getRequest().getHeaders().headerNames().stream()
            .filter(name -> name.regionMatches(true, 0, PREFIX, 0, PREFIX.length()))
            .toList();
    if (ids.isEmpty() && input.isEmpty()) return chain.filter(ex);
    if (!policy.valid() || !active.keySet().containsAll(ids))
      return Mono.error(new ResponseStatusException(SERVICE_UNAVAILABLE));
    return Mono.fromCallable(() -> evaluate(ex, meta, ids))
        .subscribeOn(Schedulers.boundedElastic())
        .timeout(Duration.ofMillis(250))
        .onErrorMap(error -> new ResponseStatusException(SERVICE_UNAVAILABLE))
        .flatMap(
            result -> {
              if (result.rejection() != 0)
                return Mono.error(
                    new ResponseStatusException(HttpStatus.valueOf(result.rejection())));
              ex.getResponse()
                  .beforeCommit(
                      () -> {
                        result
                            .response()
                            .forEach(
                                (key, value) ->
                                    ex.getResponse().getHeaders().set(PREFIX + key, value));
                        return Mono.empty();
                      });
              var next =
                  ex.mutate()
                      .request(
                          req ->
                              req.headers(
                                  h -> {
                                    input.forEach(h::remove);
                                    result
                                        .upstream()
                                        .forEach((key, value) -> h.set(PREFIX + key, value));
                                  }))
                      .build();
              return chain.filter(next);
            });
  }
}
