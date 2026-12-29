package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

import dev.apiforge.common.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Component
class Events implements GlobalFilter, Ordered {
  final BlockingQueue<RequestEvent> pending = new ArrayBlockingQueue<>(32768);
  final LongAdder dropped = new LongAdder();
  final Thread sender;

  Events(JsonMapper json, KafkaTemplate<String, String> kafka) {
    sender =
        Thread.ofPlatform()
            .daemon()
            .name("request-events")
            .start(
                () -> {
                  while (!Thread.currentThread().isInterrupted()) {
                    try {
                      var e = pending.take();
                      kafka
                          .send(
                              RequestEvent.TOPIC,
                              String.valueOf(e.subscription_id()),
                              json.writeValueAsString(e))
                          .join();
                    } catch (InterruptedException e) {
                      Thread.currentThread().interrupt();
                    } catch (RuntimeException e) {
                      dropped.increment();
                    }
                  }
                });
  }

  @jakarta.annotation.PreDestroy
  void stop() {
    sender.interrupt();
  }

  public int getOrder() {
    return -500;
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    long start = System.nanoTime();
    return chain
        .filter(exchange)
        .doOnSuccess(ignored -> record(exchange, start, null))
        .doOnError(error -> record(exchange, start, error))
        .doOnCancel(
            () -> {
              if ((exchange.getAttribute("stream") != null || exchange.getAttribute("grpc") != null)
                  && exchange.getResponse().isCommitted()) record(exchange, start, null);
            });
  }

  private void record(ServerWebExchange exchange, long start, Throwable error) {
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var meta = route.getMetadata();
    var req = exchange.getRequest();
    var resp = exchange.getResponse();
    int status =
        resp.isCommitted()
                && "socket".equals(exchange.getAttribute("stream"))
                && resp.getStatusCode() == null
            ? 101
            : error instanceof ResponseStatusException e
                ? e.getStatusCode().value()
                : error != null && !resp.isCommitted()
                    ? 502
                    : resp.getStatusCode() == null ? 200 : resp.getStatusCode().value();
    Grant grant = exchange.getAttribute("grant");
    boolean billable =
        (Boolean.TRUE.equals(exchange.getAttribute("forwarded"))
                || Boolean.TRUE.equals(exchange.getAttribute("cacheHit")))
            && (status == 101 || status >= 200)
            && status < 500
            && status != 429;
    AiUsage.Counts usage =
        exchange.getAttributeOrDefault("aiUsage", new AiUsage.Counts(0, 0, "off"));
    if (!pending.offer(
        new RequestEvent(
            UUID.randomUUID(),
            req.getHeaders().getFirst("X-Request-ID"),
            System.currentTimeMillis(),
            UUID.fromString(meta.get("tenant").toString()),
            UUID.fromString(meta.get("version").toString()),
            grant == null ? null : grant.subscription(),
            exchange.getAttribute("keyId"),
            req.getMethod().name(),
            meta.get("path").toString(),
            status,
            (System.nanoTime() - start) / 1000000,
            req.getHeaders().getContentLength(),
            resp.getHeaders().getContentLength(),
            billable,
            usage.input(),
            usage.output(),
            usage.status()))) dropped.increment();
  }
}
