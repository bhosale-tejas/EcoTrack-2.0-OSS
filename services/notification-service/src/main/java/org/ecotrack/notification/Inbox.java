package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class Inbox {

  @Value("${NOTIFICATION_SMTP_ENABLED:false}")
  boolean smtp;

  @Value("${NOTIFICATION_WEB_PUSH:false}")
  boolean web;

  String provider(String channel) {
    return channel.equals("EMAIL")
      ? smtp
        ? "SMTP"
        : "LOCAL"
      : web
        ? "WEB"
        : "LOCAL";
  }

  Store storage() {
    return store;
  }

  final Store store;
  final JdbcTemplate db;
  final String start, end, zone;

  Inbox(
    Store store,
    @Value("${notification.start:22:00}") String start,
    @Value("${notification.end:07:00}") String end,
    @Value("${notification.zone:Asia/Kolkata}") String zone
  ) {
    this.store = store;
    db = store.db;
    this.start = start;
    this.end = end;
    this.zone = zone;
  }

  record Pref(
    String channel,
    boolean enabled,
    String zone,
    String starts,
    String ends,
    String locale
  ) {}

  Pref pref(UUID user, String channel) {
    return db
      .query(
        "SELECT * FROM preference WHERE recipient=? AND channel=?",
        (r, i) ->
          new Pref(
            channel,
            r.getBoolean("enabled"),
            r.getString("zone"),
            r.getString("starts"),
            r.getString("ends"),
            r.getString("locale")
          ),
        bin(user),
        channel
      )
      .stream()
      .findFirst()
      .orElse(new Pref(channel, false, zone, start, end, "en"));
  }

  static Instant eligible(Instant now, Pref p) {
    var at = now.atZone(ZoneId.of(p.zone));
    var t = at.toLocalTime();
    var from = LocalTime.parse(p.starts);
    var to = LocalTime.parse(p.ends);
    if (from.equals(to)) return now;
    boolean overnight = from.isAfter(to);
    boolean quiet = overnight
      ? !t.isBefore(from) || t.isBefore(to)
      : !t.isBefore(from) && t.isBefore(to);
    return quiet
      ? at
          .toLocalDate()
          .plusDays(overnight && !t.isBefore(from) ? 1 : 0)
          .atTime(to)
          .atZone(at.getZone())
          .toInstant()
      : now;
  }

  static boolean security(String k) {
    return k.startsWith("Identity.");
  }

  boolean permitted(UUID u, String k, Pref p) {
    if (p.channel.equals("EMAIL")) return p.enabled || security(k);
    return (
      p.enabled &&
      db.queryForObject(
        "SELECT COUNT(*) FROM subscription WHERE recipient=?",
        Integer.class,
        bin(u)
      ) > 0
    );
  }

  record Edition(byte[] id, String content) {}

  Edition edition(String kind, String locale) {
    return db
      .query(
        "SELECT id,content FROM template_revision WHERE kind=? AND locale=? ORDER BY revision DESC LIMIT 1",
        (r, i) -> new Edition(r.getBytes(1), r.getString(2)),
        kind,
        locale
      )
      .getFirst();
  }

  @Transactional
  public void accept(UUID event, String kind, Set<UUID> users, String suffix) {
    store.lock();
    if (
      !db
        .queryForList("SELECT event_id FROM inbox WHERE event_id=?", bin(event))
        .isEmpty()
    ) return;
    db.update("INSERT INTO inbox(event_id,kind) VALUES(?,?)", bin(event), kind);
    for (var u : users) {
      var id = bin(UUID.randomUUID());
      var email = pref(u, "EMAIL");
      String extra = suffix;
      if (kind.equals("DIGEST")) extra =
        " · " +
        db.queryForObject(
          "SELECT COUNT(*) FROM notification WHERE recipient=? AND deleted=false AND read_at IS NULL",
          Integer.class,
          bin(u)
        );
      db.update(
        "INSERT INTO notification(id,recipient,event_ref,title,body,context_text) VALUES(?,?,?,?,?,?)",
        id,
        bin(u),
        bin(event),
        kind,
        edition(kind, email.locale).content + extra,
        extra
      );
      for (var p : List.of(email, pref(u, "PUSH"))) {
        if (!permitted(u, kind, p)) continue;
        var now = Instant.now();
        var due = security(kind) ? now : eligible(now, p);
        db.update(
          "INSERT INTO delivery(id,notification_id,template_revision_id,channel,state,next_attempt,provider,subscription_ref) VALUES(?,?,?,?,'QUEUED',?,?,(SELECT id FROM subscription WHERE recipient=?))",
          bin(UUID.randomUUID()),
          id,
          edition(kind, p.locale).id,
          p.channel,
          ts(due),
          provider(p.channel),
          bin(u)
        );
      }
    }
  }
}
