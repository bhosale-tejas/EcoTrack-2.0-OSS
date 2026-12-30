package org.ecotrack.community;

import static org.ecotrack.community.Store.*;

import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class Space {

  final Store store;
  final Access access;
  final JdbcTemplate db;

  Space(Store store, Access access) {
    this.store = store;
    this.access = access;
    this.db = store.db;
  }

  UUID citizen() {
    access.actor().require("CITIZEN");
    return access.actor().id();
  }

  UUID admin(String right) {
    access.actor().require("community." + right);
    return access.actor().id();
  }

  static void permit(boolean ok) {
    if (!ok) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
  }

  static String clean(String s, int length) {
    check(
      s != null &&
        !s.isBlank() &&
        s.length() <= length &&
        !s.matches("(?s).*[<>\\p{Cc}&&[^\\n\\r\\t]].*")
    );
    return s.strip();
  }

  static UUID ref(Map<String, Object> row, String col) {
    return row.get(col) == null ? null : uuid((byte[]) row.get(col));
  }

  Map<String, Object> row(String sql, Object... args) {
    var rows = db.queryForList(sql, args);
    visible(!rows.isEmpty());
    return rows.getFirst();
  }

  boolean exists(String sql, Object... args) {
    return !db.queryForList(sql, args).isEmpty();
  }

  String handle(UUID id) {
    return "eco" + id.toString().replace("-", "").substring(0, 12);
  }

  Map<String, ?> write(Object dto, Supplier<Map<String, ?>> fn) {
    var a = access.actor();
    return store.once(a, dto, () -> {
      if (
        a.role().equals("CITIZEN") &&
        !exists("SELECT 1 FROM profile_ref WHERE account_ref=?", bin(a.id()))
      ) db.update(
        "INSERT INTO profile_ref VALUES(?,?)",
        bin(a.id()),
        handle(a.id())
      );
      return fn.get();
    });
  }

  void audit(UUID id, String op, String reason) {
    db.update(
      "INSERT INTO community_audit(actor,target,operation,reason) VALUES(?,?,?,?)",
      bin(access.actor().id()),
      bin(id),
      op,
      clean(reason, 190)
    );
  }

  String role(UUID group, UUID actor) {
    var roles = db.queryForList(
      "SELECT member_role FROM membership WHERE group_id=? AND member_ref=?",
      String.class,
      bin(group),
      bin(actor)
    );
    return roles.isEmpty() ? "NONE" : roles.getFirst();
  }

  boolean member(UUID group, UUID actor) {
    return Set.of("OWNER", "MODERATOR", "MEMBER").contains(role(group, actor));
  }

  boolean manager(UUID group, UUID actor) {
    return Set.of("OWNER", "MODERATOR").contains(role(group, actor));
  }

  boolean allowed(UUID group, UUID actor) {
    return (
      group == null ||
      member(group, actor) ||
      exists(
        "SELECT 1 FROM community_group WHERE id=? AND visibility='PUBLIC'",
        bin(group)
      )
    );
  }

  static byte[] key(UUID id) {
    return id == null ? null : bin(id);
  }

  boolean readable(UUID id, UUID actor) {
    return exists(
      "SELECT 1 FROM post p LEFT JOIN community_group g ON p.group_id=g.id LEFT JOIN membership m ON m.group_id=g.id AND m.member_ref=? WHERE p.id=? AND p.hidden=FALSE AND p.archived=FALSE AND (p.group_id IS NULL OR g.visibility='PUBLIC' OR m.member_role IN ('OWNER','MEMBER','MODERATOR'))",
      bin(actor),
      bin(id)
    );
  }

  void view(UUID id) {
    visible(readable(id, citizen()));
  }

  void interact(UUID id) {
    view(id);
    var g = ref(
      row("SELECT group_id FROM post WHERE id=?", bin(id)),
      "group_id"
    );
    permit(g == null || member(g, citizen()));
  }

  void signal(UUID id, String body) {
    String word = db.queryForObject(
      "SELECT keyword FROM moderation_config ORDER BY revision DESC LIMIT 1",
      String.class
    );
    if (body.toLowerCase(Locale.ROOT).contains(word)) db.update(
      "INSERT INTO moderation_case(id,resource,reason,ai_signal,snapshot) VALUES(?,?,'Mock keyword match','MOCK_REVIEW',?)",
      bin(UUID.randomUUID()),
      bin(id),
      body
    );
  }
}
