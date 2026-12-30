package org.ecotrack.adminanalytics;

import static org.ecotrack.adminanalytics.Store.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin-analytics")
@Transactional(isolation = Isolation.REPEATABLE_READ)
class Reports {

  final Access access;
  final Store store;
  final JdbcTemplate db;

  Reports(Access a, Store s) {
    access = a;
    store = s;
    db = s.db;
  }

  static final UUID CONFIG = new UUID(0, 1);

  static UUID reportId(String name) {
    return UUID.nameUUIDFromBytes(
      ("v1/" + name).getBytes(StandardCharsets.UTF_8)
    );
  }

  void require(String name) {
    access.actor().require("analytics." + name);
  }

  void scope(String name) {
    var scopes = db.queryForList(
      "SELECT scope_name FROM metric_definition WHERE name=?",
      String.class,
      name
    );
    check(!scopes.isEmpty());
    require(scopes.getFirst());
  }

  record Filter(LocalDate from, LocalDate to, String filter) {}

  record Row(String period, String region, long count, String amount) {}

  record Health(String since, String asOf, boolean stale) {}

  Health health() {
    var rows = db.query(
      "SELECT started,checked FROM freshness WHERE id=1",
      (r, i) -> {
        var t = r.getTimestamp(2);
        return new Health(
          r.getTimestamp(1).toInstant().toString(),
          t == null ? "" : t.toInstant().toString(),
          t == null || t.toInstant().isAfter(Instant.now().plusSeconds(1)) || t.toInstant().isBefore(Instant.now().minusSeconds(30))
        );
      }
    );
    if (rows.isEmpty()) return new Health("", "", true);
    var h = rows.getFirst();
    return new Health(
      h.since,
      h.asOf,
      h.stale ||
        db.queryForObject("SELECT COUNT(*) FROM rejection", Integer.class) > 0
    );
  }

  List<Row> rows(String name, Filter f) {
    scope(name);
    check(
      f != null &&
        f.from != null &&
        f.to != null &&
        !f.from.isAfter(f.to) &&
        !f.to.isAfter(LocalDate.now(ZoneOffset.UTC)) &&
        f.from.plusDays(365).compareTo(f.to) >= 0 &&
        f.from.getYear() >= 2000
    );
    String filter = Objects.requireNonNullElse(f.filter, "");
    check(filter.matches("[a-zA-Z0-9_-]{0,60}"));
    boolean area = name.equals("hotspots");
    boolean byDay = !(
      area ||
      name.equals("performance") ||
      name.equals("grants")
    );
    String bucket = byDay ? "bucket" : "dimension_key";
    return db.query(
      "SELECT " +
        bucket +
        ",COUNT(*),SUM(amount) FROM projection WHERE metric=? AND (metric<>'performance' OR dimension_key<>'unknown') AND bucket BETWEEN ? AND ? AND (?='' OR dimension_key=?) GROUP BY " +
        bucket +
        " ORDER BY " +
        (byDay ? "bucket" : "COUNT(*) DESC,dimension_key") +
        " LIMIT 10001",
      (r, i) ->
        new Row(
          r.getString(1),
          area ? r.getString(1) : "all",
          r.getLong(2),
          name.equals("captures") ? r.getBigDecimal(3).toPlainString() : ""
        ),
      area ? "trends" : name,
      java.sql.Date.valueOf(f.from),
      java.sql.Date.valueOf(f.to),
      filter,
      filter
    );
  }

  static String csv(List<Row> rows) {
    var out = new StringBuilder("synthetic_bucket,count,captured_inr\r\n");
    for (var r : rows)
      out
        .append(r.period)
        .append(',')
        .append(r.count)
        .append(',')
        .append(r.amount)
        .append("\r\n");
    return out.toString();
  }

  record Page(
    UUID reportId,
    List<Row> items,
    String nextCursor,
    long total,
    String amount,
    String fingerprint,
    Health freshness
  ) {}

