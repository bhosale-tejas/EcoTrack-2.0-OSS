package org.ecotrack.ecomate;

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
      return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(data)
      );
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static String correlation() {
    return Objects.requireNonNullElseGet(MDC.get("correlationId"), () ->
      UUID.randomUUID().toString()
    );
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
    db.queryForObject(
      "SELECT id FROM eco_lock WHERE id=1 FOR UPDATE",
      Integer.class
    );
  }

  void audit(UUID actor, String action, UUID target) {
    db.update(
      "INSERT INTO eco_audit(actor,action_name,target) VALUES(?,?,?)",
      bin(actor),
      action,
      bin(target)
    );
  }

  Map<String, ?> once(
    Access.Actor actor,
    Object body,
    Supplier<Map<String, ?>> work
  ) {
    String key = request.getHeader("Idempotency-Key");
    check(key != null && key.length() >= 1 && key.length() <= 191);
    var k = bin(
      UUID.nameUUIDFromBytes(
        key.getBytes(java.nio.charset.StandardCharsets.UTF_8)
      )
    );
    var fingerprint = digest(
      json.writeValueAsBytes(
        List.of(request.getRequestURI(), actor.role(), body)
      )
    );
    lock();
    var old = db.queryForList(
      "SELECT digest,result FROM receipt WHERE owner_ref=? AND request_id=?",
      bin(actor.id()),
      k
    );
    if (!old.isEmpty()) {
      state(fingerprint.equals(old.getFirst().get("digest")));
      return json.readValue((String) old.getFirst().get("result"), Map.class);
    }
    var result = work.get();
    db.update(
      "INSERT INTO receipt(owner_ref,request_id,digest,result) VALUES(?,?,?,?)",
      bin(actor.id()),
      k,
      fingerprint,
      json.writeValueAsString(result)
    );
    return result;
  }
}
