package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/notification")
@Transactional
class Operations {

  final Access access;
  final Store store;
  final JdbcTemplate db;

  Operations(Access access, Store store) {
    this.access = access;
    this.store = store;
    db = store.db;
  }

  static final UUID CONFIG = new UUID(0, 1);

  void manage() {
    access.actor().require("notification.manage");
  }

  static String text(String s, int size) {
    check(
      s != null &&
        !s.isBlank() &&
        s.length() <= size &&
        !s.matches("(?s).*[<>\\p{Cc}].*")
    );
    return s.strip();
  }

  record Template(String locale, String kind, String text) {}

  record Audience(List<UUID> accountIds) {}

  record Broadcast(Audience audience, String text, Instant schedule) {}

  record Settings(List<Integer> minutes) {}

  record Config(int revision, Settings settings, String reason) {}

  @PostMapping("/templates")
  Map<String, ?> template(@RequestBody Template t) {
    manage();
    return store.once(access.actor(), t, () -> {
      var revision = db.queryForObject(
        "SELECT COALESCE(MAX(revision),0)+1 FROM template_revision WHERE kind=? AND locale=?",
        Integer.class,
        t.kind,
        t.locale
      );
      check(
        revision > 1 &&
          t.kind != null &&
          t.locale != null &&
          List.of("en", "hi", "mr").contains(t.locale) &&
          (Events.routes.containsKey(t.kind) ||
            List.of("DIGEST", "BROADCAST", "REMINDER").contains(t.kind))
      );
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO template_revision VALUES(?,?,?,?,?,?)",
        bin(id),
        t.kind,
        t.locale,
        revision,
        text(t.text, 500),
        bin(access.actor().id())
      );
      return Map.of("templateId", id);
    });
  }

  @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
  @PostMapping("/broadcasts")
  Map<String, ?> broadcast(@RequestBody Broadcast b) {
    access.actor().require("notification.broadcast");
    return store.once(access.actor(), b, () -> {
      Notifications.schedule(b.schedule);
      check(
        b.audience != null &&
          b.audience.accountIds != null &&
          !b.audience.accountIds.isEmpty() &&
          b.audience.accountIds.size() <= 100 &&
          b.audience.accountIds.stream().noneMatch(Objects::isNull)
      );
      var users = new LinkedHashSet<>(b.audience.accountIds);
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO broadcast VALUES(?,?,?,?,?)",
        bin(id),
        bin(access.actor().id()),
        users
          .stream()
          .map(u -> "\"" + u + "\"")
          .collect(java.util.stream.Collectors.joining(",", "[", "]")),
        ts(b.schedule),
        text(b.text, 1000)
      );
      for (var u : users)
        db.update(
          "INSERT INTO reminder(id,recipient,kind,schedule,broadcast_id) VALUES(?,?,'BROADCAST',?,?)",
          bin(UUID.randomUUID()),
          bin(u),
          ts(b.schedule),
          bin(id)
        );
      return Map.of("broadcastId", id);
    });
  }

  @PutMapping("/configuration/{id}")
  Map<String, ?> config(@PathVariable UUID id, @RequestBody Config c) {
    manage();
    return store.once(access.actor(), c, () -> {
      check(
        CONFIG.equals(id) &&
          c.settings != null &&
          c.settings.minutes != null &&
          c.settings.minutes.size() == 3
      );
      int prev = 0;
      for (Integer v : c.settings.minutes) {
        check(v != null && v > prev && v <= 1440);
        prev = v;
      }
      state(
        c.revision ==
          db.queryForObject(
            "SELECT MAX(revision)+1 FROM configuration",
            Integer.class
          )
      );
      db.update(
        "INSERT INTO configuration VALUES(?,?,?,?)",
        c.revision,
        String.join(
          ",",
          c.settings.minutes.stream().map(Object::toString).toList()
        ),
        bin(access.actor().id()),
        text(c.reason, 190)
      );
      db.update(
        "INSERT INTO policy_history(actor,target,revision,old_value,new_value,reason_ref) VALUES(?,?,?,?,?,?)",
        Store.bin(access.actor().id()),
        Store.bin(id),
        c.revision,
        db.queryForObject(
          "SELECT delays FROM configuration WHERE revision=?",
          String.class,
          c.revision - 1
        ),
        c.settings.minutes.toString(),
        Store.digest(c.reason.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      );
      return Map.of("revision", c.revision);
    });
  }

  @GetMapping("/management")
  Map<String, ?> stats() {
    manage();
    Map<String, Integer> counts = new TreeMap<>();
    db.query("SELECT state,COUNT(*) FROM delivery GROUP BY state", r -> {
      counts.put(r.getString(1), r.getInt(2));
    });
    for (String col : List.of(
      "notification",
      "attempt",
      "broadcast",
      "rejected"
    ))
      counts.put(
        col,
        db.queryForObject("SELECT COUNT(*) FROM " + col, Integer.class)
      );
    counts.put(
      "read",
      db.queryForObject(
        "SELECT COUNT(*) FROM notification WHERE read_at IS NOT NULL",
        Integer.class
      )
    );
    return Map.of(
      "metrics",
      counts,
      "templates",
      db.query(
        "SELECT kind,locale,MAX(revision) FROM template_revision GROUP BY kind,locale ORDER BY kind,locale",
        (r, i) ->
          Map.of(
            "kind",
            r.getString(1),
            "locale",
            r.getString(2),
            "revision",
            r.getInt(3)
          )
      ),
      "id",
      CONFIG,
      "revision",
      db.queryForObject(
        "SELECT MAX(revision) FROM configuration",
        Integer.class
      ),
      "minutes",
      db.queryForObject(
        "SELECT delays FROM configuration ORDER BY revision DESC LIMIT 1",
        String.class
      )
    );
  }

  record Job(
    UUID notificationId,
    String channel,
    String status,
    int attempts,
    String nextAttempt,
    String provider,
    String outcome
  ) {}

  @GetMapping("/deliveries")
  Notifications.Page jobs(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "20") int limit
  ) {
    manage();
    check(limit > 0 && limit <= 100 && cursor >= 0);
    var items = db.query(
      "SELECT notification_id,channel,state,tries,next_attempt,provider,COALESCE(outcome,state) FROM delivery ORDER BY (state='DEAD') DESC,id LIMIT ? OFFSET ?",
      (r, i) ->
        new Job(
          uuid(r.getBytes(1)),
          r.getString(2),
          r.getString(3),
          r.getInt(4),
          r.getTimestamp(5) == null
            ? ""
            : r.getTimestamp(5).toInstant().toString(),
          r.getString(6),
          r.getString(7)
        ),
      limit + 1,
      cursor
    );
    return new Notifications.Page(
      items.stream().limit(limit).toList(),
      items.size() > limit ? String.valueOf(cursor + limit) : null
    );
  }

  @GetMapping("/configuration/history")
  Map<String, ?> policyHistory() {
    access.actor().require("notification.manage");
    return Map.of(
      "history",
      db.query(
        "SELECT * FROM policy_history ORDER BY seq DESC LIMIT 100",
        (row, index) ->
          Map.of(
            "actor",
            Store.uuid(row.getBytes("actor")),
            "target",
            Store.uuid(row.getBytes("target")),
            "revision",
            row.getInt("revision"),
            "before",
            row.getString("old_value"),
            "after",
            row.getString("new_value"),
            "changed",
            row.getTimestamp("changed").toInstant()
          )
      )
    );
  }
}
