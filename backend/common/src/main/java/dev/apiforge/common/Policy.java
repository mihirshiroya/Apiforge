package dev.apiforge.common;

import java.util.List;

public record Policy(
    int timeoutMs,
    int maxBytes,
    int concurrency,
    String origin,
    List<String> allow,
    List<String> deny) {
  public static final Policy DEFAULT = new Policy(5000, 1048576, 32, "", List.of(), List.of());

  public boolean valid() {
    return timeoutMs >= 100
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
