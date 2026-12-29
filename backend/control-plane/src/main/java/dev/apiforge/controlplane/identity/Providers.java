package dev.apiforge.controlplane.identity;

import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
class Providers {
  @Value("${forge.sso.providers:}")
  String providers;

  @GetMapping("/api/sso/providers")
  List<String> list() {
    return Arrays.stream(providers.split(","))
        .filter(p -> p.matches("[a-zA-Z0-9_.-]{1,64}"))
        .distinct()
        .toList();
  }
}
