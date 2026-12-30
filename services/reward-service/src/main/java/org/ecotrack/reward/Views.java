package org.ecotrack.reward;

import static org.ecotrack.reward.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reward")
@Transactional
class Views {

  private final Access access;
  private final Book book;
  private final JdbcTemplate db;

  Views(Access access, Book book) {
    this.access = access;
    this.book = book;
    this.db = book.storage().db;
  }

  UUID mine() {
    var a = access.actor();
    a.require("CITIZEN");
    book.storage().lock();
    var w = book.wallet(a.id());
    book.expire(w);
    return w;
  }

  static Map<String, Object> page(List<?> list, int cursor, int limit) {
    check(cursor >= 0 && limit > 0 && limit <= 100);
    var page = new HashMap<String, Object>();
    page.put("items", list.stream().skip(cursor).limit(limit).toList());
    page.put(
      "nextCursor",
      (long) cursor + limit < list.size()
        ? String.valueOf(cursor + limit)
        : null
    );
    return page;
  }

  static int streak(Set<LocalDate> dates, LocalDate today) {
    LocalDate day = dates.contains(today) ? today : today.minusDays(1);
    int count = 0;
    while (dates.contains(day)) {
      count++;
      day = day.minusDays(1);
    }
    return count;
  }

  @GetMapping("/wallet")
  Map<String, ?> wallet() {
    var id = mine();
    book.reconcile(id);
    var w = book.byId(id);
    var days = new HashSet<>(
      db.query(
        "SELECT created_at FROM ledger WHERE wallet_id=? AND kind IN ('CIVIC','CARBON','COMMUNITY')",
        (r, i) ->
          r.getTimestamp(1).toInstant().atZone(ZoneOffset.UTC).toLocalDate(),
        bin(id)
      )
    );
    var coupons = db.query(
      "SELECT id,expires FROM coupon WHERE wallet_id=? AND revealed IS NULL AND expires>CURRENT_TIMESTAMP ORDER BY expires",
      (r, i) ->
        Map.of(
          "couponId",
          uuid(r.getBytes(1)),
          "expires",
          r.getTimestamp(2).toInstant()
        ),
      bin(id)
    );
    return Map.of(
      "balance",
      w.balance(),
      "xp",
      w.xp(),
      "level",
      1 + w.xp() / 100,
      "streak",
      streak(days, LocalDate.now(ZoneOffset.UTC)),
      "held",
      w.held(),
      "listed",
      w.listed(),
      "alias",
      w.alias(),
      "coupons",
      coupons,
      "redemptions",
      claims(id),
      "dailyRemaining",
      book.available(id, book.policy())
    );
  }

  @GetMapping("/wallet/entries")
  Map<String, ?> entries(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    var id = mine();
    return page(
      db.query(
        "SELECT l.*,p.revision FROM ledger l JOIN policy p ON p.id=l.policy_id WHERE wallet_id=? ORDER BY l.created_at DESC,l.id",
        (r, i) ->
          Map.of(
            "entryId",
            uuid(r.getBytes("id")),
            "points",
            r.getLong("points"),
            "xp",
            r.getLong("xp"),
            "kind",
            r.getString("kind"),
            "revision",
            r.getInt("revision"),
            "posted",
            r.getTimestamp("created_at").toInstant(),
            "expires",
            r.getTimestamp("expires") == null
              ? ""
              : r.getTimestamp("expires").toInstant().toString()
          ),
        bin(id)
      ),
      cursor,
      limit
    );
  }

  @GetMapping("/achievements")
  Map<String, ?> achievements(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    var w = book.byId(mine());
    int closures = db.queryForObject(
      "SELECT COUNT(*) FROM ledger WHERE wallet_id=? AND kind='CIVIC' AND created_at>=?",
      Integer.class,
      bin(w.id()),
      ts(
        LocalDate.now(ZoneOffset.UTC)
          .withDayOfMonth(1)
          .atStartOfDay()
          .toInstant(ZoneOffset.UTC)
      )
    );
    return page(
      db.query("SELECT * FROM achievement ORDER BY id", (r, i) -> {
        var kind = r.getString("kind");
        long value = kind.equals("challenge") ? closures : w.xp();
        int target = r.getInt("threshold");
        return Map.of(
          "achievementId",
          uuid(r.getBytes("id")),
          "kind",
          kind,
          "title",
          r.getString("title"),
          "value",
          value,
          "target",
          target,
          "earned",
          value >= target
        );
      }),
      cursor,
      limit
    );
  }

