package dev.apiforge.gateway;

import static org.springframework.cloud.gateway.support.ServerWebExchangeUtils.*;
import static org.springframework.http.HttpStatus.*;

import dev.apiforge.common.Policy;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import java.net.URI;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.filter.*;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.*;
import org.springframework.http.*;
import org.springframework.http.server.reactive.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.*;
import reactor.netty.http.HttpProtocol;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.server.*;

// Restore the gateway prefix for normal tenant, operation and subscription routing.
@Component
class RpcPath implements WebFilter, Ordered {
  @Value("${forge.grpc.enabled:false}")
  boolean enabled;

  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE + 2;
  }

  public Mono<Void> filter(ServerWebExchange ex, WebFilterChain chain) {
    var req = ex.getRequest();
    var headers = req.getHeaders();
    var types = headers.get("Content-Type");
    if (types != null && types.size() != 1)
      return Mono.error(new ResponseStatusException(BAD_REQUEST));
    String type = headers.getFirst("Content-Type");
    if (type == null || !type.trim().toLowerCase(Locale.ROOT).startsWith("application/grpc"))
      return chain.filter(ex);
    ex.getAttributes().put("grpc", true);
    if (!enabled) return Mono.error(new ResponseStatusException(FORBIDDEN));
    HttpServerRequest nativeReq = ServerHttpRequestDecorator.getNativeRequest(req);
    String path = req.getURI().getRawPath();
    var selectors = headers.get("x-forge-api");
    if (nativeReq.version().majorVersion() != 2
        || !HttpMethod.POST.equals(req.getMethod())
        || !type.matches("(?i)application/grpc([+][a-z0-9._-]+)?")
        || selectors == null
        || selectors.size() != 1
        || !selectors.getFirst().matches("[a-z][a-z0-9-]{0,62}/v[1-9][0-9]{0,9}")
        || !path.matches("/[A-Za-z_][A-Za-z0-9_.]*/[A-Za-z_][A-Za-z0-9_]*")
        || req.getURI().getRawQuery() != null
        || headers.getUpgrade() != null)
      return Mono.error(new ResponseStatusException(BAD_REQUEST));
    return chain.filter(
        ex.mutate()
            .request(
                r ->
                    r.path("/" + selectors.getFirst() + path).headers(h -> h.remove("x-forge-api")))
            .build());
  }
}

@Component
class Grpc implements GlobalFilter, Ordered {
  private final HttpClient client;

  Grpc(HttpClient client) {
    this.client = client;
  }

  public int getOrder() {
    return 10003;
  }

  private static final Set<String> EXCLUDED =
      Set.of(
          "host",
          "authorization",
          "cookie",
          "set-cookie",
          "content-length",
          "connection",
          "transfer-encoding",
          "keep-alive",
          "upgrade",
          "te",
          "trailer",
          "proxy-authorization",
          "proxy-authenticate",
          "x-api-key",
          "x-forge-api",
          "x-request-id",
          "x-api-version",
          "x-http2-stream-id",
          "x-http2-scheme",
          "x-http2-path",
          "x-http2-stream-weight",
          "x-http2-stream-dependency-id",
          "content-encoding");

  static boolean metadata(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    return !EXCLUDED.contains(lower) && !lower.startsWith(":") && !lower.startsWith("x-forwarded-");
  }

  public Mono<Void> filter(ServerWebExchange ex, GatewayFilterChain chain) {
    if (ex.getAttribute("grpc") == null) return chain.filter(ex);
    Route route = ex.getRequiredAttribute(GATEWAY_ROUTE_ATTR);
    var policy = (Policy) route.getMetadata().get("policy");
    var req = ex.getRequest();
    var response = ex.getResponse();
    HttpServerResponse downstream = ServerHttpResponseDecorator.getNativeResponse(response);
    URI target = ex.getRequiredAttribute(GATEWAY_REQUEST_URL_ATTR);
    var upstream =
        "https".equals(target.getScheme())
            ? client.protocol(HttpProtocol.H2).secure()
            : client.protocol(HttpProtocol.H2C);
    ex.getAttributes().put("forwarded", true);
    var request =
        req.getBody()
            .map(
                new java.util.function.Function<DataBuffer, io.netty.buffer.ByteBuf>() {
                  long count;

                  public io.netty.buffer.ByteBuf apply(DataBuffer data) {
                    count += data.readableByteCount();
                    if (count > policy.maxBytes()) {
                      DataBufferUtils.release(data);
                      throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                    }
                    return NettyDataBufferFactory.toByteBuf(data);
                  }
                });
    return upstream
        .disableRetry(true)
        .headers(
            h -> {
              req.getHeaders()
                  .forEach(
                      (key, values) -> {
                        if (metadata(key)) h.set(key, values);
                      });
              h.set("te", "trailers");
              h.set("x-request-id", req.getHeaders().getFirst("X-Request-ID"));
            })
        .post()
        .uri(target.toASCIIString())
        .send((r, out) -> out.sendGroups(request.map(Mono::just)))
        .response(
            (res, bytes) -> {
              var headers = res.responseHeaders();
              if (res.status().code() != 200
                  || !headers.get("content-type", "").startsWith("application/grpc"))
                return Mono.error(new ResponseStatusException(BAD_GATEWAY));
              var trailers = new DefaultHttpHeaders();
              headers.forEach(
                  entry -> {
                    String key = entry.getKey();
                    if (!metadata(key)) return;
                    if (key.startsWith("grpc-status") || key.equals("grpc-message"))
                      trailers.add(key, entry.getValue());
                    else response.getHeaders().add(key, entry.getValue());
                  });
              downstream.trailerHeaders(
                  out -> {
                    if (!trailers.contains("grpc-status")) trailers.set("grpc-status", "2");
                    out.set(trailers);
                  });
              var factory = (NettyDataBufferFactory) response.bufferFactory();
              var body = bytes.retain().map(buf -> Mono.just(factory.wrap(buf)));
              return response.writeAndFlushWith(
                  body.concatWith(
                      res.trailerHeaders()
                          .doOnNext(
                              last ->
                                  last.forEach(
                                      entry -> {
                                        if (metadata(entry.getKey())
                                            && !entry.getKey().equalsIgnoreCase("content-type"))
                                          trailers.add(entry.getKey(), entry.getValue());
                                      }))
                          .thenMany(Flux.empty())));
            })
        .then();
  }
}
