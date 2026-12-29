package dev.apiforge.controlplane.registry;

import static dev.apiforge.controlplane.registry.Registry.check;

import io.swagger.v3.oas.models.Operation;
import java.util.*;

final class Examples {
  private Examples() {}

  static Map<String, String> extract(Operation operation) {
    var result = new TreeMap<String, String>();
    if (operation.getResponses() == null) return result;
    operation
        .getResponses()
        .forEach(
            (status, response) -> {
              if (!status.matches("[245][0-9]{2}")
                  || Set.of("204", "205").contains(status)
                  || response.getContent() == null) return;
              var media = response.getContent().get("application/json");
              if (media == null) return;
              if (media.getExamples() != null && !media.getExamples().isEmpty()) {
                media
                    .getExamples()
                    .forEach(
                        (name, example) -> {
                          if (name.matches("[A-Za-z0-9_.-]{1,64}")
                              && example != null
                              && example.get$ref() == null)
                            add(result, status + "." + name, example.getValue());
                        });
              } else {
                Object value = media.getExample();
                if (value == null && media.getSchema() != null)
                  value = media.getSchema().getExample();
                add(result, status + ".default", value);
              }
            });
    return result;
  }

  static void add(Map<String, String> result, String name, Object value) {
    if (value == null) return;
    try {
      var body = io.swagger.v3.core.util.Json.mapper().writeValueAsString(value);
      check(
          body.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 65536
              && result.size() < 32);
      result.put(name, body);
    } catch (com.fasterxml.jackson.core.JsonProcessingException bad) {
      check(false);
    }
  }
}
