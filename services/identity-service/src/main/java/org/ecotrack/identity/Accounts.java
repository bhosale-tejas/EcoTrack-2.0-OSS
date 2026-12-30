package org.ecotrack.identity;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
class Accounts {

  record Account(UUID id, String email, String hash, String name, boolean verified, long version) {}

  final JdbcTemplate db;
  final JsonMapper json;

  Accounts(JdbcTemplate db, JsonMapper json) {
    this.db = db;
    this.json = json;
  }

  static byte[] bin(UUID id) {
    return ByteBuffer.allocate(16)
      .putLong(id.getMostSignificantBits())
      .putLong(id.getLeastSignificantBits())
      .array();
  }

  static UUID uuid(byte[] data) {
    var b = ByteBuffer.wrap(data);
    return new UUID(b.getLong(), b.getLong());
  }

  static String digest(byte[] data) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static String hash(String value) {
    return digest(value.getBytes(StandardCharsets.UTF_8));
  }

  static String email(String value) {
    return value.strip().toLowerCase(Locale.ROOT);
  }

  static ResponseStatusException deny() {
    return new ResponseStatusException(HttpStatus.FORBIDDEN);
  }

  static void check(boolean valid) {
    if (!valid) throw new IllegalArgumentException();
  }

  static String correlation() {
    return Objects.requireNonNullElseGet(MDC.get("correlationId"), () -> UUID.randomUUID().toString());
  }

  Optional<Account> find(String email, boolean lock) {
    return db
      .query(
        "SELECT * FROM account WHERE email=?" + (lock ? " FOR UPDATE" : ""),
        (r, i) ->
          new Account(
            uuid(r.getBytes("id")),
            r.getString("email"),
            r.getString("password_hash"),
            r.getString("display_name"),
            r.getTimestamp("verified") != null,
            r.getLong("version")
          ),
        email(email)
      )
      .stream()
      .findFirst();
  }

  boolean allowed(Account a) {
    return (
      a.verified &&
      db.queryForObject(
        "SELECT COUNT(*) FROM account_limit WHERE account_id=? AND expires>?",
        Integer.class,
        bin(a.id),
        Timestamp.from(Instant.now())
      ) == 0
    );
  }

  List<String> roles(UUID id) {
    return db.queryForList(
      "SELECT role_name FROM role_grant WHERE account_id=? ORDER BY role_name",
      String.class,
      bin(id)
    );
  }

  List<String> permissions(UUID id, String role) {
    return db.queryForList(
      """
      SELECT permission FROM permission_grant p JOIN role_grant g ON g.id=p.role_grant_id
      WHERE g.account_id=? AND g.role_name=?
      """,
      String.class,
      bin(id),
      role
    );
  }

  void audit(UUID actor, String action, UUID target, String reason) {
    audit(actor, action, target, reason, null, null);
  }

  void audit(UUID actor, String action, UUID target, String reason, String prior, String next) {
    db.update(
      "INSERT INTO audit_record(id,actor,action_name,resource_id,reason,correlation_id,prior_state,next_state) VALUES(?,?,?,?,?,?,?,?)",
      bin(UUID.randomUUID()),
      bin(actor),
      action,
      bin(target),
      reason,
      correlation(), prior, next
    );
  }

  void event(UUID id, String type, Map<String, Object> data) {
    db.update("UPDATE account SET version=version+1 WHERE id=?", bin(id));
    var seq = db.queryForObject("SELECT version FROM account WHERE id=?", Long.class, bin(id));
    var event = UUID.randomUUID();
    var correlation = correlation();
    var payload = Map.of(
      "eventId",
      event,
      "type",
      type,
      "occurredAt",
      Instant.now().toString(),
      "aggregateId",
      id,
      "sequence",
      seq,
      "correlationId",
      correlation,
      "data",
      data
    );
    db.update(
      "INSERT INTO outbox(id,aggregate_ref,sequence_no,event_type,payload,correlation_id) VALUES(?,?,?,?,?,?)",
      bin(event),
      bin(id),
      seq,
      type,
      json.writeValueAsString(payload),
      correlation
    );
  }

  UUID grant(UUID actor, UUID target, String role, String reason) {
    db.queryForObject("SELECT version FROM account WHERE id=? FOR UPDATE", Long.class, bin(target));
    var found = db.queryForList(
      "SELECT id FROM role_grant WHERE account_id=? AND role_name=?",
      byte[].class,
      bin(target),
      role
    );
    if (!found.isEmpty()) return uuid(found.getFirst());
    var id = UUID.randomUUID();
    db.update("INSERT INTO role_grant VALUES(?,?,?,?)", bin(id), bin(target), role, bin(actor));
    audit(actor, "grant." + role, target, reason, "ABSENT", role);
    event(target, "Identity.RoleGranted.v1", Map.of("accountId", target, "role", role));
    return id;
  }
}
