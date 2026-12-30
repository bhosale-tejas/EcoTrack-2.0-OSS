package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/notification")
class Notifications {

  final Inbox inbox;
  final Access access;
  final JdbcTemplate db;
  final MockPush push;
  final Store store;

  Notifications(Inbox inbox, Access access, MockPush push) {
    this.inbox = inbox;
    this.access = access;
    this.db = inbox.storage().db;
    this.push = push;
    store = inbox.storage();
  }

  UUID user() {
    return access.actor().id();
  }

  record Item(
    UUID notificationId,
    String title,
    String body,
    Instant createdAt,
    boolean read
  ) {}

  record Page(List<?> items, String nextCursor) {}

  @GetMapping("/notifications")
  Page list(
    @RequestParam(defaultValue = "20") int limit,
    @RequestParam(required = false) UUID cursor
  ) {
    check(limit > 0 && limit <= 100);
    long before = cursor == null ? Long.MAX_VALUE : sequence(cursor);
    var items = db.query(
      "SELECT id,title,body,created_at,read_at FROM notification WHERE recipient=? AND deleted=false AND seq<? ORDER BY seq DESC LIMIT ?",
      (r, i) ->
        new Item(
          uuid(r.getBytes(1)),
          r.getString(2),
          r.getString(3),
          r.getTimestamp(4).toInstant(),
          r.getTimestamp(5) != null
        ),
      bin(user()),
      before,
      limit + 1
    );
    return new Page(
      items.stream().limit(limit).toList(),
      items.size() > limit
        ? items.get(limit - 1).notificationId.toString()
        : null
    );
  }

  long sequence(UUID id) {
    var ids = db.queryForList(
      "SELECT seq FROM notification WHERE id=? AND recipient=?",
      Long.class,
      bin(id),
      bin(user())
    );
    visible(!ids.isEmpty());
    return ids.getFirst();
  }

  record Read(Boolean read) {}

  @Transactional
  @PatchMapping("/notifications/{id}")
  Map<String, ?> mark(@PathVariable UUID id, @RequestBody Read body) {
    check(body.read != null);
    return store.once(access.actor(), body, () -> {
      sequence(id);
      visible(
        !db
          .queryForList(
            "SELECT id FROM notification WHERE id=? AND deleted=false",
            bin(id)
          )
          .isEmpty()
      );
      db.update(
        "UPDATE notification SET read_at=? WHERE id=? AND recipient=?",
        body.read ? ts(Instant.now()) : null,
        bin(id),
        bin(user())
      );
      return Map.of("notificationId", id);
    });
  }

  @Transactional
  @DeleteMapping("/notifications/{id}")
  Map<String, ?> remove(@PathVariable UUID id) {
    return store.once(access.actor(), id, () -> {
      visible(
        db.update(
          "UPDATE notification SET deleted=true WHERE id=? AND recipient=? AND deleted=false",
          bin(id),
          bin(user())
        ) == 1
      );
      return Map.of("notificationId", id);
    });
  }

