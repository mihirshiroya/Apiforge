package dev.apiforge.common;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public record Grant(
    UUID tenant,
    UUID version,
    UUID subscription,
    String environment,
    String methods,
    long expires,
    String digest,
    Integer rate,
    Integer burst,
    Long quota,
    Boolean soft) {
  public Grant {
    if (rate == null) rate = 10;
    if (burst == null) burst = 20;
    if (quota == null) quota = 10000L;
    if (soft == null) soft = false;
  }

  public static String usage(UUID tenant, UUID sub) {
    return "quota:{"
        + tenant
        + ":"
        + sub
        + "}:"
        + java.time.YearMonth.now(java.time.ZoneOffset.UTC);
  }

  private static final SecureRandom RANDOM = new SecureRandom();

  public static String secret() {
    String alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    StringBuilder value = new StringBuilder();
    for (int i = 0; i < 44; i++) value.append(alphabet.charAt(RANDOM.nextInt(62)));
    return value.toString();
  }

  public static String digest(String secret, String pepper) {
    if (pepper.length() < 32) throw new IllegalStateException("Configure FORGE_PEPPER");
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(pepper.getBytes(UTF_8), "HmacSHA256"));
      return HexFormat.of().formatHex(mac.doFinal(secret.getBytes(UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  public boolean matches(String secret, String pepper) {
    return MessageDigest.isEqual(digest.getBytes(UTF_8), digest(secret, pepper).getBytes(UTF_8));
  }

  public static String key(UUID tenant, UUID id) {
    return "forge:key:" + tenant + ":" + id;
  }
}
