package dev.apiforge.gateway;

import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
class Bearer {
  private final ReactiveJwtDecoder decoder;

  Bearer(
      @Value("${forge.jwt.enabled:false}") boolean enabled,
      @Value("${forge.jwt.public-key:}") String key,
      @Value("${forge.jwt.issuer:}") String issuer)
      throws GeneralSecurityException {
    if (!enabled) {
      decoder = null;
      return;
    }
    if (issuer.isBlank()) throw new IllegalArgumentException("Missing JWT issuer");
    var pub =
        (RSAPublicKey)
            KeyFactory.getInstance("RSA")
                .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(key)));
    if (pub.getModulus().bitLength() < 2048)
      throw new IllegalArgumentException("Invalid RSA key size");
    var jwt = NimbusReactiveJwtDecoder.withPublicKey(pub).build();
    jwt.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
    decoder = jwt;
  }

  Mono<UUID> authenticate(String header, UUID tenant) {
    if (decoder == null || !header.startsWith("Bearer ")) return Mono.empty();
    return Mono.defer(() -> decoder.decode(header.substring(7)))
        .filter(
            j ->
                j.getExpiresAt() != null
                    && j.getExpiresAt().isAfter(Instant.now())
                    && j.getAudience() != null
                    && j.getAudience().contains("apiforge-gateway")
                    && tenant.toString().equals(j.getClaimAsString("tenant_id")))
        .map(j -> UUID.fromString(j.getClaimAsString("key_id")))
        .onErrorComplete();
  }
}
