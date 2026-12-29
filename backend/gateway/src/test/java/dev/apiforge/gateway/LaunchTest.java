package dev.apiforge.gateway;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import dev.apiforge.common.Policy;
import java.net.URI;
import java.security.*;
import java.security.interfaces.RSAPrivateKey;
import java.util.*;
import org.junit.jupiter.api.Test;

class LaunchTest {
  @Test
  void legacyPolicyKeepsStableTarget() {
    var policy =
        new tools.jackson.databind.json.JsonMapper()
            .readValue(
                "{\"timeoutMs\":500,\"maxBytes\":100,\"concurrency\":10,\"origin\":\"\",\"allow\":[],\"deny\":[]}",
                Policy.class);
    assertTrue(policy.valid());
    assertEquals(0, policy.weight());
  }

  @Test
  void validatesIssuerTenantExpiryAudienceAndSignature() throws Exception {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    var pair = generator.generateKeyPair();
    var tenant = UUID.randomUUID();
    var key = UUID.randomUUID();
    var issuer = "https://issuer.example.com";
    var encoded = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    var auth = new Bearer(true, encoded, issuer);
    var claims =
        new JWTClaimsSet.Builder()
            .issuer(issuer)
            .audience("apiforge-gateway")
            .expirationTime(new Date(System.currentTimeMillis() + 60000))
            .claim("tenant_id", tenant.toString())
            .claim("key_id", key.toString());
    var token = sign(pair, claims);
    assertEquals(key, auth.authenticate(token, tenant).block());
    assertNull(new Bearer(false, "", "").authenticate(token, tenant).block());
    assertNull(auth.authenticate(token, UUID.randomUUID()).block());
    assertNull(new Bearer(true, encoded, issuer + "/other").authenticate(token, tenant).block());
    assertNull(auth.authenticate(sign(generator.generateKeyPair(), claims), tenant).block());
    assertNull(auth.authenticate(sign(pair, claims.audience("control")), tenant).block());
    assertNull(
        auth.authenticate(
                sign(pair, claims.audience("apiforge-gateway").expirationTime(new Date(0))), tenant)
            .block());
  }

  String sign(KeyPair pair, JWTClaimsSet.Builder claims) throws Exception {
    var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
    jwt.sign(new RSASSASigner((RSAPrivateKey) pair.getPrivate()));
    return "Bearer " + jwt.serialize();
  }

  Policy policy(String uri, int weight) {
    return new Policy(
        500,
        100,
        10,
        "",
        List.of(),
        List.of(),
        uri,
        weight,
        0,
        false,
        0,
        false,
        java.util.List.of());
  }

  @Test
  void routesOnlySelectedTraffic() {
    var url = URI.create("https://stable.example.com/a%20b?query=x%26y");
    var p = policy("https://next.example.com", 20);
    assertEquals(
        "https://next.example.com/a%20b?query=x%26y", Canary.target(url, p, 19).toString());
    assertSame(url, Canary.target(url, p, 20));
    assertSame(url, Canary.target(url, Policy.DEFAULT, 0));
    assertFalse(policy(p.canary(), 101).valid());
    for (String bad :
        List.of(
            "http://other.example.com",
            "https://127.0.0.1",
            "https://host.example.org/path",
            "https://a@b.example.org",
            "")) assertFalse(policy(bad, 10).valid());
  }
}
