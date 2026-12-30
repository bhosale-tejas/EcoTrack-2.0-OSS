package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

interface ChannelAdapter {
  String submit(byte[] id, byte[] user, String body);
}

@Component
class LocalEmail implements ChannelAdapter {

  final JdbcTemplate db;

  LocalEmail(JdbcTemplate db) {
    this.db = db;
  }

  public String submit(byte[] id, byte[] user, String body) {
    db.update("INSERT INTO mailbox VALUES(?,?,?)", id, user, body);
    return "mailbox-" + uuid(id);
  }
}

@Component
@EnableScheduling
class Dispatch {

  @org.springframework.context.annotation.Bean
  static org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler externalScheduler() {
    var scheduler =
      new org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler();
    scheduler.setPoolSize(3);
    return scheduler;
  }

  final Inbox inbox;
  final JdbcTemplate db;
  final LocalEmail mail;
  final MockPush push;
  final int failures;

  Dispatch(
    Inbox inbox,
    LocalEmail mail,
    MockPush push,
    @Value("${notification.mock.failures:0}") int failures
  ) {
    this.inbox = inbox;
    db = inbox.storage().db;
    this.mail = mail;
    this.push = push;
    this.failures = failures;
  }

  @Transactional
  @Scheduled(fixedDelay = 1500)
  public void tick() {
    run(Instant.now());
  }

  void run(Instant now) {
    inbox.storage().lock();
    db.query(
      "SELECT r.id,r.recipient,r.kind,b.content FROM reminder r LEFT JOIN broadcast b ON b.id=r.broadcast_id WHERE sent=false AND r.schedule<=? ORDER BY r.schedule LIMIT 50 FOR UPDATE",
      r -> {
        var id = r.getBytes(1);
        inbox.accept(
          uuid(id),
          r.getString(3),
          Set.of(uuid(r.getBytes(2))),
          r.getString(4) == null ? "" : " · " + r.getString(4)
        );
        db.update("UPDATE reminder SET sent=true WHERE id=?", id);
      },
      ts(now)
    );
    var delays = db
      .queryForObject(
        "SELECT delays FROM configuration ORDER BY revision DESC LIMIT 1",
        String.class
      )
      .split(",");
    db.query(
      "SELECT d.id,n.recipient,n.title,n.context_text,n.deleted,d.channel,d.tries,t.content FROM delivery d JOIN notification n ON n.id=d.notification_id JOIN template_revision t ON t.id=d.template_revision_id WHERE d.provider='LOCAL' AND d.next_attempt<=? ORDER BY d.next_attempt LIMIT 50 FOR UPDATE",
      r -> {
        byte[] id = r.getBytes(1),
          user = r.getBytes(2);
        var kind = r.getString(3);
        var channel = r.getString(6);
        var u = uuid(user);
        var pref = inbox.pref(u, channel);
        if (
          (r.getBoolean(5) && !Inbox.security(kind)) ||
          !inbox.permitted(u, kind, pref)
        ) {
          db.update(
            "UPDATE delivery SET state='CANCELLED',next_attempt=NULL WHERE id=?",
            id
          );
          return;
        }
        var due = Inbox.security(kind) ? now : Inbox.eligible(now, pref);
        if (due.isAfter(now)) {
          db.update(
            "UPDATE delivery SET next_attempt=? WHERE id=?",
            ts(due),
            id
          );
          return;
        }
        int attempt = r.getInt(7) + 1;
        String ref = null;
        if (attempt > failures) {
          ChannelAdapter adapter = channel.equals("EMAIL") ? mail : push;
          var extra = Objects.toString(r.getString(4), "");
          ref = adapter.submit(id, user, r.getString(8) + extra);
        }
        boolean retry = ref == null && attempt <= delays.length;
        db.update(
          "INSERT INTO attempt(delivery_id,ordinal,result,provider_ref) VALUES(?,?,?,?)",
          id,
          attempt,
          ref == null ? "TRANSIENT" : "ACCEPTED",
          ref
        );
        db.update(
          "UPDATE delivery SET tries=?,state=?,next_attempt=? WHERE id=?",
          attempt,
          ref != null ? "ACCEPTED" : retry ? "RETRY" : "DEAD",
          retry
            ? ts(now.plusSeconds(60L * Integer.parseInt(delays[attempt - 1])))
            : null,
          id
        );
      },
      ts(now)
    );
  }
}
