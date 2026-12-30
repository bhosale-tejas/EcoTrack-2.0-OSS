package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;

import java.net.URI;
import java.nio.*;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class MockPush implements ChannelAdapter {

  @Value("${NOTIFICATION_WEB_PUSH:false}")
  boolean web;

  final Vapid vapid;
  final JdbcTemplate db;
  final String publicKey;
  private final SecretKeySpec key;

  MockPush(
    JdbcTemplate db,
    @Value("${NOTIFICATION_KEY:}") String secret,
    Vapid vapid
  ) {
    this.db = db;
    this.vapid = vapid;
    this.publicKey = vapid.publicKey;
    key = secret.isEmpty()
      ? null
      : new SecretKeySpec(HexFormat.of().parseHex(secret), "AES");
  }

  record Keys(String auth, String p256dh) {}

  record Subscription(String endpoint, Keys keys) {}

  UUID subscribe(UUID user, Subscription body) {
    check(
      key != null &&
        !publicKey.isEmpty() &&
        body.endpoint != null &&
        body.endpoint.length() <= 2048 &&
        body.keys != null &&
        body.keys.auth != null &&
        body.keys.p256dh != null
    );
    var uri = URI.create(body.endpoint);
    var decoder = Base64.getUrlDecoder();
    var point = decoder.decode(body.keys.p256dh);
    check(
      "https".equals(uri.getScheme()) &&
        (web ? Providers.valid(uri) : "push.invalid".equals(uri.getHost())) &&
        uri.getPort() == -1 &&
        uri.getUserInfo() == null &&
        uri.getFragment() == null &&
        decoder.decode(body.keys.auth).length == 16 &&
        point.length == 65 &&
        point[0] == 4 &&
        decoder.decode(publicKey).length == 65
    );
    var id = UUID.randomUUID();
    try {
      var cipher = Cipher.getInstance("AES/GCM/NoPadding");
      cipher.init(Cipher.ENCRYPT_MODE, key);
      cipher.updateAAD(bin(user));
      var bytes = cipher.doFinal(
        (
          body.endpoint +
          "\n" +
          body.keys.auth +
          "\n" +
          body.keys.p256dh
        ).getBytes(java.nio.charset.StandardCharsets.UTF_8)
      );
      var value = Base64.getEncoder().encodeToString(
        ByteBuffer.allocate(12 + bytes.length)
          .put(cipher.getIV())
          .put(bytes)
          .array()
      );
      db.update("DELETE FROM subscription WHERE recipient=?", bin(user));
      db.update(
        "INSERT INTO subscription VALUES(?,?,?,?)",
        bin(id),
        bin(user),
        digest(body.endpoint.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
        value
      );
      return id;
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("Push configuration unavailable");
    }
  }

  URI destination(
    byte[] user,
    String encrypted
  ) throws GeneralSecurityException {
    var bytes = Base64.getDecoder().decode(encrypted);
    var cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(
      Cipher.DECRYPT_MODE,
      key,
      new GCMParameterSpec(128, bytes, 0, 12)
    );
    cipher.updateAAD(user);
    var uri = URI.create(
      new String(
        cipher.doFinal(bytes, 12, bytes.length - 12),
        java.nio.charset.StandardCharsets.UTF_8
      ).split("\n")[0]
    );
    check(Providers.valid(uri));
    return uri;
  }

  public String submit(byte[] id, byte[] user, String body) {
    // No network, signing or claim of device delivery in the development adapter.
    return vapid.simulate() ? "simulated-push-" + uuid(id) : null;
  }
}
