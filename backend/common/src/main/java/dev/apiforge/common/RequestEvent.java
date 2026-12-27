package dev.apiforge.common;

import java.util.UUID;

public record RequestEvent(
    UUID event_id,
    String request_id,
    long ts,
    UUID tenant_id,
    UUID version_id,
    UUID subscription_id,
    UUID key_id,
    String method,
    String path_template,
    int status,
    long latency_ms,
    long request_bytes,
    long response_bytes,
    boolean billable) {
  public static final String TOPIC = "api.request.v1";
}
