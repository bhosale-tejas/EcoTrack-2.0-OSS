package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class NotificationTest {

  @Autowired
  Inbox inbox;

  @Autowired
  LocalEmail mail;

  @Autowired
  MockPush push;

  @Autowired
  JsonMapper json;

  UUID user = UUID.randomUUID();

  void seed() {
    var id = UUID.randomUUID();
    for (int i = 0; i < 2; i++) inbox.accept(
      id,
      "Identity.RoleGranted.v1",
      Set.of(user),
      ""
    );
  }

  String status() {
    return inbox
      .storage()
      .db.queryForObject(
        "SELECT d.state FROM delivery d JOIN notification n ON n.id=d.notification_id WHERE n.recipient=?",
        String.class,
        bin(user)
      );
  }

  @Test
  void securityBypassesQuietAndEmailOptOutAndRecovers() {
    seed();
    var job = new Dispatch(inbox, mail, push, 1);
    var now = Instant.now()
      .truncatedTo(java.time.temporal.ChronoUnit.MICROS)
      .plusSeconds(1);
    job.run(now);
    assertEquals("RETRY", status());
    job.run(now.plusSeconds(59));
    assertEquals("RETRY", status());
    job.run(now.plusSeconds(60));
    assertEquals("ACCEPTED", status());
    var db = inbox.storage().db;
    assertEquals(
      1,
      db.queryForObject(
        "SELECT COUNT(*) FROM mailbox WHERE recipient=?",
        Integer.class,
        bin(user)
      )
    );
    assertEquals(
      0,
      db.queryForObject(
        "SELECT COUNT(*) FROM notification WHERE read_at IS NOT NULL AND recipient=?",
        Integer.class,
        bin(user)
      )
    );
  }

  @Test
  void exhausted() {
    seed();
    var job = new Dispatch(inbox, mail, push, 8);
    var now = Instant.now()
      .truncatedTo(java.time.temporal.ChronoUnit.MICROS)
      .plusSeconds(1);
    for (int min : List.of(0, 1, 6, 35)) {
      job.run(now.plusSeconds(min * 60));
      assertEquals("RETRY", status());
    }
    job.run(now.plusSeconds(2160));
    job.run(now.plusSeconds(9000));
    assertEquals("DEAD", status());
    assertEquals(
      4,
      inbox
        .storage()
        .db.queryForObject(
          "SELECT COUNT(*) FROM attempt a JOIN delivery d ON d.id=a.delivery_id JOIN notification n ON n.id=d.notification_id WHERE n.recipient=?",
          Integer.class,
          bin(user)
        )
    );
  }

  @Test
  void overnight() {
    var p = new Inbox.Pref(
      "EMAIL",
      true,
      "Asia/Kolkata",
      "22:00",
      "07:00",
      "mr"
    );
    var end = Instant.parse("2026-12-25T01:30:00Z");
    assertEquals(end, Inbox.eligible(Instant.parse("2026-12-24T16:30:00Z"), p));
    assertEquals(end, Inbox.eligible(end.minusSeconds(1), p));
    assertEquals(end, Inbox.eligible(end, p));
  }

  @Test
  void optionalOptOut() {
    inbox.accept(UUID.randomUUID(), "DIGEST", Set.of(user), "");
    assertEquals(
      0,
      inbox
        .storage()
        .db.queryForObject(
          "SELECT COUNT(*) FROM delivery d JOIN notification n ON n.id=d.notification_id WHERE n.recipient=?",
          Integer.class,
          bin(user)
        )
    );
  }

  @Test
  void scopes() {
    var order = UUID.randomUUID();
    var seller = UUID.randomUUID();
    var data = json.valueToTree(
      Map.of(
        "purchaseId",
        order,
        "buyerId",
        user,
        "sellerIds",
        List.of(seller, seller),
        "sellerOrderIds",
        List.of(UUID.randomUUID(), UUID.randomUUID())
      )
    );
    assertEquals(
      Set.of(user, seller),
      Events.recipients("Order.Confirmed.v1", order, data)
    );
    assertThrows(IllegalArgumentException.class, () ->
      Events.recipients("Order.Confirmed.v1", user, data)
    );
  }
}
