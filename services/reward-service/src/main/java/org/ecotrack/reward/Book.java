package org.ecotrack.reward;

import static org.ecotrack.reward.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional
class Book {

  Store storage() {
    return store;
  }

  final Store store;
  final JdbcTemplate db;

  Book(Store store) {
    this.store = store;
    db = store.db;
  }

  record Policy(
    UUID id,
    int revision,
    int closureXp,
    int closurePoints,
    int carbonXp,
    int campaignXp,
    int campaignPoints,
    int dailyCap,
    int expiryDays
  ) {}

  record Wallet(
    UUID id,
    UUID citizen,
    long balance,
    long xp,
    boolean held,
    boolean listed,
    String alias
  ) {}

  static String reason(String s) {
    check(
      s != null &&
        !s.isBlank() &&
        s.length() <= 180 &&
        s.matches("[^<>\\p{Cntrl}]+")
    );
    return s.strip();
  }

  void audit(UUID actor, UUID target, String action, String why) {
    db.update(
      "INSERT INTO reward_audit(actor,target,operation,reason) VALUES(?,?,?,?)",
      actor == null ? null : bin(actor),
      bin(target),
      action,
      reason(why)
    );
  }

  Policy policy() {
    return db.queryForObject(
      "SELECT * FROM policy ORDER BY revision DESC LIMIT 1",
      (r, i) ->
        new Policy(
          uuid(r.getBytes("id")),
          r.getInt("revision"),
          r.getInt("closure_xp"),
          r.getInt("closure_points"),
          r.getInt("carbon_xp"),
          r.getInt("campaign_xp"),
          r.getInt("campaign_points"),
          r.getInt("daily_cap"),
          r.getInt("expiry_days")
        )
    );
  }

  Wallet byId(UUID id) {
    check(id != null);
    var rows = db.query(
      "SELECT * FROM wallet WHERE id=?",
      (r, i) ->
        new Wallet(
          id,
          uuid(r.getBytes("citizen")),
          r.getLong("balance"),
          r.getLong("lifetime_xp"),
          r.getBoolean("held"),
          r.getBoolean("listed"),
          r.getString("alias_name")
        ),
      bin(id)
    );
    visible(!rows.isEmpty());
    return rows.getFirst();
  }

  UUID wallet(UUID citizen) {
    var ids = db.queryForList(
      "SELECT id FROM wallet WHERE citizen=?",
      byte[].class,
      bin(citizen)
    );
    if (!ids.isEmpty()) return uuid(ids.getFirst());
    var id = UUID.randomUUID();
    db.update(
      "INSERT INTO wallet(id,citizen,alias_name) VALUES(?,?,?)",
      bin(id),
      bin(citizen),
      "Leaf-" + UUID.randomUUID().toString().substring(0, 8)
    );
    return id;
  }

  int available(UUID wallet, Policy p) {
    var start = LocalDate.now(ZoneOffset.UTC)
      .atStartOfDay()
      .toInstant(ZoneOffset.UTC);
    long earned = db.queryForObject(
      "SELECT COALESCE(SUM(points),0) FROM ledger WHERE wallet_id=? AND points>0 AND kind IN ('CIVIC','COMMUNITY','ADJUST') AND created_at>=?",
      Long.class,
      bin(wallet),
      ts(start)
    );
    return (int) Math.max(0, p.dailyCap - earned);
  }

  UUID post(
    UUID wallet,
    Policy p,
    String key,
    String kind,
    int points,
    int xp,
    UUID actor,
    String why
  ) {
    var id = UUID.randomUUID();
    boolean credit = points > 0 && !kind.equals("REVERSAL");
    db.update(
      "INSERT INTO ledger(id,wallet_id,policy_id,source_key,kind,points,xp,expires,actor,reason) VALUES(?,?,?,?,?,?,?,?,?,?)",
      bin(id),
      bin(wallet),
      bin(p.id),
      key,
      kind,
      points,
      xp,
      credit ? ts(Instant.now().plus(Duration.ofDays(p.expiryDays))) : null,
      actor == null ? null : bin(actor),
      why
    );
    state(
      db.update(
        "UPDATE wallet SET balance=balance+?,lifetime_xp=lifetime_xp+? WHERE id=? AND balance+?>=0",
        points,
        xp,
        bin(wallet),
        points
      ) == 1
    );
    if (credit) db.update("INSERT INTO lot VALUES(?,?)", bin(id), points);
    return id;
  }

  record Lot(byte[] id, int amount, Instant expiry) {}

