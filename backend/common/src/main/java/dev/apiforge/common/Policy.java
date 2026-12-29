package dev.apiforge.common;

import java.util.List;

public record Policy(
    int timeoutMs,
    int maxBytes,
    int concurrency,
    String origin,
    List<String> allow,
    List<String> deny,
    String canary,
    Integer weight,
    Integer cacheSeconds,
    Boolean ai,
    Integer streamSeconds,
    Boolean grpc) {
  public Policy {
    if (streamSeconds == null) streamSeconds = 0;
    if (grpc == null) grpc = false;
    if (ai == null) ai = false;
    if (weight == null) weight = 0;
    if (cacheSeconds == null) cacheSeconds = 0;
  }

  public Policy(
      int timeoutMs,
      int maxBytes,
      int concurrency,
      String origin,
      List<String> allow,
      List<String> deny) {
    this(timeoutMs, maxBytes, concurrency, origin, allow, deny, null, 0, 0, false, 0, false);
  }

  private boolean validCanary() {
    if (weight < 0 || weight > 100) return false;
    if (canary == null || canary.isEmpty()) return weight == 0;
    try {
      var uri = java.net.URI.create(canary);
      return "https".equals(uri.getScheme()) && uri.getRawPath().isEmpty() && Addresses.safe(uri);
    } catch (IllegalArgumentException e) {
      return false;
    }
  }

  public static final Policy DEFAULT = new Policy(5000, 1048576, 32, "", List.of(), List.of());

  public boolean valid() {
    return streamSeconds >= 0
        && streamSeconds <= 86400
        && cacheSeconds >= 0
        && cacheSeconds <= 300
        && validCanary()
        && timeoutMs >= 100
        && timeoutMs <= 30000
        && maxBytes > 0
        && maxBytes <= 8388608
        && concurrency >= 1
        && concurrency <= 256
        && origin != null
        && (origin.isEmpty() || origin.matches("https?://[A-Za-z0-9.-]+(:[0-9]{1,5})?"))
        && addresses(allow)
        && addresses(deny);
  }

  private boolean addresses(List<String> ips) {
    return ips != null
        && ips.size() <= 100
        && ips.stream().allMatch(ip -> ip != null && ip.matches("[a-fA-F0-9:.]{2,45}"));
  }
}