  @GetMapping(value = "/stream", produces = "text/event-stream")
  SseEmitter stream(
    @RequestHeader("Authorization") String token,
    @RequestHeader(value = "Last-Event-ID", required = false) UUID last,
    @RequestParam(required = false) UUID after
  ) throws java.io.IOException {
    long seq =
      last != null ? sequence(last) : after == null ? 0 : sequence(after);
    var viewer = access.actor();
    var stream = new SseEmitter(30000L);
    stream.send(SseEmitter.event().reconnectTime(1500).comment("connected"));
    var closed = new java.util.concurrent.atomic.AtomicBoolean();
    stream.onCompletion(() -> closed.set(true));
    stream.onTimeout(() -> closed.set(true));
    Thread.startVirtualThread(() -> {
      long position = seq;
      try {
        for (int tick = 0; tick < 12 && !closed.get(); tick++) {
          if (!viewer.equals(access.lookup(token))) break;
          var rows = db.query(
            "SELECT seq,id,created_at FROM notification WHERE recipient=? AND deleted=false AND seq>? ORDER BY seq LIMIT 50",
            (r, i) ->
              new Update(
                r.getLong(1),
                uuid(r.getBytes(2)),
                r.getTimestamp(3).toInstant()
              ),
            bin(viewer.id()),
            position
          );
          for (var row : rows) {
            stream.send(
              SseEmitter.event()
                .id(row.id.toString())
                .name("notification.v1")
                .data(
                  Map.of(
                    "notificationId",
                    row.id,
                    "createdAt",
                    row.created.toString()
                  )
                )
            );
            position = row.seq;
          }
          if (rows.isEmpty()) stream.send(SseEmitter.event().comment("active"));
          Thread.sleep(1500);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } catch (java.io.IOException | RuntimeException unavailable) {
        closed.set(true);
      } finally {
        stream.complete();
      }
    });
    return stream;
  }

  record Update(long seq, UUID id, Instant created) {}

  @Transactional
  @PostMapping("/subscriptions")
  Map<String, ?> subscribe(@RequestBody MockPush.Subscription body) {
    return store.once(access.actor(), body, () ->
      Map.of("subscriptionId", push.subscribe(user(), body))
    );
  }

  @Transactional
  @DeleteMapping("/subscriptions/{id}")
  Map<String, ?> unsubscribe(@PathVariable UUID id) {
    return store.once(access.actor(), id, () -> {
      visible(
        db.update(
          "DELETE FROM subscription WHERE recipient=? AND id=?",
          bin(user()),
          bin(id)
        ) == 1
      );
      return Map.of("subscriptionId", id);
    });
  }

  record Hours(String zone, String start, String end) {}

  record Preference(
    String channel,
    Boolean enabled,
    Hours quietHours,
    String locale
  ) {}

  @GetMapping("/preferences")
  Map<String, ?> preferences() {
    var ids = db.query(
      "SELECT id FROM subscription WHERE recipient=?",
      (r, i) -> uuid(r.getBytes(1)).toString(),
      bin(user())
    );
    return Map.of(
      "items",
      List.of(inbox.pref(user(), "EMAIL"), inbox.pref(user(), "PUSH")),
      "subscription",
      ids.isEmpty() ? "" : ids.getFirst(),
      "vapidPublicKey",
      push.publicKey,
      "webPush",
      push.web,
      "smtp",
      inbox.provider("EMAIL").equals("SMTP")
    );
  }

  static String clock(String s) {
    check(s != null && s.matches("[0-9]{2}:[0-9]{2}"));
    return LocalTime.parse(s).toString();
  }

  @Transactional
  @PutMapping("/preferences")
  Map<String, ?> update(@RequestBody Preference p) {
    check(
      p.channel != null &&
        List.of("EMAIL", "PUSH").contains(p.channel) &&
        p.enabled != null &&
        p.quietHours != null
    );
    var h = p.quietHours;
    var locale = p.locale == null ? "en" : p.locale;
    check(
      List.of("en", "hi", "mr").contains(locale) &&
        h.zone != null &&
        ZoneId.getAvailableZoneIds().contains(h.zone)
    );
    return store.once(access.actor(), p, () -> {
      var id = UUID.randomUUID();
      db.update(
        "DELETE FROM preference WHERE recipient=? AND channel=?",
        bin(user()),
        p.channel
      );
      db.update(
        "INSERT INTO preference VALUES(?,?,?,?,?,?,?,?)",
        bin(id),
        bin(user()),
        p.channel,
        p.enabled,
        h.zone,
        clock(h.start),
        clock(h.end),
        locale
      );
      return Map.of("preferenceId", id);
    });
  }

  record Reminder(String kind, Instant schedule) {}

  static void schedule(Instant t) {
    check(
      t != null &&
        t.isAfter(Instant.now()) &&
        t.isBefore(Instant.now().plus(Duration.ofDays(366)))
    );
  }

  @Transactional
  @PostMapping("/reminders")
  Map<String, ?> reminder(@RequestBody Reminder body) {
    return store.once(access.actor(), body, () -> {
      schedule(body.schedule);
      check("REMINDER".equals(body.kind) || "DIGEST".equals(body.kind));
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO reminder(id,recipient,kind,schedule) VALUES(?,?,?,?)",
        bin(id),
        bin(user()),
        body.kind,
        ts(body.schedule)
      );
      return Map.of("reminderId", id);
    });
  }

  @GetMapping("/mailbox")
  Map<String, ?> mailbox() {
    return Map.of(
      "items",
      db.query(
        "SELECT content FROM mailbox WHERE recipient=?",
        (r, i) -> r.getString(1),
        bin(user())
      )
    );
  }
}
