package org.ecotrack.commerce;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.*;
import java.security.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Component
class Store {

  final JdbcTemplate db;
  private final JsonMapper json;
  private final HttpServletRequest request;

  Store(JdbcTemplate db, JsonMapper json, HttpServletRequest request) {
    this.db = db;
    this.json = json;
    this.request = request;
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

  static String correlation() {
    return Objects.requireNonNullElseGet(MDC.get("correlationId"), () -> UUID.randomUUID().toString());
  }

  static void check(boolean ok) {
    if (!ok) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
  }

  static void state(boolean ok) {
    if (!ok) throw new ResponseStatusException(HttpStatus.CONFLICT);
  }

  static void visible(boolean ok) {
    if (!ok) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
  }

  static Timestamp ts(Instant t) {
    return Timestamp.from(t);
  }

  void lock() {
    db.queryForObject("SELECT id FROM market_lock WHERE id=1 FOR UPDATE", Integer.class);
  }

  void audit(UUID actor, String action, UUID id, String reason) {
    db.update(
      "INSERT INTO audit_log(actor,operation,target,reason,correlation_id) VALUES(?,?,?,?,?)",
      bin(actor),
      action,
      bin(id),
      reason,
      correlation()
    );
  }

  Map<String, ?> once(Access.Actor actor, Object body, Supplier<Map<String, ?>> work) {
    return requestResult(actor, body, Objects.requireNonNull(work));
  }

  // Preflight before remote I/O. The final once() always checks again under lock.
  Map<String, ?> previous(Access.Actor actor, Object body) {
    return requestResult(actor, body, null);
  }

  private Map<String, ?> requestResult(Access.Actor actor, Object body, Supplier<Map<String, ?>> work) {
    String key = request.getHeader("Idempotency-Key"),
      op = request.getMethod() + " " + request.getRequestURI();
    check(key != null && !key.isBlank() && key.length() <= 191 && op.length() <= 191);
    String hash = digest(json.writeValueAsBytes(key)),
      fingerprint = digest(json.writeValueAsBytes(List.of(actor.role(), body)));
    if (work != null) lock();
    var old = db.queryForList(
      "SELECT * FROM request_key WHERE actor=? AND operation=? AND key_hash=?",
      bin(actor.id()),
      op,
      hash
    );
    if (!old.isEmpty()) {
      state(fingerprint.equals(old.getFirst().get("request_hash")));
      return json.readValue((String) old.getFirst().get("result_json"), Map.class);
    }
    if (work == null) return null;
    var result = work.get();
    db.update(
      "INSERT INTO request_key VALUES(?,?,?,?,?)",
      bin(actor.id()),
      op,
      hash,
      fingerprint,
      json.writeValueAsString(result)
    );
    return result;
  }

  void event(UUID id, String name, Map<String, ?> data) {
    String type = name + ".v1",
      correlation = correlation();
    var eid = UUID.randomUUID();
    long sequence =
      db.queryForObject("SELECT COUNT(*) FROM outbox WHERE aggregate_ref=?", Long.class, bin(id)) + 1;
    var payload = Map.of(
      "eventId",
      eid,
      "type",
      type,
      "aggregateId",
      id,
      "correlationId",
      correlation,
      "occurredAt",
      Instant.now(),
      "sequence",
      sequence,
      "data",
      data
    );
    db.update(
      "INSERT INTO outbox(id,aggregate_ref,sequence_no,event_type,payload,correlation_id) VALUES(?,?,?,?,?,?)",
      bin(eid),
      bin(id),
      sequence,
      type,
      json.writeValueAsString(payload),
      correlation
    );
  }
}
