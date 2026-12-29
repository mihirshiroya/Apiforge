package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

import dev.apiforge.common.Policy;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import org.reactivestreams.Publisher;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.*;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "forge.ai.enabled", havingValue = "true")
class AiUsage implements GlobalFilter, Ordered {
  static final int MAX = 1048576;

  record Counts(long input, long output, String status) {}

  static final Counts MISSING = new Counts(0, 0, "unavailable");
  private final JsonMapper mapper;

  AiUsage(JsonMapper mapper) {
    this.mapper = mapper;
  }

  static long tokens(JsonNode n) {
    return n != null && n.isIntegralNumber() && n.canConvertToInt() ? n.asLong() : -1;
  }

  Counts read(byte[] bytes) {
    try {
      var usage = mapper.readTree(bytes).path("usage");
      boolean chat = usage.has("prompt_tokens");
      long input = tokens(usage.get(chat ? "prompt_tokens" : "input_tokens"));
      long output = tokens(usage.get(chat ? "completion_tokens" : "output_tokens"));
      if (input < 0
          || output < 0
          || usage.has("total_tokens") && tokens(usage.get("total_tokens")) != input + output)
        return MISSING;
      return new Counts(input, output, "reported");
    } catch (RuntimeException ignored) {
      return MISSING;
    }
  }

  public int getOrder() {
    return -3;
  }

  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    if (exchange.getAttribute("grpc") != null || exchange.getAttribute("stream") != null)
      return chain.filter(exchange);
    Route route = exchange.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    if (!((Policy) route.getMetadata().get("policy")).ai()) return chain.filter(exchange);
    exchange.getAttributes().put("aiUsage", MISSING);
    var wrapped =
        new ServerHttpResponseDecorator(exchange.getResponse()) {
          @Override
          public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
            if (Boolean.TRUE.equals(exchange.getAttribute("cacheHit"))) {
              exchange.getAttributes().put("aiUsage", new Counts(0, 0, "cached"));
              return super.writeWith(body);
            }
            var h = getHeaders();
            if (getStatusCode() != null && !getStatusCode().is2xxSuccessful()
                || h.containsHeader("Content-Encoding")
                || h.getContentLength() > MAX
                || h.getContentType() == null
                || !MediaType.APPLICATION_JSON.includes(h.getContentType()))
              return super.writeWith(body);
            var data = new ByteArrayOutputStream();
            boolean[] overflow = {false};
            return super.writeWith(
                    Flux.from(body)
                        .doOnNext(
                            buffer -> {
                              int length = buffer.readableByteCount();
                              if (overflow[0]) return;
                              if (length > MAX - data.size()) {
                                overflow[0] = true;
                                return;
                              }
                              byte[] bytes = new byte[length];
                              buffer.toByteBuffer(
                                  buffer.readPosition(), ByteBuffer.wrap(bytes), 0, length);
                              data.writeBytes(bytes);
                            }))
                .doOnSuccess(
                    done -> {
                      if (!overflow[0])
                        exchange.getAttributes().put("aiUsage", read(data.toByteArray()));
                    });
          }
        };
    return chain.filter(
        exchange
            .mutate()
            .request(r -> r.headers(h -> h.set("Accept-Encoding", "identity")))
            .response(wrapped)
            .build());
  }
}
