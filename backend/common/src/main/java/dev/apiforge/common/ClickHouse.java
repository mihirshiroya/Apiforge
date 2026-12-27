package dev.apiforge.common;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

public class ClickHouse {
  final URI endpoint;
  final String password;
  final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

  public ClickHouse(String endpoint, String password) {
    this.endpoint = URI.create(endpoint);
    this.password = password;
  }

  public String execute(String sql, Map<String, ?> parameters) {
    StringBuilder query = new StringBuilder("?output_format_json_quote_64bit_integers=0");
    parameters.forEach(
        (key, value) ->
            query
                .append("&param_")
                .append(key)
                .append("=")
                .append(URLEncoder.encode(value.toString(), UTF_8)));
    var req =
        HttpRequest.newBuilder(URI.create(endpoint + query.toString()))
            .timeout(Duration.ofSeconds(10))
            .header("X-ClickHouse-User", "default")
            .header("X-ClickHouse-Key", password)
            .POST(HttpRequest.BodyPublishers.ofString(sql))
            .build();
    try {
      var result = client.send(req, HttpResponse.BodyHandlers.ofString());
      if (result.statusCode() != 200)
        throw new IllegalStateException(
            "ClickHouse HTTP "
                + result.statusCode()
                + " code "
                + result.headers().firstValue("X-ClickHouse-Exception-Code").orElse("unknown"));
      return result.body();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
