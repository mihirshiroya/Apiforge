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
              .subject(token.split("_")[0])
              .claim("forge_idp", token.contains("_") ? token.split("_")[1] : "")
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
    try (var redis =
            new org.testcontainers.containers.GenericContainer<>("redis:7-alpine")
                .withExposedPorts(6379);
        var pg =
            new PostgreSQLContainer("postgres:17-alpine")
                .withUsername("forge")
                .withPassword("local-only")) {
      pg.start();
      redis.start();
      try (var app =
          new SpringApplicationBuilder(Application.class, Fixtures.class)
              .run(
                  "--server.port=0",
                  "--forge.config.enabled=true",
                  "--forge.anomalies.enabled=true",
                  "--forge.sso.providers=company",
                  "--forge.payment-key=" + dev.apiforge.common.Grant.secret(),
                  "--spring.data.redis.port=" + redis.getMappedPort(6379),
                  "--forge.pepper=" + dev.apiforge.common.Grant.secret(),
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
        String api =
            call(
                    200,
                    "sam",
                    "POST",
                    a + "/apis",
                    """
 {"name":"Pets","slug":"pets","description":"Demo","visibility":"PUBLIC"}
 """)
                .replace("\"", "");
        String versions = "/apis/" + api + "/versions";
        String spec =
            """
 openapi: 3.0.3
 info: {title: Pets, version: "1"}
 paths:
   /pets:
     get:
       responses:
         '200': {description: OK}
 """;
        String data =
            new tools.jackson.databind.json.JsonMapper()
                .writeValueAsString(
                    java.util.Map.of(
                        "major", 1, "upstream", "https://example.org", "specification", spec));
        call(
            400,
            "sam",
            "POST",
            a + versions,
            "{\"major\":1,\"upstream\":\"https://example.org\",\"specification\":\"bad\"}");
        call(404, "bob", "POST", b + versions, data);
        String v = call(200, "sam", "POST", a + versions, data).replace("\"", "");
        String path = "/versions/" + v;
        call(409, "sam", "POST", a + versions, data);
        call(404, "bob", "POST", b + path + "/publish", "");
        call(404, "bob", "GET", a + "/apis", "");
        call(409, "sam", "POST", a + path + "/state", "\"RETIRED\"");
        call(200, "sam", "POST", a + path + "/publish", "");
        String published = call(200, "sam", "GET", a + versions, "");
        assertTrue(published.contains("PUBLISHED") && published.contains("GET /pets"));
        String config = a + path + "/configuration";
        String original = call(200, "sam", "GET", config, "");
        String desired = original.replace("\"timeoutMs\":5000", "\"timeoutMs\":2400");
        call(404, "bob", "GET", config, "");
        call(404, "bob", "PUT", b + path + "/configuration", desired);
        call(400, "sam", "PUT", config, original.replace("5000", "60000"));
        call(400, "sam", "PUT", config, original.replace("timeoutMs", "typo"));
        assertTrue(call(200, "sam", "POST", config + "/preview", desired).contains("timeoutMs"));
        assertEquals(original, call(200, "sam", "GET", config, ""));
        call(200, "sam", "PUT", config, desired);
        assertTrue(call(200, "sam", "GET", config, "").contains("2400"));
        call(409, "sam", "PUT", config, desired);
        assertEquals("[]", call(200, "sam", "PUT", config, call(200, "sam", "GET", config, "")));
        String plan =
            call(
                    200,
                    "sam",
                    "POST",
                    a + "/plans",
                    "{\"name\":\"Free\",\"version\":\""
                        + v
                        + "\",\"pricing\":{\"model\":\"PER_REQUEST\",\"unit\":1},\"approval\":true}")
                .replace("\"", "");
        assertTrue(call(200, "alice", "GET", a + "/catalog", "").contains("Pets"));
        String appId =
            call(200, "alice", "POST", a + "/applications", "{\"name\":\"Test\"}")
                .replace("\"", "");
        String sub =
            call(
                    200,
                    "alice",
                    "POST",
                    a + "/subscriptions",
                    "{\"application\":\"" + appId + "\",\"plan\":\"" + plan + "\"}")
                .replace("\"", "");
        String issue = a + "/subscriptions/" + sub + "/keys";
        String options = "{\"environment\":\"live\",\"methods\":\"GET\",\"days\":30}";
        call(404, "alice", "POST", issue, options);
        call(200, "sam", "PUT", a + "/subscriptions/" + sub, "{\"status\":\"ACTIVE\"}");
        call(404, "sam", "POST", issue, options);
        String issued = call(200, "alice", "POST", issue, options);
        var meter = app.getBean(dev.apiforge.controlplane.billing.Meter.class);
        var tx = app.getBean(org.springframework.transaction.support.TransactionTemplate.class);
        var db = app.getBean(org.springframework.jdbc.core.simple.JdbcClient.class);
        var future =
            java.time.YearMonth.now(java.time.ZoneOffset.UTC)
                .plusMonths(1)
                .atDay(1)
                .atStartOfDay(java.time.ZoneOffset.UTC)
                .plusHours(7)
                .toInstant();
        for (int replay = 0; replay < 2; replay++)
          tx.executeWithoutResult(
              s -> {
                db.sql("select set_config('forge.tenant',?,true)")
                    .param(a.substring(1))
                    .query()
                    .singleRow();
                meter.record(
                    UUID.fromString(sub), System.currentTimeMillis() / 3600000, 42, 1200, 300);
                meter.close(future);
              });
        var docs =
            new tools.jackson.databind.json.JsonMapper()
                .readTree(call(200, "alice", "GET", a + "/invoices", ""));
        assertEquals(1, docs.size());
        assertEquals(42, docs.get(0).get("calls").asInt());
        assertEquals(1200, docs.get(0).get("input_tokens").asInt());
        assertEquals(300, docs.get(0).get("output_tokens").asInt());
        String invoice = a + "/invoices/" + docs.get(0).get("id").asString();
        assertTrue(call(200, "alice", "GET", invoice + "/pdf", "").startsWith("%PDF"));
        call(404, "bob", "GET", invoice + "/pdf", "");
        call(200, "alice", "POST", invoice + "/test-payment", "");
        call(400, "alice", "POST", invoice + "/test-payment", "");
        String key = issued.split("_")[2];
        assertFalse(call(200, "alice", "GET", a + "/keys", "").contains("apf_live"));
        call(404, "bob", "DELETE", a + "/keys/" + key, "");
        call(404, "sam", "DELETE", a + "/keys/" + key, "");
        assertTrue(
            call(200, "alice", "POST", a + "/keys/" + key + "/rotate", "").contains("apf_live"));
        call(200, "alice", "DELETE", a + "/keys/" + key, "");
        call(200, "sam", "PUT", a + "/subscriptions/" + sub, "{\"status\":\"SUSPENDED\"}");
        assertEquals("[]", call(200, "alice", "GET", a + "/keys", ""));
        call(409, "sam", "POST", a + path + "/publish", "");
        call(200, "alice", "GET", a + "/deliveries", "");
        call(404, "bob", "GET", a + "/deliveries", "");
        call(200, "sam", "POST", a + path + "/state", "\"DEPRECATED\"");
        call(200, "sam", "POST", a + path + "/state", "\"RETIRED\"");
        assertEquals("[]", call(200, "bob", "GET", b + versions, ""));
        call(404, "bob", "GET", a + "/analytics/anomalies", "");
        call(400, "alice", "GET", a + "/analytics/anomalies?minimum=0", "");
        call(400, "alice", "GET", a + "/analytics/anomalies?factor=50", "");
        String sso = "{\"provider\":\"company\"}";
        call(403, "sam", "PUT", a + "/sso", sso);
        call(400, "alice", "PUT", a + "/sso", sso);
        call(400, "alice_other", "PUT", a + "/sso", sso.replace("company", "other"));
        call(200, "alice_company", "PUT", a + "/sso", sso);
        call(403, "alice", "GET", a + "/members", "");
        call(403, "alice_other", "GET", a + "/apis", "");
        call(403, "alice", "POST", a + "/accept", "\"" + UUID.randomUUID() + "\"");
        call(200, "alice_company", "GET", a + "/members", "");
        call(200, "alice_company", "PUT", a + "/sso", "{\"provider\":\"\"}");
        assertTrue(call(200, "alice", "GET", a + "/audit", "").contains("sso"));
        base = base.replace("/api/v1/tenants", "");
        call(403, "alice", "GET", "/api/v1/admin/tenants", "");
        assertTrue(call(200, "", "GET", "/api/catalog" + a, "").equals("[]"));
        assertTrue(call(200, "alice", "GET", "/v3/api-docs", "").contains("/publish"));
      }
    }
  }
}
