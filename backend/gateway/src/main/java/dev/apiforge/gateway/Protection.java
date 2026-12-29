package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;
import static org.springframework.http.HttpStatus.*;

import com.github.benmanes.caffeine.cache.*;
import dev.apiforge.common.Grant;
import dev.apiforge.common.Policy;
import io.github.resilience4j.bulkhead.*;
import io.github.resilience4j.circuitbreaker.*;
import io.github.resilience4j.reactor.bulkhead.operator.BulkheadOperator;
import io.github.resilience4j.reactor.circuitbreaker.operator.CircuitBreakerOperator;
import java.net.ConnectException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.*;
import org.springframework.http.server.reactive.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.*;
import reactor.util.retry.Retry;

@Component
class Protection implements GlobalFilter, Ordered {
  record Guard(CircuitBreaker breaker, Bulkhead bulkhead, int size) {}

  private final Cache<String, Guard> guards =
      Caffeine.newBuilder().expireAfterAccess(Duration.ofHours(1)).maximumSize(50000).build();
  private final String signingKey;
  private final int cooldown;

  Protection(
      @Value("${forge.signing-key:}") String signingKey,
      @Value("${forge.cooldown-ms:15000}") int cooldown) {
    this.signingKey = signingKey;
    this.cooldown = cooldown;
  }

  public int getOrder() {
    return 4000;
  }

  Guard guard(String id, int max) {
    return guards
        .asMap()
        .compute(
            id,
            (name, old) -> {
              if (old != null && old.size == max) return old;
              var config =
                  CircuitBreakerConfig.custom()
                      .minimumNumberOfCalls(4)
                      .slidingWindowSize(8)
                      .failureRateThreshold(50)
                      .waitDurationInOpenState(Duration.ofMillis(cooldown))
                      .permittedNumberOfCallsInHalfOpenState(1)
                      .build();
              return new Guard(
                  CircuitBreaker.of(name, config),
                  Bulkhead.of(
                      name,
                      BulkheadConfig.custom()
                          .maxConcurrentCalls(max)
                          .maxWaitDuration(Duration.ZERO)
                          .build()),
                  max);
            });
  }

  String state(String id) {
    var guard = guards.getIfPresent(id);
    return guard == null ? "CLOSED" : guard.breaker.getState().name();
  }

  Mono<Void> protect(String id, Policy p, Mono<Void> call) {
    return guarded(id, p, call.timeout(Duration.ofMillis(p.timeoutMs())));
  }

  Mono<Void> guarded(String id, Policy p, Mono<Void> call) {
    var guard = guard(id, p.concurrency());
    return call.transformDeferred(CircuitBreakerOperator.of(guard.breaker))
        .transformDeferred(BulkheadOperator.of(guard.bulkhead))
        .onErrorMap(TimeoutException.class, e -> new ResponseStatusException(GATEWAY_TIMEOUT))
        .onErrorMap(
            e -> e instanceof CallNotPermittedException || e instanceof BulkheadFullException,
            e -> new ResponseStatusException(SERVICE_UNAVAILABLE));
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    Policy policy = (Policy) route.getMetadata().get("policy");
    String version = route.getMetadata().get("version").toString();
    var req = exchange.getRequest();
    if (req.getHeaders().getContentLength() > policy.maxBytes())
      return Mono.error(new ResponseStatusException(PAYLOAD_TOO_LARGE));
    boolean grpc = exchange.getAttribute("grpc") != null;
    Mono<byte[]> payload =
        grpc
            ? Mono.just(new byte[0])
            : DataBufferUtils.join(req.getBody(), policy.maxBytes())
                .map(
                    buffer -> {
                      try {
                        byte[] bytes = new byte[buffer.readableByteCount()];
                        buffer.read(bytes);
                        return bytes;
                      } finally {
                        DataBufferUtils.release(buffer);
                      }
                    })
                .defaultIfEmpty(new byte[0])
                .onErrorMap(
                    DataBufferLimitException.class,
                    e -> new ResponseStatusException(PAYLOAD_TOO_LARGE));
    return payload.flatMap(
        body -> {
          String time = Instant.now().toString();
          String path =
              req.getURI().getRawPath()
                  + (req.getURI().getRawQuery() == null ? "" : "?" + req.getURI().getRawQuery());
          String text =
              String.join(
                  "\n",
                  version,
                  req.getMethod().name(),
                  path,
                  time,
                  req.getHeaders().getFirst("X-Request-ID"),
                  grpc ? "STREAMING" : sha(body));
          String secret = signingKey;
          if (secret.length() < 32 && !"mock.apiforge.test".equals(route.getUri().getHost()))
            return Mono.error(new ResponseStatusException(SERVICE_UNAVAILABLE));
          var signed =
              req.mutate()
                  .headers(
                      h -> {
                        h.set("X-Forge-Time", time);
                        h.set("X-Forge-Version", version);
                        h.remove("X-Forge-Signature");
                        if (secret.length() >= 32)
                          h.set("X-Forge-Signature", Grant.digest(text, secret));
                      })
                  .build();
          var replay =
              new ServerHttpRequestDecorator(signed) {
                public Flux<DataBuffer> getBody() {
                  return body.length == 0
                      ? Flux.empty()
                      : Flux.defer(
                          () -> Flux.just(exchange.getResponse().bufferFactory().wrap(body)));
                }
              };
          Mono<Void> call =
              Mono.defer(
                  () -> chain.filter(exchange.mutate().request(grpc ? signed : replay).build()));
          if (exchange.getAttribute("stream") != null) return call;
          if (Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod().name()))
            call =
                call.retryWhen(
                    Retry.max(1)
                        .filter(
                            e ->
                                e instanceof ConnectException
                                    && !exchange.getResponse().isCommitted()));
          return protect(
              version,
              policy,
              call.then(
                  Mono.defer(
                      () -> {
                        var type = exchange.getResponse().getHeaders().getContentType();
                        if (type != null
                            && org.springframework.http.MediaType.TEXT_EVENT_STREAM
                                .equalsTypeAndSubtype(type))
                          return Mono.error(new ResponseStatusException(NOT_ACCEPTABLE));
                        var status = exchange.getResponse().getStatusCode();
                        return status != null && status.is5xxServerError()
                            ? Mono.error(new ResponseStatusException(status))
                            : Mono.empty();
                      })));
        });
  }

  static String sha(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
