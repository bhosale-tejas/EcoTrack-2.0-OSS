package org.ecotrack.identity;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.jwk.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KeyRotationTest {

  @Test
  void rotateAndReload(@TempDir Path dir) throws Exception {
    var path = dir.resolve("protected");
    var original = new IssuerKeys(path);
    var restart = new IssuerKeys(path);
    assertEquals(original.active.getKeyID(), restart.active.getKeyID());
    var next = new com.nimbusds.jose.jwk.gen.RSAKeyGenerator(2048)
      .keyID("fixture")
      .generate();
    var file = path.resolve("issuer.jwks");
    Files.writeString(
      file,
      new JWKSet(List.of(next, original.active.toPublicJWK())).toString(false)
    );
    var rotated = new IssuerKeys(path);
    assertEquals("fixture", rotated.active.getKeyID());
    assertEquals(original.factorKey, rotated.factorKey);
    assertFalse(
      rotated.keys.getKeyByKeyId(original.active.getKeyID()).isPrivate()
    );
    Files.writeString(
      file,
      new JWKSet(List.of(next, original.active)).toString(false)
    );
    assertThrows(IllegalStateException.class, () -> new IssuerKeys(path));
  }

  @Test
  void standardAuthenticatorVector() throws Exception {
    assertEquals(
      "287082",
      AdminFactor.otp(
        "12345678901234567890".getBytes(
          java.nio.charset.StandardCharsets.US_ASCII
        ),
        1
      )
    );
  }
}
