package org.ecotrack.notification;

import static org.ecotrack.notification.Providers.Result.*;
import static org.ecotrack.notification.Store.*;
import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.security.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ProviderTest {

  @Autowired
  Store store;

  @Autowired
  TransactionTemplate tx;

  UUID user = UUID.randomUUID();
  String endpoint = "https://fcm.googleapis.com/fcm/send/abcdefghijklmnop";

  @Test
  void destinations() {
    for (var value : List.of(
      "http://fcm.googleapis.com",
      "https://127.0.0.1",
      "https://fcm.googleapis.com:443",
      "https://user@fcm.googleapis.com",
      "https://fcm.googleapis.com.evil.invalid",
      "https://[::1]"
    ))
      assertFalse(
        Providers.valid(URI.create(value + "/fcm/send/abcdefghijklmnop"))
      );
    for (var suffix : List.of(
      "?next=internal",
      "#fragment",
      "/../other",
      "%2f"
    ))
      assertFalse(Providers.valid(URI.create(endpoint + suffix)));
    assertEquals(EXPIRED, Providers.status(410));
    assertEquals(EXPIRED, Providers.status(404));
    assertEquals(TRANSIENT, Providers.status(429));
    assertEquals(TRANSIENT, Providers.status(503));
    assertEquals(REJECTED, Providers.status(302));
    assertEquals(ACCEPTED, Providers.status(201));
  }

  MockEnvironment smtpSettings() {
    return new MockEnvironment()
      .withProperty("NOTIFICATION_SMTP_ENABLED", "true")
      .withProperty("NOTIFICATION_SMTP_HOST", "smtp.invalid")
      .withProperty("NOTIFICATION_SMTP_USER", "fixture")
      .withProperty("NOTIFICATION_SMTP_PASSWORD", UUID.randomUUID().toString())
      .withProperty("NOTIFICATION_SMTP_FROM", "sender@example.invalid")
      .withProperty(
        "NOTIFICATION_SMTP_RECIPIENTS",
        user + "=test@example.invalid"
      );
  }

  @Test
  void refusesPlaintextSmtp() throws Exception {
    try (
      var listener = new java.net.ServerSocket(
        0,
        1,
        java.net.InetAddress.getByName("127.0.0.1")
      );
      var executor =
        java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()
    ) {
      listener.setSoTimeout(6000);
      var probe = executor.submit(() -> {
        try (var socket = listener.accept()) {
          socket.setSoTimeout(6000);
          var out = new java.io.PrintWriter(socket.getOutputStream(), true);
          var in = new java.io.BufferedReader(
            new java.io.InputStreamReader(socket.getInputStream())
          );
          out.print("220 localhost ESMTP\r\n");
          out.flush();
          assertTrue(in.readLine().startsWith("EHLO "));
          out.print("250-localhost\r\n250 AUTH LOGIN PLAIN\r\n");
          out.flush();
          String next = in.readLine();
          if ("QUIT".equals(next)) {
            out.print("221 bye\r\n");
            out.flush();
          }
          return next == null || "QUIT".equals(next);
        }
      });
      var provider = new Providers(
        smtpSettings()
          .withProperty("NOTIFICATION_SMTP_HOST", "127.0.0.1")
          .withProperty(
            "NOTIFICATION_SMTP_PORT",
            Integer.toString(listener.getLocalPort())
          ),
        new MockPush(store.db, "", emptyVapid())
      );
      assertNotEquals(ACCEPTED, provider.email(user, "fixture"));
      assertTrue(probe.get());
    }
  }

  @Test
  void smtpDirectory() {
    var env = smtpSettings();
    var providers = new Providers(
      env,
      new MockPush(store.db, "", emptyVapid())
    ) {
      @Override
      void send(org.springframework.mail.SimpleMailMessage message) {
        assertArrayEquals(
          new String[] { "test@example.invalid" },
          message.getTo()
        );
        assertEquals("fixture", message.getText());
      }
    };
    assertEquals(UNMAPPED, providers.email(UUID.randomUUID(), "other"));
    assertEquals(ACCEPTED, providers.email(user, "fixture"));
    assertEquals(
      TRANSIENT,
      Providers.smtpError(new java.net.ConnectException())
    );
    assertEquals(
      UNKNOWN,
      Providers.smtpError(new java.net.SocketTimeoutException())
    );
    assertThrows(IllegalStateException.class, () ->
      new Providers(
        env.withProperty(
          "NOTIFICATION_SMTP_RECIPIENTS",
          user + "=a@b.invalid\r\nBcc:other@example.invalid"
        ),
        new MockPush(store.db, "", emptyVapid())
      )
    );
  }

  Vapid emptyVapid() {
    try {
      return new Vapid("", "");
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  @Test
  void subscriptionRetryAndExpiry() throws Exception {
    var generator = KeyPairGenerator.getInstance("EC");
    generator.initialize(
      new java.security.spec.ECGenParameterSpec("secp256r1")
    );
    var pair = generator.generateKeyPair();
    var encoded = pair.getPublic().getEncoded();
    var point = Vapid.encoder.encodeToString(
      Arrays.copyOfRange(encoded, encoded.length - 65, encoded.length)
    );
    var vapid = new Vapid(
      Vapid.encoder.encodeToString(pair.getPrivate().getEncoded()),
      point
    );
    var key = "12".repeat(32);
    var push = new MockPush(store.db, key, vapid);
    push.web = true;
    var provider = new Providers(
      new MockEnvironment()
        .withProperty("NOTIFICATION_VAPID_CONTACT", "ops@example.invalid")
        .withProperty("NOTIFICATION_KEY", key),
      push
    );
    var req = provider.request(URI.create(endpoint));
    assertEquals(0, req.bodyPublisher().orElseThrow().contentLength());
    var token = req.headers().firstValue("Authorization").orElseThrow();
    assertTrue(token.endsWith("k=" + point));
    assertTrue(
      new String(Base64.getUrlDecoder().decode(token.split("[.]")[1])).contains(
        "https://fcm.googleapis.com"
      )
    );
    var body = new MockPush.Subscription(
      endpoint,
      new MockPush.Keys(Vapid.encoder.encodeToString(new byte[16]), point)
    );
    var id = push.subscribe(user, body);
    var db = store.db;
    db.update(
      "INSERT INTO preference VALUES(?,?,'PUSH',true,'UTC','00:00','00:00','en')",
      bin(UUID.randomUUID()),
      bin(user)
    );
    var inbox = new Inbox(store, "22:00", "07:00", "UTC");
    inbox.web = true;
    var dispatch = new ExternalDispatch(inbox, provider, tx);
    inbox.accept(UUID.randomUUID(), "DIGEST", Set.of(user), "");
    var now = Instant.now().plusSeconds(3);
    var job = dispatch.claim(now);
    assertEquals(
      endpoint,
      push.destination(bin(user), job.encrypted()).toString()
    );
    assertThrows(GeneralSecurityException.class, () ->
      push.destination(bin(UUID.randomUUID()), job.encrypted())
    );
    dispatch.finish(job, TRANSIENT, now);
    assertNull(dispatch.claim(now.plusSeconds(59)));
    var retry = dispatch.claim(now.plusSeconds(61));
    assertEquals(2, retry.attempt());
    dispatch.finish(retry, EXPIRED, now.plusSeconds(62));
    assertEquals(
      0,
      db.queryForObject(
        "SELECT COUNT(*) FROM subscription WHERE id=?",
        Integer.class,
        bin(id)
      )
    );
    assertEquals(
      "DEAD",
      db.queryForObject(
        "SELECT state FROM delivery WHERE id=?",
        String.class,
        job.id()
      )
    );
  }
}
