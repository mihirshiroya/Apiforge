package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

import dev.apiforge.common.Policy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;

@Component
class Streams implements GlobalFilter, Ordered {
  @Value("${forge.streams.enabled:false}")
  boolean enabled;

  public int getOrder() {
    return -95;
  }

  public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
    if (ex.getAttribute("grpc") != null) {
      Route route = ex.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
      if (!((Policy) route.getMetadata().get("policy")).grpc()
          || "mock.apiforge.test".equals(route.getUri().getHost()))
        return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
      return chain.filter(ex);
    }
    var req = ex.getRequest();
    var headers = req.getHeaders();
    boolean upgrade = headers.getUpgrade() != null;
    boolean events =
        headers.getAccept().stream()
            .anyMatch(
                t ->
                    MediaType.TEXT_EVENT_STREAM.equalsTypeAndSubtype(t) && t.getQualityValue() > 0);
    if (!upgrade && !events) return chain.filter(ex);
    Route route = ex.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    Policy policy = (Policy) route.getMetadata().get("policy");
    if (!enabled
        || policy.streamSeconds() == 0
        || !HttpMethod.GET.equals(req.getMethod())
        || (upgrade && !"websocket".equalsIgnoreCase(headers.getUpgrade())))
      return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
    ex.getAttributes().put("stream", upgrade ? "socket" : "events");
    if (!upgrade)
      ex.getResponse()
          .beforeCommit(
              () -> {
                var response = ex.getResponse().getHeaders();
                response.setCacheControl("no-store");
                response.set("X-Accel-Buffering", "no");
                return Mono.empty();
              });
    return chain.filter(ex);
  }
}

// Hold a concurrency permit until the response writer has drained or the client disconnects.
@Component
class StreamLifetime implements GlobalFilter, Ordered {
  private final Protection protection;

  StreamLifetime(Protection protection) {
    this.protection = protection;
  }

  public int getOrder() {
    return -4;
  }

  public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
    if (ex.getAttribute("stream") == null) return chain.filter(ex);
    Route route = ex.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var meta = route.getMetadata();
    var p = (Policy) meta.get("policy");
    return protection.guarded(
        meta.get("version").toString(),
        p,
        Mono.defer(() -> chain.filter(ex))
            .timeout(
                java.time.Duration.ofSeconds(p.streamSeconds()),
                Mono.defer(
                    () ->
                        ex.getResponse().isCommitted()
                            ? Mono.empty()
                            : Mono.error(new java.util.concurrent.TimeoutException()))));
  }
}