  @GetMapping("/leaderboard")
  Map<String, ?> board(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    access.actor().require("CITIZEN");
    return page(
      db.query(
        "SELECT alias_name,lifetime_xp FROM wallet WHERE listed=TRUE AND held=FALSE ORDER BY lifetime_xp DESC,alias_name",
        (r, i) -> Map.of("displayName", r.getString(1), "xp", r.getLong(2))
      ),
      cursor,
      limit
    );
  }

  List<?> catalog(boolean admin) {
    return db.query(
      "SELECT * FROM reward_item " +
        (admin
          ? ""
          : "WHERE stock>0 AND funding>=1 AND expires>CURRENT_TIMESTAMP ") +
        "ORDER BY expires,id",
      (r, i) ->
        Map.of(
          "rewardId",
          uuid(r.getBytes("id")),
          "title",
          r.getString("title"),
          "points",
          r.getInt("cost"),
          "stock",
          r.getInt("stock"),
          "funding",
          r.getInt("funding"),
          "expires",
          r.getTimestamp("expires").toInstant()
        )
    );
  }

  @GetMapping("/rewards")
  Map<String, ?> catalog(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    access.actor().require("CITIZEN");
    return page(catalog(false), cursor, limit);
  }

  List<?> claims(UUID owner) {
    return db.query(
      "SELECT r.*,i.title FROM redemption r JOIN reward_item i ON r.reward_item_id=i.id " +
        (owner == null ? "WHERE r.state='PENDING'" : "WHERE r.wallet_id=?") +
        " ORDER BY r.expires DESC",
      (r, i) ->
        Map.of(
          "redemptionId",
          uuid(r.getBytes("id")),
          "title",
          r.getString("title"),
          "quantity",
          r.getInt("quantity"),
          "state",
          r.getString("state"),
          "code",
          Objects.toString(r.getString("fulfillment_ref"), ""),
          "expires",
          r.getTimestamp("expires").toInstant()
        ),
      owner == null ? new Object[] {} : new Object[] { bin(owner) }
    );
  }

  @GetMapping("/management")
  Map<String, ?> management() {
    access.actor().require("reward.manage");
    return Map.of(
      "policy",
      book.policy(),
      "catalog",
      catalog(true),
      "pending",
      claims(null),
      "wallets",
      db.query("SELECT * FROM wallet ORDER BY alias_name", (r, i) ->
        Map.of(
          "walletId",
          uuid(r.getBytes("id")),
          "alias",
          r.getString("alias_name"),
          "balance",
          r.getLong("balance"),
          "held",
          r.getBoolean("held")
        )
      ),
      "metrics",
      db.queryForMap(
        "SELECT COUNT(*) AS wallets,COALESCE(SUM(balance),0) AS points,COALESCE(SUM(lifetime_xp),0) AS xp,(SELECT COUNT(*) FROM fraud_case) AS reviews,(SELECT COUNT(*) FROM rejected WHERE attempts>=5) AS quarantined,(SELECT COUNT(*) FROM redemption WHERE state='FULFILLED') AS fulfilled,(SELECT COUNT(*) FROM redemption WHERE state='REVERSED') AS reversals FROM wallet"
      ),
      "reviews",
      db.query(
        "SELECT f.*,w.alias_name FROM fraud_case f JOIN wallet w ON w.id=f.wallet_id ORDER BY f.created_at DESC LIMIT 50",
        (r, i) ->
          Map.of(
            "alias",
            r.getString("alias_name"),
            "decision",
            r.getString("decision"),
            "reason",
            r.getString("reason")
          )
      )
    );
  }
}
