package dev.apiforge.gateway;

import java.util.Map;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

@Component
@Order(-2)
class Errors implements WebExceptionHandler {
  private final JsonMapper json;

  Errors(JsonMapper json) {
    this.json = json;
  }

  public Mono<Void> handle(ServerWebExchange exchange, Throwable error) {
    var response = exchange.getResponse();
    if (response.isCommitted()) return Mono.error(error);
    int code =
        error instanceof ResponseStatusException status ? status.getStatusCode().value() : 502;
    if (exchange.getAttribute("grpc") != null) {
      response.setStatusCode(HttpStatus.OK);
      response.getHeaders().set("content-type", "application/grpc");
      response
          .getHeaders()
          .set(
              "grpc-status",
              switch (code) {
                case 400 -> "3";
                case 401 -> "16";
                case 403 -> "7";
                case 404 -> "12";
                case 413, 429 -> "8";
                case 504 -> "4";
                default -> "14";
              });
      return response.setComplete();
    }
    response.setStatusCode(HttpStatusCode.valueOf(code));
    response.getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
    String id = response.getHeaders().getFirst("X-Request-ID");
    var data =
        json.writeValueAsBytes(
            Map.of(
                "status",
                code,
                "title",
                HttpStatus.valueOf(code).getReasonPhrase(),
                "requestId",
                id == null ? exchange.getRequest().getId() : id));
    return response.writeWith(Mono.just(response.bufferFactory().wrap(data)));
  }
}
