package dev.apiforge.common;

import java.net.*;

public final class Addresses {
  private Addresses() {}

  public static boolean allowed(InetAddress ip) {
    if (!(ip instanceof Inet4Address)
        || ip.isAnyLocalAddress()
        || ip.isLoopbackAddress()
        || ip.isLinkLocalAddress()
        || ip.isSiteLocalAddress()
        || ip.isMulticastAddress()) return false;
    byte[] bytes = ip.getAddress();
    int a = bytes[0] & 255, b = bytes[1] & 255, c = bytes[2] & 255;
    return a > 0
        && a < 224
        && !(a == 100 && b >= 64 && b < 128)
        && !(a == 192 && (b == 0 || b == 88 && c == 99))
        && !(a == 198 && (b == 18 || b == 19 || b == 51 && c == 100))
        && !(a == 203 && b == 0 && c == 113)
        && !ip.getHostAddress().equals("168.63.129.16");
  }

  public static boolean safe(URI uri) {
    String host = uri.getHost();
    if (host == null
        || uri.getUserInfo() != null
        || uri.getRawQuery() != null
        || uri.getFragment() != null
        || !java.util.Set.of("http", "https").contains(uri.getScheme())
        || uri.getPort() > 65535
        || uri.getPort() == 0) return false;
    if (host.matches("[0-9.]+")) {
      try {
        return allowed(InetAddress.getByName(host));
      } catch (Exception e) {
        return false;
      }
    }
    return host.matches("(?i)[a-z0-9.-]+[.][a-z]{2,}")
        && !host.toLowerCase(java.util.Locale.ROOT).endsWith(".localhost");
  }
}
