package org.ecotrack.reward;

import static org.ecotrack.reward.Book.*;
import static org.ecotrack.reward.Store.*;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reward")
@Transactional
class Commands {

  private final Book book;
  private final JdbcTemplate db;
  private final Access access;
  private final Store store;

  Commands(Book book, Access access) {
    this.book = book;
    this.db = book.storage().db;
    this.store = book.storage();
    this.access = access;
  }

  Access.Actor admin() {
    var a = access.actor();
    a.require("reward.manage");
    return a;
  }

  Access.Actor user() {
    var a = access.actor();
    a.require("CITIZEN");
    return a;
  }

  record Request(UUID rewardId, int quantity) {}

  record Decision(String decision, String reason) {}

  record Review(UUID walletId, String reason, String decision) {}

  record Adjustment(UUID walletId, int points, String reason) {}

  record Setting(
    Integer closureXp,
    Integer closurePoints,
    Integer carbonXp,
    Integer campaignXp,
    Integer campaignPoints,
    Integer dailyCap,
    Integer expiryDays
  ) {}

  record Revision(int revision, Setting settings, String reason) {}

  record Listing(
    String title,
    int points,
    int stock,
    int funding,
    Instant expires,
    String reason
  ) {}

  record Preference(Boolean listed) {}

  @PutMapping("/privacy")
  Map<String, ?> privacy(@RequestBody Preference pref) {
    var a = user();
    return store.once(a, pref, () -> {
      check(pref.listed != null);
      db.update(
        "UPDATE wallet SET listed=? WHERE id=?",
        pref.listed,
        bin(book.wallet(a.id()))
      );
      return Map.of("listed", pref.listed);
    });
  }

  @PostMapping("/redemptions")
  Map<String, ?> reserve(@RequestBody Request req) {
    var a = user();
    return store.once(a, req, () -> {
      check(req.rewardId != null && req.quantity > 0 && req.quantity <= 10);
      UUID w = book.wallet(a.id()),
        id = UUID.randomUUID();
      var item = bin(req.rewardId);
      int q = req.quantity;
      state(
        db.update(
          "UPDATE reward_item SET stock=stock-?,funding=funding-? WHERE id=? AND stock>=? AND funding>=? AND expires>CURRENT_TIMESTAMP",
          q,
          q,
          item,
          q,
          q
        ) == 1
      );
      var cost = db.queryForObject(
        "SELECT cost FROM reward_item WHERE id=?",
        Integer.class,
        item
      );
      var debit = book.debit(
        w,
        Math.multiplyExact(cost, q),
        "redeem/" + id,
        "REDEEM",
        a.id(),
        "Reserved"
      );
      var until = Instant.now().plusSeconds(900);
      var end = db
        .queryForObject(
          "SELECT expires FROM reward_item WHERE id=?",
          java.sql.Timestamp.class,
          item
        )
        .toInstant();
      db.update(
        "INSERT INTO redemption(id,wallet_id,reward_item_id,ledger_id,quantity,state,expires) VALUES(?,?,?,?,?,'PENDING',?)",
        bin(id),
        bin(w),
        item,
        bin(debit),
        q,
        ts(end.isBefore(until) ? end : until)
      );
      book.reconcile(w);
      return Map.of("redemptionId", id);
    });
  }

  @PostMapping("/redemptions/{id}/fulfillment")
  Map<String, ?> fulfill(@PathVariable UUID id, @RequestBody Decision request) {
    var a = admin();
    return store.once(a, request, () -> {
      var c = book.pending(id);
      var w = book.byId(c.wallet());
      state(!a.id().equals(w.citizen()));
      String why = reason(request.reason);
      if ("REVERSE".equals(request.decision)) book.reverse(c, a.id(), why);
      else {
        check("CONFIRM".equals(request.decision));
        state(
          !w.held() &&
            c.expires().isAfter(Instant.now()) &&
            access.authorized(w.citizen())
        );
        db.update(
          "UPDATE redemption SET state='FULFILLED',fulfillment_ref=? WHERE id=?",
          "SIM-" + UUID.randomUUID(),
          bin(id)
        );
        store.event(
          id,
          "Reward.Redeemed",
          Map.of(
            "redemptionId",
            id,
            "citizenId",
            w.citizen(),
            "rewardId",
            c.item()
          )
        );
      }
      book.audit(a.id(), id, request.decision, why);
      return Map.of("redemptionId", id);
    });
  }

  @PostMapping("/coupons/{id}/reveal")
  Map<String, ?> reveal(
    @PathVariable UUID id,
    @RequestBody(required = false) String payload
  ) {
    var a = user();
    check(payload == null);
    return store.once(a, id, () -> {
      var wallet = book.wallet(a.id());
      state(!book.byId(wallet).held());
      String code = "DEMO-" + UUID.randomUUID();
      state(
        db.update(
          "UPDATE coupon SET digest=?,revealed=CURRENT_TIMESTAMP WHERE id=? AND wallet_id=? AND revealed IS NULL AND expires>CURRENT_TIMESTAMP",
          digest(code.getBytes(StandardCharsets.UTF_8)),
          bin(id),
          bin(wallet)
        ) == 1
      );
      return Map.of("code", code);
    });
  }