  @GetMapping("/analytics/{name}")
  Page read(
    @PathVariable String name,
    @RequestParam LocalDate from,
    @RequestParam LocalDate to,
    @RequestParam(defaultValue = "") String filter,
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "50") int limit
  ) {
    check(limit >= 1 && limit <= 100 && cursor >= 0);
    var data = rows(name, new Filter(from, to, filter));
    check(cursor <= data.size() && data.size() <= 10000);
    int end = Math.min(cursor + limit, data.size());
    return new Page(
      reportId(name),
      data.subList(cursor, end),
      end < data.size() ? String.valueOf(end) : null,
      data.stream().mapToLong(Row::count).sum(),
      name.equals("captures")
        ? data
            .stream()
            .map(r -> new BigDecimal(r.amount))
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .toPlainString()
        : "",
      digest(csv(data).getBytes(StandardCharsets.UTF_8)),
      health()
    );
  }

  record Export(UUID reportId, Filter filters, String fingerprint) {}

  void audit(String op, String reason, String before, String after) {
    db.update(
      "INSERT INTO change_log(actor,operation,reason,prior_value,next_value) VALUES(?,?,?,?,?)",
      bin(access.actor().id()),
      op,
      reason,
      before,
      after
    );
  }

  int expiry() {
    return db.queryForObject(
      "SELECT minutes_valid FROM analytics_policy ORDER BY revision DESC LIMIT 1",
      Integer.class
    );
  }

  @PostMapping("/exports")
  @ResponseStatus(HttpStatus.ACCEPTED)
  Map<String, ?> export(@RequestBody Export body) {
    require("export");
    String name = db
      .queryForList("SELECT name FROM metric_definition", String.class)
      .stream()
      .filter(n -> reportId(n).equals(body.reportId))
      .findFirst()
      .orElseThrow(IllegalArgumentException::new);
    scope(name);
    return store.once(access.actor(), body, () -> {
      state(!health().stale);
      var data = rows(name, body.filters);
      check(data.size() <= 10000);
      var snapshot = csv(data);
      state(
        digest(snapshot.getBytes(StandardCharsets.UTF_8)).equals(
          body.fingerprint
        )
      );
      var rid = UUID.randomUUID();
      var job = UUID.randomUUID();
      db.update(
        "INSERT INTO report(id,requester,metric,filters) VALUES(?,?,?,?)",
        bin(rid),
        bin(access.actor().id()),
        name,
        body.filters.toString()
      );
      db.update(
        "INSERT INTO export_job VALUES(?,?,?,?)",
        bin(job),
        bin(rid),
        snapshot,
        ts(Instant.now().plusSeconds(60L * expiry()))
      );
      audit("EXPORT", "AGGREGATE_REPORT", name, job.toString());
      return Map.of("exportId", job);
    });
  }

  String snapshot(UUID id) {
    require("export");
    var records = db.queryForList(
      "SELECT metric,content FROM export_job j JOIN report r ON j.report_id=r.id WHERE j.id=? AND r.requester=? AND expires>CURRENT_TIMESTAMP(6)",
      bin(id),
      bin(access.actor().id())
    );
    visible(!records.isEmpty());
    var row = records.getFirst();
    scope((String) row.get("metric"));
    return (String) row.get("content");
  }

  @GetMapping("/exports/{id}")
  Map<String, ?> status(@PathVariable UUID id) {
    snapshot(id);
    return Map.of("status", "READY", "downloadId", id);
  }

  @GetMapping("/exports/{id}/download")
  ResponseEntity<byte[]> download(@PathVariable UUID id) {
    var body = snapshot(id);
    audit("DOWNLOAD", "AGGREGATE_REPORT", id.toString(), "CSV");
    return ResponseEntity.ok()
      .header(
        "Content-Disposition",
        "attachment; filename=synthetic-report.csv"
      )
      .cacheControl(CacheControl.noStore())
      .contentType(MediaType.parseMediaType("text/csv"))
      .body(body.getBytes(StandardCharsets.UTF_8));
  }

  record Settings(Integer expiryMinutes) {}

  record Change(int revision, Settings settings, String reason) {}

  @GetMapping("/configuration")
  Map<String, ?> configuration() {
    require("configure");
    return Map.of(
      "id",
      CONFIG,
      "value",
      expiry(),
      "revision",
      db.queryForObject(
        "SELECT MAX(revision) FROM analytics_policy",
        Integer.class
      ),
      "history",
      db.query("SELECT * FROM change_log ORDER BY seq DESC LIMIT 100", (r, i) ->
        Map.of(
          "actor",
          uuid(r.getBytes("actor")),
          "operation",
          r.getString("operation"),
          "before",
          r.getString("prior_value"),
          "after",
          r.getString("next_value"),
          "reason",
          r.getString("reason"),
          "changed",
          r.getTimestamp("changed").toInstant()
        )
      )
    );
  }

  @PutMapping("/configuration/{id}")
  Map<String, ?> configure(@PathVariable UUID id, @RequestBody Change body) {
    require("configure");
    return store.once(access.actor(), body, () -> {
      check(
        CONFIG.equals(id) &&
          body.settings != null &&
          body.settings.expiryMinutes != null &&
          body.reason != null &&
          Set.of("POLICY_REVIEW", "CORRECTION", "LOCAL_TEST").contains(
            body.reason
          )
      );
      int v = body.settings.expiryMinutes;
      check(v >= 1 && v <= 60);
      state(
        body.revision ==
          db.queryForObject(
            "SELECT MAX(revision)+1 FROM analytics_policy",
            Integer.class
          )
      );
      audit(
        "EXPORT_TTL",
        body.reason,
        String.valueOf(expiry()),
        String.valueOf(v)
      );
      db.update("INSERT INTO analytics_policy VALUES(?,?)", body.revision, v);
      return Map.of("revision", body.revision);
    });
  }
}
