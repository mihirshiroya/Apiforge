package dev.apiforge.controlplane;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.net.http.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.oauth2.jwt.*;
import org.testcontainers.postgresql.PostgreSQLContainer;

class IsolationTest {
  @TestConfiguration
  static class Fixtures {
    @Bean
    JavaMailSender mail() {
      return mock(JavaMailSender.class);
    }

    @Bean
    JwtDecoder decoder() {
      return token ->
          Jwt.withTokenValue(token)
              .header("alg", "test")
              .subject(token)
              .claim("email", token + "@example.test")
              .claim("email_verified", !token.equals("pending"))
              .build();
    }
  }

  String base;

  String call(int status, String token, String method, String path, String json) throws Exception {
    var builder =
        HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
    if (!token.isEmpty()) builder.header("Authorization", "Bearer " + token);
    var result =
        HttpClient.newHttpClient()
            .send(
                builder.method(method, HttpRequest.BodyPublishers.ofString(json)).build(),
                HttpResponse.BodyHandlers.ofString());
    assertEquals(status, result.statusCode(), method + " " + path + " " + result.body());
    return result.body();
  }

  @Test
  void isolation() throws Exception {
    try (var pg =
        new PostgreSQLContainer("postgres:17-alpine")
            .withUsername("forge")
            .withPassword("local-only")) {
      pg.start();
      try (var app =
          new SpringApplicationBuilder(Application.class, Fixtures.class)
              .run(
                  "--server.port=0",
                  "--spring.datasource.url=" + pg.getJdbcUrl(),
                  "--spring.flyway.url=" + pg.getJdbcUrl())) {
        base =
            "http://127.0.0.1:"
                + app.getEnvironment().getProperty("local.server.port")
                + "/api/v1/tenants";
        call(401, "", "GET", "", "");
        call(403, "pending", "GET", "", "");
        String a = "/" + call(200, "alice", "POST", "", "{\"name\":\"Red\"}").replace("\"", "");
        String b = "/" + call(200, "bob", "POST", "", "{\"name\":\"Blue\"}").replace("\"", "");
        String invite = "{\"email\":\"sam@example.test\",\"role\":\"DEVELOPER\"}";
        String change = "{\"role\":\"PUBLISHER\"}";
        for (String token : new String[] {"alice", "bob"}) {
          String other = token.equals("alice") ? b : a;
          assertFalse(call(200, token, "GET", "", "").contains(other.substring(1)));
          for (String path : new String[] {"/members", "/audit"})
            call(404, token, "GET", other + path, "");
          call(404, token, "POST", other + "/invitations", invite);
          call(404, token, "PUT", other + "/members/alice", change);
          call(404, token, "POST", other + "/accept", "\"" + UUID.randomUUID() + "\"");
        }
        call(200, "alice", "POST", a + "/invitations", invite);
        var message = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(app.getBean(JavaMailSender.class)).send(message.capture());
        String text = message.getValue().getText();
        String token = "\"" + text.substring(text.lastIndexOf('/') + 1) + "\"";
        call(404, "bob", "POST", a + "/accept", token);
        call(404, "sam", "POST", b + "/accept", token);
        call(200, "sam", "POST", a + "/accept", token);
        call(404, "sam", "POST", a + "/accept", token);
        call(403, "sam", "GET", a + "/members", "");
        call(403, "sam", "PUT", a + "/members/sam", change);
        call(200, "alice", "PUT", a + "/members/sam", change);
        assertTrue(call(200, "alice", "GET", a + "/members", "").contains("PUBLISHER"));
        assertFalse(call(200, "bob", "GET", b + "/members", "").contains("sam"));
        String audit = call(200, "alice", "GET", a + "/audit", "");
        assertTrue(audit.contains("PUBLISHER"));
        assertFalse(audit.contains(token.substring(1, 37)));
      }
    }
  }
}
