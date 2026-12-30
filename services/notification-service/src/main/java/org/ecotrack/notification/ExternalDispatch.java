package org.ecotrack.notification;

import static org.ecotrack.notification.Providers.Result;
import static org.ecotrack.notification.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class ExternalDispatch {

  final Inbox inbox;
  final JdbcTemplate db;
  final Providers providers;
  final TransactionTemplate tx;

  ExternalDispatch(Inbox inbox, Providers providers, TransactionTemplate tx) {
    this.inbox = inbox;
    this.providers = providers;
    this.tx = tx;
    db = inbox.storage().db;
  }

  record Job(
    byte[] id,
    byte[] user,
    String channel,
    String provider,
    int attempt,
    String kind,
    boolean deleted,
    String text,
    byte[] subscription,
    String encrypted
  ) {}

  @Scheduled(fixedDelay = 2000, scheduler = "externalScheduler")
  public void drain() {
    for (int i = 0; i < 10; i++) {
      Job j = tx.execute(t -> claim(Instant.now()));
      if (j == null) return;
      Result result = j.channel.equals("EMAIL")
        ? providers.email(uuid(j.user), j.text)
        : providers.push(j.user, j.encrypted);
      tx.executeWithoutResult(t -> finish(j, result, Instant.now()));
    }
  }

  Job claim(Instant now) {
    inbox.storage().lock();
    var jobs = db.query(
      """
      SELECT d.id,n.recipient,d.channel,d.provider,d.tries,n.title,n.deleted,t.content,n.context_text,d.subscription_ref,s.encrypted_details,d.state
      FROM delivery d JOIN notification n ON n.id=d.notification_id JOIN template_revision t ON t.id=d.template_revision_id
      LEFT JOIN subscription s ON s.id=d.subscription_ref AND s.recipient=n.recipient
      WHERE d.provider<>'LOCAL' AND d.next_attempt<=? ORDER BY d.next_attempt LIMIT 1 FOR UPDATE
      """,
      (r, i) ->
        new Job(
          r.getBytes(1),
          r.getBytes(2),
          r.getString(3),
          r.getString(4),
          r.getInt(5) + ("SENDING".equals(r.getString(12)) ? 0 : 1),
          r.getString(6),
          r.getBoolean(7),
          r.getString(8) + Objects.toString(r.getString(9), ""),
          r.getBytes(10),
          r.getString(11)
        ),
      ts(now)
    );
    if (jobs.isEmpty()) return null;
    var j = jobs.getFirst();
    if (
      "SENDING".equals(
        db.queryForObject(
          "SELECT state FROM delivery WHERE id=?",
          String.class,
          j.id
        )
      )
    ) {
      finish(j, Result.UNKNOWN, now);
      return null;
    }
    var user = uuid(j.user);
    var pref = inbox.pref(user, j.channel);
    boolean mandatory = Inbox.security(j.kind);
    if (
      !j.provider.equals(inbox.provider(j.channel)) ||
      (!mandatory && j.deleted) ||
      !inbox.permitted(user, j.kind, pref) ||
      (j.channel.equals("PUSH") && j.encrypted == null)
    ) {
      db.update(
        "UPDATE delivery SET state='CANCELLED',outcome='DISABLED',next_attempt=NULL WHERE id=?",
        j.id
      );
      return null;
    }
    var due = mandatory ? now : Inbox.eligible(now, pref);
    if (due.isAfter(now)) {
      db.update("UPDATE delivery SET next_attempt=? WHERE id=?", ts(due), j.id);
      return null;
    }
    db.update(
      "UPDATE delivery SET state='SENDING',tries=?,next_attempt=? WHERE id=?",
      j.attempt,
      ts(now.plusSeconds(120)),
      j.id
    );
    db.update(
      "INSERT INTO attempt(delivery_id,ordinal,result) VALUES(?,?,'SENDING')",
      j.id,
      j.attempt
    );
    return j;
  }

  void finish(Job j, Result result, Instant now) {
    inbox.storage().lock();
    if (
      db.update(
        "UPDATE attempt SET result=? WHERE delivery_id=? AND ordinal=? AND result='SENDING'",
        result.name(),
        j.id,
        j.attempt
      ) == 0
    ) return;
    if (result == Result.EXPIRED) db.update(
      "DELETE FROM subscription WHERE id=? AND recipient=?",
      j.subscription,
      j.user
    );
    String[] delays = db
      .queryForObject(
        "SELECT delays FROM configuration ORDER BY revision DESC LIMIT 1",
        String.class
      )
      .split(",");
    boolean retry = result == Result.TRANSIENT && j.attempt <= delays.length;
    db.update(
      "UPDATE delivery SET state=?,outcome=?,next_attempt=? WHERE id=?",
      result == Result.ACCEPTED ? "ACCEPTED" : retry ? "RETRY" : "DEAD",
      result.name(),
      retry
        ? ts(now.plusSeconds(60L * Integer.parseInt(delays[j.attempt - 1])))
        : null,
      j.id
    );
  }
}
