package org.ecotrack.carbon;

import static org.ecotrack.carbon.Footprint.*;
import static org.ecotrack.carbon.Store.*;

import java.math.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/carbon")
@Transactional
class Factors {

  private final Store store;
  private final Access access;

  Factors(Store store, Access access) {
    this.store = store;
    this.access = access;
  }

  static Factor read(ResultSet r) throws SQLException {
    return new Factor(
      uuid(r.getBytes("factor_ref")),
      r.getString("activity"),
      r.getString("region"),
      r.getString("unit"),
      r.getBigDecimal("coefficient"),
      r.getInt("revision"),
      r.getDate("effective").toLocalDate(),
      r.getString("source"),
      r.getString("methodology")
    );
  }

  static final String SELECT = "SELECT f.*,f.id AS factor_ref FROM factor f ";

  @GetMapping("/factors")
  Map<String, ?> list() {
    var actor = access.actor();
    if (!actor.role().equals("CITIZEN")) actor.require("carbon.manage");
    var items = store.db.query(
      SELECT + "ORDER BY activity,region DESC,revision DESC",
      (r, i) -> read(r)
    );
    if (actor.role().equals("CITIZEN")) return Map.of("items", items);
    var pending = Catalogue.FR.stream()
      .filter(f ->
        items.stream().noneMatch(p -> p.factorId().equals(f.factorId()))
      )
      .toList();
    return Map.of("items", items, "candidates", pending);
  }

  Factor effective(String name, LocalDate start, String region) {
    check("IN".equals(region) || "FR".equals(region));
    var rows = store.db.query(
      SELECT +
        "WHERE region=? AND activity=? AND effective<=? ORDER BY effective DESC LIMIT 1",
      (r, i) -> read(r),
      region,
      name,
      start
    );
    if (
      rows.isEmpty()
    ) throw new org.springframework.web.server.ResponseStatusException(
      org.springframework.http.HttpStatus.valueOf(422),
      "No applicable published factor"
    );
    var f = rows.getFirst();
    state(f.region().equals(region) && f.activity().equals(name));
    return f;
  }

  private Map<String, ?> publish(Factor f, Update body, UUID actor) {
    var input = body.settings();
    check(
      input != null &&
        input.coefficient() != null &&
        f.coefficient().compareTo(input.coefficient()) == 0 &&
        body.revision() == f.revision() &&
        f.effective().equals(input.effective()) &&
        f.source().equals(input.source()) &&
        f.methodology().equals(input.methodology())
    );
    String reason = clean(body.reason());
    state(
      store.db.queryForObject(
        "SELECT COALESCE(MAX(revision),0) FROM factor WHERE region=? AND activity=?",
        Integer.class,
        f.region(),
        f.activity()
      ) ==
        f.revision() - 1
    );
    store.db.update(
      "INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,author,reason) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
      bin(f.factorId()),
      f.activity(),
      f.region(),
      f.unit(),
      f.coefficient(),
      f.revision(),
      f.effective(),
      f.source(),
      f.methodology(),
      bin(actor),
      reason
    );
    store.db.update(
      "INSERT INTO policy_history(actor,target,revision,old_value,new_value,reason_ref) VALUES(?,?,?,?,?,?)",
      bin(actor),
      bin(f.factorId()),
      f.revision(),
      "UNPUBLISHED",
      f.coefficient().toPlainString(),
      digest(reason.getBytes(java.nio.charset.StandardCharsets.UTF_8))
    );
    return Map.of("revision", f.revision());
  }

  record Settings(
    BigDecimal coefficient,
    LocalDate effective,
    String source,
    String methodology
  ) {}

  record Update(int revision, Settings settings, String reason) {}

  static String clean(String s) {
    check(
      s != null &&
        !s.isBlank() &&
        s.length() <= 160 &&
        s.matches("[^<>\\p{Cntrl}]+")
    );
    return s.strip();
  }

  @PutMapping("/configuration/{id}")
  Map<String, ?> revise(@PathVariable UUID id, @RequestBody Update body) {
    var actor = access.actor();
    actor.require("carbon.manage");
    return store.once(actor, body, () -> {
      for (var f : Catalogue.FR)
        if (f.factorId().equals(id)) return publish(f, body, actor.id());
      var rows = store.db.query(
        SELECT + "WHERE id=?",
        (r, i) -> read(r),
        bin(id)
      );
      visible(!rows.isEmpty());
      var old = rows.getFirst();
      state("IN".equals(old.region()));
      var next = body.settings;
      check(
        next != null &&
          next.effective != null &&
          next.effective.getDayOfMonth() == 1 &&
          next.effective.getYear() <= 9999
      );
      state(
        body.revision == old.revision() + 1 &&
          next.effective.isAfter(old.effective())
      );
      state(
        store.db.queryForObject(
          "SELECT MAX(revision) FROM factor WHERE region='IN' AND activity=?",
          Integer.class,
          old.activity()
        ) == old.revision()
      );
      store.db.update(
        "INSERT INTO factor(id,activity,region,unit,coefficient,revision,effective,source,methodology,author,reason) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
        bin(UUID.randomUUID()),
        old.activity(),
        old.region(),
        old.unit(),
        number(next.coefficient),
        body.revision,
        next.effective,
        "Synthetic · " + clean(next.source),
        clean(next.methodology),
        bin(actor.id()),
        clean(body.reason)
      );
      store.db.update(
        "INSERT INTO policy_history(actor,target,revision,old_value,new_value,reason_ref) VALUES(?,?,?,?,?,?)",
        Store.bin(actor.id()),
        Store.bin(id),
        body.revision,
        old.coefficient().toPlainString(),
        next.coefficient.toPlainString(),
        Store.digest(
          body.reason.getBytes(java.nio.charset.StandardCharsets.UTF_8)
        )
      );
      return Map.of("revision", body.revision);
    });
  }

  @GetMapping("/configuration/history")
  Map<String, ?> policyHistory() {
    access.actor().require("carbon.manage");
    return Map.of(
      "history",
      store.db.query(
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
