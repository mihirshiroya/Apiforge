package dev.apiforge.gateway;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AiUsageTest {
  @Test
  void pinnedEndpoint() {
    var url = java.net.URI.create("https://api.example.org/chat");
    var config = new AiProvider("abc", url.toString(), "test");
    assertTrue(config.matches("abc", url, org.springframework.http.HttpMethod.POST));
    assertFalse(config.matches("other", url, org.springframework.http.HttpMethod.POST));
    assertFalse(
        config.matches("abc", url.resolve("/other"), org.springframework.http.HttpMethod.POST));
    assertFalse(config.matches("abc", url, org.springframework.http.HttpMethod.GET));
  }

  AiUsage meter = new AiUsage(new JsonMapper());

  AiUsage.Counts read(String usage) {
    return meter.read(("{\"usage\":{" + usage + "}}").getBytes());
  }

  @Test
  void usage() {
    var ok = new AiUsage.Counts(8, 3, "reported");
    assertEquals(ok, read("\"input_tokens\":8,\"output_tokens\":3,\"total_tokens\":11"));
    assertEquals(
        ok,
        read(
            "\"prompt_tokens\":8,\"completion_tokens\":3,\"completion_tokens_details\":{\"reasoning_tokens\":2}"));
    for (var bad :
        new String[] {
          "",
          "\"input_tokens\":-1,\"output_tokens\":0",
          "\"input_tokens\":1.5,\"output_tokens\":3",
          "\"prompt_tokens\":8,\"completion_tokens\":3,\"total_tokens\":4"
        }) assertEquals(AiUsage.MISSING, read(bad));
    assertEquals(AiUsage.MISSING, meter.read("invalid".getBytes()));
  }
}
