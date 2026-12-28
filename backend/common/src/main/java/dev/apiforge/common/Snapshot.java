package dev.apiforge.common;

import java.util.List;
import java.util.UUID;

public record Snapshot(
    UUID tenant,
    UUID id,
    String slug,
    int major,
    String upstream,
    List<String> operations,
    String state,
    long revision,
    Policy policy,
    Long deprecated) {
  public Snapshot {
    if (policy == null) policy = Policy.DEFAULT;
  }

  public static final String HASH = "forge:routes:v1";
  public static final String TOPIC = "config.changes.v1";

  public String prefix() {
    return "/" + slug + "/v" + major;
  }
}
