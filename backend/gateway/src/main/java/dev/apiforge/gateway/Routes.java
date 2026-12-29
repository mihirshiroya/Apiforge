package dev.apiforge.gateway;

import static dev.apiforge.common.Snapshot.*;

import dev.apiforge.common.*;
import java.net.*;
import java.util.*;
import org.springframework.cloud.gateway.event.RefreshRoutesEvent;
import org.springframework.cloud.gateway.filter.FilterDefinition;
import org.springframework.cloud.gateway.handler.predicate.PredicateDefinition;
import org.springframework.cloud.gateway.route.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import reactor.core.publisher.*;
import tools.jackson.databind.json.JsonMapper;

@Component
@EnableScheduling
public class Routes implements RouteDefinitionRepository {
  private volatile List<RouteDefinition> active = List.of();
  private Map<Object, Object> previous = Map.of();
  private final StringRedisTemplate redis;
  private final ApplicationEventPublisher publisher;
  private final JsonMapper json;

  Routes(StringRedisTemplate redis, ApplicationEventPublisher publisher, JsonMapper json) {
    this.redis = redis;
    this.publisher = publisher;
    this.json = json;
  }

  @KafkaListener(topics = TOPIC, groupId = "forge-${random.uuid}")
  void change(String ignored) {
    refresh();
  }

  @Scheduled(fixedDelay = 3000)
  synchronized void refresh() {
    var current = redis.opsForHash().entries(HASH);
    if (previous.equals(current)) return;
    List<RouteDefinition> next = new ArrayList<>();
    for (Object value : current.values())
      next.addAll(routes(json.readValue(value.toString(), Snapshot.class)));
    active = List.copyOf(next);
    publisher.publishEvent(new RefreshRoutesEvent(this));
    previous = current;
  }

  static List<RouteDefinition> routes(Snapshot s) {
    URI upstream = URI.create(s.upstream());
    if (!Addresses.safe(upstream) || !Set.of("PUBLISHED", "DEPRECATED").contains(s.state()))
      return List.of();
    List<RouteDefinition> result = new ArrayList<>();
    for (String operation : s.operations()) {
      String[] pair = operation.split(" ", 2);
      String path = pair[1];
      if (!path.matches("/[a-zA-Z0-9._~/{}/-]*") || path.contains("..")) continue;
      RouteDefinition route = new RouteDefinition();
      route.setId(s.id() + "-" + result.size());
      route.setUri(upstream);
      route.setMetadata(
          Map.of(
              "path",
              s.prefix() + path,
              "method",
              pair[0],
              "policy",
              s.policy(),
              "major",
              s.major(),
              "tenant",
              s.tenant().toString(),
              "version",
              s.id().toString(),
              "examples",
              s.examples().getOrDefault(operation, Map.of()),
              "deprecated",
              s.deprecated() != null,
              "revision",
              s.revision()));
      route.setPredicates(
          List.of(
              new PredicateDefinition("Host=" + s.tenant() + ".localhost"),
              new PredicateDefinition("Method=" + pair[0]),
              new PredicateDefinition("Path=" + s.prefix() + path)));
      var filters = new ArrayList<FilterDefinition>();
      if (!"mock.apiforge.test".equals(upstream.getHost()))
        filters.add(new FilterDefinition("RemoveRequestHeader=X-Forge-Example"));
      for (String header :
          List.of(
              "Authorization",
              "Cookie",
              "X-API-Key",
              "Forwarded",
              "X-Forwarded-For",
              "Proxy-Authorization"))
        filters.add(new FilterDefinition("RemoveRequestHeader=" + header));
      if (s.deprecated() != null && s.state().equals("DEPRECATED")) {
        filters.add(new FilterDefinition("SetResponseHeader=Deprecation,@" + s.deprecated()));
        var sunset = new FilterDefinition();
        sunset.setName("SetResponseHeader");
        sunset.setArgs(
            Map.of(
                "name",
                "Sunset",
                "value",
                java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(
                    java.time.Instant.ofEpochSecond(s.deprecated() + 7776000)
                        .atZone(java.time.ZoneOffset.UTC))));
        filters.add(sunset);
      }
      filters.add(new FilterDefinition("StripPrefix=2"));
      String prefix = upstream.getPath();
      if (prefix != null && prefix.length() > 1)
        filters.add(new FilterDefinition("PrefixPath=" + prefix));
      filters.add(new FilterDefinition("RemoveResponseHeader=Set-Cookie"));
      filters.add(new FilterDefinition("SetResponseHeader=X-API-Version, v" + s.major()));
      route.setFilters(filters);
      result.add(route);
    }
    return result;
  }

  public Flux<RouteDefinition> getRouteDefinitions() {
    return Flux.defer(() -> Flux.fromIterable(active));
  }

  public Mono<Void> save(Mono<RouteDefinition> route) {
    return Mono.error(new UnsupportedOperationException());
  }

  public Mono<Void> delete(Mono<String> id) {
    return Mono.error(new UnsupportedOperationException());
  }

  org.springframework.web.cors.CorsConfiguration cors(
      org.springframework.web.server.ServerWebExchange exchange) {
    var req = exchange.getRequest();
    var host = req.getHeaders().getHost();
    if (host == null) return null;
    var method = req.getHeaders().getAccessControlRequestMethod();
    String verb = (method == null ? req.getMethod() : method).name();
    for (var route : active) {
      var m = route.getMetadata();
      if (!verb.equals(m.get("method"))
          || !host.getHostString().equals(m.get("tenant") + ".localhost")) continue;
      if (!org.springframework.web.util.pattern.PathPatternParser.defaultInstance
          .parse(m.get("path").toString())
          .matches(req.getPath())) continue;
      Policy policy = (Policy) m.get("policy");
      var c = new org.springframework.web.cors.CorsConfiguration();
      if (!policy.origin().isBlank()) c.addAllowedOrigin(policy.origin());
      c.addAllowedMethod(verb);
      c.setAllowedHeaders(
          List.of(
              "X-API-Key",
              "Authorization",
              "X-Forge-Example",
              "Content-Type",
              "Accept",
              "Last-Event-ID",
              "Idempotency-Key"));
      return c;
    }
    return null;
  }
}