  List<Lot> lots(UUID wallet) {
    return db.query(
      "SELECT l.id,t.remaining,l.expires FROM ledger l JOIN lot t ON t.ledger_id=l.id WHERE l.wallet_id=? AND t.remaining>0 ORDER BY l.expires,l.id",
      (r, i) ->
        new Lot(r.getBytes(1), r.getInt(2), r.getTimestamp(3).toInstant()),
      bin(wallet)
    );
  }

  void expire(UUID wallet) {
    var now = Instant.now();
    for (var l : lots(wallet)) {
      if (l.expiry.isAfter(now)) break;
      db.update("UPDATE lot SET remaining=0 WHERE ledger_id=?", l.id);
      post(
        wallet,
        policy(),
        "expiry/" + uuid(l.id) + "/" + UUID.randomUUID(),
        "EXPIRY",
        -l.amount,
        0,
        null,
        "Points expired"
      );
    }
  }

  UUID debit(
    UUID wallet,
    int cost,
    String key,
    String kind,
    UUID actor,
    String reason
  ) {
    expire(wallet);
    var w = byId(wallet);
    state(!w.held && cost > 0 && w.balance >= cost);
    var id = post(wallet, policy(), key, kind, -cost, 0, actor, reason);
    for (var l : lots(wallet)) {
      int take = Math.min(cost, l.amount);
      db.update(
        "UPDATE lot SET remaining=remaining-? WHERE ledger_id=?",
        take,
        l.id
      );
      db.update("INSERT INTO allocation VALUES(?,?,?)", bin(id), l.id, take);
      cost -= take;
      if (cost == 0) break;
    }
    state(cost == 0);
    return id;
  }

  void reconcile(UUID wallet) {
    var w = byId(wallet);
    state(
      w.balance ==
        db.queryForObject(
          "SELECT COALESCE(SUM(points),0) FROM ledger WHERE wallet_id=?",
          Long.class,
          bin(wallet)
        ) &&
        w.xp ==
          db.queryForObject(
            "SELECT COALESCE(SUM(xp),0) FROM ledger WHERE wallet_id=?",
            Long.class,
            bin(wallet)
          ) &&
        w.balance == lots(wallet).stream().mapToLong(Lot::amount).sum()
    );
  }

  record Claim(
    UUID id,
    UUID wallet,
    UUID item,
    byte[] debit,
    int quantity,
    Instant expires
  ) {}

  Claim pending(UUID id) {
    var claims = db.query(
      "SELECT * FROM redemption WHERE id=? AND state='PENDING'",
      (r, i) ->
        new Claim(
          id,
          uuid(r.getBytes("wallet_id")),
          uuid(r.getBytes("reward_item_id")),
          r.getBytes("ledger_id"),
          r.getInt("quantity"),
          r.getTimestamp("expires").toInstant()
        ),
      bin(id)
    );
    state(!claims.isEmpty());
    return claims.getFirst();
  }

  void reverse(Claim c, UUID actor, String why) {
    int amount = 0;
    for (var row : db.queryForList(
      "SELECT credit,amount FROM allocation WHERE debit=?",
      c.debit
    )) {
      int restored = ((Number) row.get("amount")).intValue();
      db.update(
        "UPDATE lot SET remaining=remaining+? WHERE ledger_id=?",
        restored,
        row.get("credit")
      );
      amount += restored;
    }
    state(amount > 0);
    post(
      c.wallet,
      policy(),
      "reverse/" + c.id,
      "REVERSAL",
      amount,
      0,
      actor,
      why
    );
    db.update(
      "UPDATE reward_item SET stock=stock+?,funding=funding+? WHERE id=?",
      c.quantity,
      c.quantity,
      bin(c.item)
    );
    db.update("UPDATE redemption SET state='REVERSED' WHERE id=?", bin(c.id));
    expire(c.wallet);
    reconcile(c.wallet);
  }

  @Scheduled(fixedDelay = 60000)
  public void sweep() {
    store.lock();
    for (var id : db.queryForList(
      "SELECT id FROM redemption WHERE state='PENDING' AND expires<=CURRENT_TIMESTAMP",
      byte[].class
    ))
      reverse(pending(uuid(id)), null, "Reservation expired");
    for (var w : db.queryForList(
      "SELECT DISTINCT wallet_id FROM ledger JOIN lot ON ledger_id=id WHERE remaining>0 AND expires<=CURRENT_TIMESTAMP",
      byte[].class
    ))
      expire(uuid(w));
  }
}
