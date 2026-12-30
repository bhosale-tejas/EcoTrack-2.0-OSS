package org.ecotrack.commerce;

import static org.ecotrack.commerce.Store.*;

import java.util.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/commerce")
@Transactional
class Commission {

  final Access access;
  final OrderBook book;
  final Store store;

  Commission(Access access, OrderBook book) {
    this.access = access;
    this.book = book;
    store = book.store;
  }

  record AdminSettings(Integer commissionBps) {}

  record AdminChange(int revision, AdminSettings settings, String reason) {}

  static final UUID POLICY_ID = new UUID(0, 1);

  @GetMapping("/configuration")
  Map<String, ?> policy() {
    access.actor().require("finance.configure");
    var history = store.db.query(
      "SELECT * FROM admin_policy ORDER BY revision DESC",
      (r, n) ->
        Map.of(
          "revision",
          r.getInt("revision"),
          "before",
          r.getInt("old_value"),
          "after",
          r.getInt("new_value"),
          "reason",
          r.getString("reason"),
          "actor",
          uuid(r.getBytes("actor")),
          "changed",
          r.getTimestamp("changed").toInstant()
        )
    );
    return Map.of(
      "id",
      POLICY_ID,
      "revision",
      history.size(),
      "value",
      book.currentCommission().movePointRight(4).intValueExact(),
      "history",
      history
    );
  }

  @PutMapping("/configuration/{id}")
  Map<String, ?> policyChange(
    @PathVariable UUID id,
    @RequestBody AdminChange c
  ) {
    var u = access.actor();
    u.require("finance.configure");
    return store.once(u, c, () -> {
      check(
        POLICY_ID.equals(id) &&
          c.settings != null &&
          c.settings.commissionBps != null &&
          c.reason != null &&
          Set.of("POLICY_REVIEW", "CORRECTION", "LOCAL_TEST").contains(c.reason)
      );
      int v = c.settings.commissionBps;
      check(v >= 0 && v <= 10000);
      check(
        c.revision ==
          1 +
            store.db.queryForObject(
              "SELECT COALESCE(MAX(revision),0) FROM admin_policy",
              Integer.class
            )
      );
      store.db.update(
        "INSERT INTO admin_policy(revision,old_value,new_value,actor,reason) VALUES(?,?,?,?,?)",
        c.revision,
        book.currentCommission().movePointRight(4).intValueExact(),
        v,
        bin(u.id()),
        c.reason
      );
      store.audit(u.id(), "policy.change", id, c.reason);
      return Map.of("revision", c.revision);
    });
  }
}
