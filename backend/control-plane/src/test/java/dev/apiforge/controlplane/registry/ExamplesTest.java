package dev.apiforge.controlplane.registry;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;

class ExamplesTest {
  @Test
  void extractDemo() throws Exception {
    var examples = new HashMap<String, Map<String, String>>();
    var spec = java.nio.file.Files.readString(java.nio.file.Path.of("../../tests/demo.yaml"));
    var ops = Registry.parse(spec, examples);
    var cases = examples.get("GET /pets/{id}");
    assertEquals(List.of("GET /pets/{id}"), ops);
    assertTrue(cases.get("200.default").contains("\"name\":\"Milo\""));
    assertTrue(cases.get("404.missing").contains("Pet not found"));
    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () -> Registry.parse(spec.replace("Milo", "a".repeat(66000)), new HashMap<>()));
  }
}