  @PostMapping("/fraud-reviews")
  Map<String, ?> review(@RequestBody Review r) {
    var a = admin();
    return store.once(a, r, () -> {
      var w = book.byId(r.walletId);
      state(!w.citizen().equals(a.id()));
      String decision = r.decision == null ? "HOLD" : r.decision;
      check(Set.of("HOLD", "RELEASE").contains(decision));
      boolean hold = "HOLD".equals(decision);
      state(w.held() != hold);
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO fraud_case(id,wallet_id,reason,reviewer,decision) VALUES(?,?,?,?,?)",
        bin(id),
        bin(w.id()),
        reason(r.reason),
        bin(a.id()),
        decision
      );
      db.update("UPDATE wallet SET held=? WHERE id=?", hold, bin(w.id()));
      return Map.of("reviewId", id);
    });
  }

  @PostMapping("/wallet/adjustments")
  Map<String, ?> adjust(@RequestBody Adjustment r) {
    var a = admin();
    return store.once(a, r, () -> {
      var w = book.byId(r.walletId);
      var p = book.policy();
      state(
        !w.held() &&
          !w.citizen().equals(a.id()) &&
          access.authorized(w.citizen())
      );
      check(
        r.points != 0 &&
          r.points >= -100000 &&
          r.points <= book.available(w.id(), p)
      );
      var why = reason(r.reason);
      var key = "adjust/" + UUID.randomUUID();
      UUID id;
      if (r.points < 0) id = book.debit(
        w.id(),
        -r.points,
        key,
        "ADJUST",
        a.id(),
        why
      );
      else {
        state(
          !db
            .queryForList(
              "SELECT id FROM ledger WHERE wallet_id=? AND kind='CIVIC' AND points>0",
              bin(w.id())
            )
            .isEmpty()
        );
        id = book.post(w.id(), p, key, "ADJUST", r.points, 0, a.id(), why);
      }
      book.reconcile(w.id());
      return Map.of("entryId", id);
    });
  }

  @PutMapping("/configuration/{id}")
  Map<String, ?> revise(@PathVariable UUID id, @RequestBody Revision r) {
    var a = admin();
    return store.once(a, r, () -> {
      var current = book.policy();
      state(id.equals(current.id()) && r.revision == current.revision() + 1);
      var s = r.settings;
      check(s != null);
      for (Integer n : new Integer[] {
        s.closureXp,
        s.closurePoints,
        s.carbonXp,
        s.campaignXp,
        s.campaignPoints,
        s.dailyCap,
        s.expiryDays,
      })
        check(n != null && n >= 0 && n <= 10000);
      check(s.expiryDays >= 1 && s.expiryDays <= 3650);
      db.update(
        "INSERT INTO policy(id,revision,closure_xp,closure_points,carbon_xp,campaign_xp,campaign_points,daily_cap,expiry_days,actor,reason) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
        bin(UUID.randomUUID()),
        r.revision,
        s.closureXp,
        s.closurePoints,
        s.carbonXp,
        s.campaignXp,
        s.campaignPoints,
        s.dailyCap,
        s.expiryDays,
        bin(a.id()),
        reason(r.reason)
      );
      db.update(
        "INSERT INTO policy_history(actor,target,revision,old_value,new_value,reason_ref) VALUES(?,?,?,?,?,?)",
        Store.bin(a.id()), Store.bin(id), r.revision,
        List.of(current.closureXp(),current.closurePoints(),current.carbonXp(),current.campaignXp(),current.campaignPoints(),current.dailyCap(),current.expiryDays()).toString(),
        List.of(s.closureXp,s.closurePoints,s.carbonXp,s.campaignXp,s.campaignPoints,s.dailyCap,s.expiryDays).toString(),
        Store.digest(r.reason.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      );
      return Map.of("revision", r.revision);
    });
  }

  @PostMapping("/rewards")
  Map<String, ?> add(@RequestBody Listing r) {
    var a = admin();
    return store.once(a, r, () -> {
      check(
        r.points > 0 &&
          r.points <= 100000 &&
          r.stock >= 0 &&
          r.stock <= 10000 &&
          r.funding >= 0 &&
          r.funding <= 10000 &&
          r.expires != null &&
          r.expires.isAfter(Instant.now()) &&
          r.expires.isBefore(Instant.parse("9999-12-31T00:00:00Z"))
      );
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO reward_item VALUES(?,?,?,?,?,?)",
        bin(id),
        reason(r.title),
        r.points,
        r.stock,
        r.funding,
        ts(r.expires)
      );
      book.audit(a.id(), id, "CATALOG", r.reason);
      return Map.of("rewardId", id);
    });
  }

  @GetMapping("/configuration/history")
  Map<String, ?> policyHistory() {
    access.actor().require("reward.manage");
    return Map.of("history", db.query(
      "SELECT * FROM policy_history ORDER BY seq DESC LIMIT 100",
      (row, index) -> Map.of(
        "actor", Store.uuid(row.getBytes("actor")),
        "target", Store.uuid(row.getBytes("target")),
        "revision", row.getInt("revision"),
        "before", row.getString("old_value"),
        "after", row.getString("new_value"),
        "changed", row.getTimestamp("changed").toInstant()
      )
    ));
  }
}
