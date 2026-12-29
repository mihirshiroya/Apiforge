package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR;

import com.github.benmanes.caffeine.cache.*;
import dev.apiforge.common.Policy;
import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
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

@Component
@ConditionalOnProperty(name = "forge.cache.enabled", havingValue = "true")
class ResponseCache implements GlobalFilter, Ordered {
  static final int MAX = 65536;
  static final Pattern PUBLIC = Pattern.compile("(?i)public,\\s*max-age=([0-9]{1,9})");

  record Key(
      Object tenant,
      Object version,
      Object revision,
      Object key,
      String uri,
      String variant,
      UUID generation) {}

  record Entry(byte[] bytes, MediaType type, long created, int ttl) {}

  final Cache<Key, Entry> responses =
      Caffeine.newBuilder()
          .maximumWeight(16777216)
          .weigher(
              (Key k, Entry v) ->
                  512 + v.bytes.length + 2 * k.uri.length() + 2 * k.variant.length())
          .expireAfterWrite(Duration.ofMinutes(5))
          .build();
  final Cache<Object, UUID> generations = Caffeine.newBuilder().maximumSize(10000).build();

  // Wrap Netty's response writer, after perimeter checks, authentication and quota.
  public int getOrder() {
    return -2;
  }

  static String variant(HttpHeaders headers) {
    var value = new StringBuilder();
    headers.forEach(
        (name, values) -> {
          if (Set.of("authorization", "x-api-key", "x-request-id")
              .contains(name.toLowerCase(Locale.ROOT))) return;
          value.append(name.length()).append(":").append(name).append(values.size()).append(":");
          for (String item : values) value.append(item.length()).append(":").append(item);
        });
    return Protection.sha(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }

  static int lifetime(HttpHeaders h, int limit, long now) {
    if (h.getContentLength() < 1
        || h.getContentLength() > MAX
        || h.getContentType() == null
        || !MediaType.APPLICATION_JSON.includes(h.getContentType())) return 0;
    for (String name :
        List.of(
            "Set-Cookie",
            "Content-Encoding",
            "Content-Range",
            "Age",
            "Pragma",
            "Content-Disposition")) if (h.containsHeader(name)) return 0;
    // Spring adds these Vary fields before the route runs. The request variant includes them.
    for (String field : h.getVary())
      if (!Set.of("origin", "access-control-request-method", "access-control-request-headers")
          .contains(field.toLowerCase(Locale.ROOT))) return 0;
    var match = PUBLIC.matcher(Objects.toString(h.getCacheControl(), ""));
    if (!match.matches()) return 0;
    long age = h.getDate() < 0 ? 0 : Math.max(0, (now - h.getDate() + 999) / 1000);
    return (int) Math.max(0, Math.min(limit, Integer.parseInt(match.group(1)) - age));
  }

  public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
    if (ex.getAttribute("stream") != null) return chain.filter(ex);
    Route route = ex.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var m = route.getMetadata();
    Policy policy = (Policy) m.get("policy");
    var request = ex.getRequest();
    var h = request.getHeaders();
    var response = ex.getResponse();
    var out = response.getHeaders();
    Object version = m.get("version");
    if (policy.cacheSeconds() == 0
        || policy.weight() > 0
        || Boolean.TRUE.equals(m.get("deprecated"))) return chain.filter(ex);
    if (request.getMethod() != HttpMethod.GET) {
      if (request.getMethod() != HttpMethod.HEAD && request.getMethod() != HttpMethod.OPTIONS) {
        generations.invalidate(version);
        return chain.filter(ex).doFinally(signal -> generations.invalidate(version));
      }
      return chain.filter(ex);
    }
    out.set("X-Forge-Cache", "BYPASS");
    if (h.getContentLength() > 0
        || h.headerNames().stream()
            .map(s -> s.toLowerCase(Locale.ROOT))
            .anyMatch(
                n ->
                    n.startsWith("if-")
                        || Set.of(
                                "cookie",
                                "range",
                                "cache-control",
                                "pragma",
                                "transfer-encoding",
                                "x-forge-example")
                            .contains(n))) return chain.filter(ex);
    var key =
        new Key(
            m.get("tenant"),
            version,
            m.get("revision"),
            ex.getRequiredAttribute("keyId"),
            request.getURI().toString(),
            variant(h),
            generations.get(version, k -> UUID.randomUUID()));
    var entry = responses.getIfPresent(key);
    long now = System.nanoTime();
    if (entry != null && now - entry.created < entry.ttl * 1000000000L) {
      ex.getAttributes().put("cacheHit", true);
      out.set("X-Forge-Cache", "HIT");
      out.set("Age", Long.toString((now - entry.created) / 1000000000L));
      out.set("X-API-Version", "v" + m.get("major"));
      out.setCacheControl("private, no-store");
      out.setContentType(entry.type);
      out.setContentLength(entry.bytes.length);
      return response.writeWith(Mono.just(response.bufferFactory().wrap(entry.bytes)));
    }
    out.set("X-Forge-Cache", "MISS");
    var wrapped =
        new ServerHttpResponseDecorator(response) {
          @Override
          public Mono<Void> writeWith(Publisher<? extends DataBuffer> body) {
            int ttl;
            try {
              ttl = lifetime(out, policy.cacheSeconds(), System.currentTimeMillis());
            } catch (IllegalArgumentException invalid) {
              ttl = 0;
            }
            if (ttl <= 0 || getStatusCode() != null && !HttpStatus.OK.equals(getStatusCode()))
              return super.writeWith(body);
            int seconds = ttl;
            long length = out.getContentLength();
            var type = out.getContentType();
            var copy = new ByteArrayOutputStream();
            boolean[] overflow = {false};
            out.setCacheControl("private, no-store");
            return super.writeWith(
                    Flux.from(body)
                        .doOnNext(
                            buffer -> {
                              int size = buffer.readableByteCount();
                              if (size + copy.size() > length) {
                                overflow[0] = true;
                                return;
                              }
                              var bytes = new byte[size];
                              buffer.toByteBuffer(
                                  buffer.readPosition(), java.nio.ByteBuffer.wrap(bytes), 0, size);
                              copy.writeBytes(bytes);
                            }))
                .doOnSuccess(
                    done -> {
                      if (!overflow[0] && copy.size() == length)
                        responses.put(key, new Entry(copy.toByteArray(), type, now, seconds));
                    });
          }
        };
    return chain.filter(ex.mutate().response(wrapped).build());
  }
}
