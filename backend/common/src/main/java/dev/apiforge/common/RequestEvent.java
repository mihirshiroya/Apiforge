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
    boolean billable,
    Long input_tokens,
    Long output_tokens,
    String token_status) {
  public RequestEvent {
    if (input_tokens == null) input_tokens = 0L;
    if (output_tokens == null) output_tokens = 0L;
    if (token_status == null) token_status = "off";
    if (input_tokens < 0 || output_tokens < 0) throw new IllegalArgumentException();
  }

  public static final String TOPIC = "api.request.v1";
}
