package org.ecotrack.notification;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// Local provider boundary. Never return a signed assertion to a browser or log it.
@Component
class Vapid {

  private final PrivateKey signing;
  final String publicKey;
  private final PublicKey verification;
  static final Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();

  Vapid(
    @Value("${NOTIFICATION_VAPID_PRIVATE:}") String privateKey,
    @Value("${NOTIFICATION_VAPID_PUBLIC:}") String publicKey
  ) throws GeneralSecurityException {
    this.publicKey = publicKey;
    if (publicKey.isEmpty() && privateKey.isEmpty()) {
      signing = null;
      verification = null;
      return;
    }
    var factory = KeyFactory.getInstance("EC");
    signing = factory.generatePrivate(
      new PKCS8EncodedKeySpec(Base64.getUrlDecoder().decode(privateKey))
    );
    var point = Base64.getUrlDecoder().decode(publicKey);
    if (point.length != 65 || point[0] != 4) throw new InvalidKeyException();
    var params = AlgorithmParameters.getInstance("EC");
    params.init(new ECGenParameterSpec("secp256r1"));
    verification = factory.generatePublic(
      new ECPublicKeySpec(
        new ECPoint(
          new java.math.BigInteger(1, point, 1, 32),
          new java.math.BigInteger(1, point, 33, 32)
        ),
        params.getParameterSpec(ECParameterSpec.class)
      )
    );
    if (!simulate()) throw new InvalidKeyException("VAPID pair mismatch");
  }

  static String encode(String data) {
    return encoder.encodeToString(data.getBytes(StandardCharsets.UTF_8));
  }

  boolean simulate() {
    return assertion("https://push.invalid", "local@example.invalid") != null;
  }

  String assertion(String origin, String contact) {
    if (signing == null) return null;
    try {
      var header = encode("{\"typ\":\"JWT\",\"alg\":\"ES256\"}");
      var claims = encode(
        "{\"aud\":\"" +
          origin +
          "\",\"sub\":\"mailto:" +
          contact +
          "\",\"exp\":" +
          (Instant.now().getEpochSecond() + 3600) +
          "}"
      );
      var input = (header + "." + claims).getBytes(StandardCharsets.US_ASCII);
      var jwt = Signature.getInstance("SHA256withECDSAinP1363Format");
      jwt.initSign(signing);
      jwt.update(input);
      var signature = jwt.sign();
      jwt.initVerify(verification);
      jwt.update(input);
      return jwt.verify(signature)
        ? header + "." + claims + "." + encoder.encodeToString(signature)
        : null;
    } catch (GeneralSecurityException e) {
      return null;
    }
  }
}
