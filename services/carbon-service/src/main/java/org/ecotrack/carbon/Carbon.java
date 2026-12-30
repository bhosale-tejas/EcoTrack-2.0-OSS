package org.ecotrack.carbon;

import static org.ecotrack.carbon.Footprint.*;
import static org.ecotrack.carbon.Store.*;

import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/carbon")
@Transactional
class Carbon {

  private final Access access;
  private final Store store;
  private final JdbcTemplate db;
  private final Factors factors;

  Carbon(Access access, Store store, Factors factors) {
    this.access = access;
    this.store = store;
    this.db = store.db;
    this.factors = factors;
  }

  Access.Actor citizen() {
    var a = access.actor();
    a.require("CITIZEN");
    return a;
  }

  record Activity(
    String activity,
    String unit,
    BigDecimal quantity,
    String period,
    @com.fasterxml.jackson.annotation.JsonInclude(
      com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL
    )
    String region
  ) {}

  record Submission(UUID assessmentId, List<UUID> entryIds, String region) {}

  record Scenario(UUID assessmentId, Map<String, BigDecimal> changes) {}

  record Goal(BigDecimal target, Instant deadline) {}

  record Saved(UUID id, LocalDate start, BigDecimal total) {}

  LocalDate today() {
    return LocalDate.now(ZoneOffset.UTC);
  }

  List<Line> lines(UUID owner, UUID assessment) {
    return db.query(
      "SELECT f.*,f.id AS factor_ref,e.id AS entry_ref,e.starts,e.quantity,e.co2e FROM activity_entry e JOIN factor f ON f.id=e.factor_id AND f.unit=e.unit AND f.activity=e.activity WHERE e.citizen=? AND " +
        (assessment == null ? "e.assessment_id IS NULL" : "e.assessment_id=?") +
        " ORDER BY e.starts,f.activity",
      (r, i) ->
        new Line(
          uuid(r.getBytes("entry_ref")),
          YearMonth.from(r.getDate("starts").toLocalDate()).toString(),
          Factors.read(r),
          r.getBigDecimal("quantity"),
          r.getBigDecimal("co2e")
        ),
      assessment == null
        ? new Object[] { bin(owner) }
        : new Object[] { bin(owner), bin(assessment) }
    );
  }

  void insert(
    UUID id,
    UUID owner,
    LocalDate start,
    Factor f,
    BigDecimal q,
    UUID scenario
  ) {
    db.update(
      "INSERT INTO activity_entry(id,citizen,starts,activity,assessment_id,factor_id,quantity,unit,co2e,scenario) VALUES(?,?,?,?,?,?,?,?,?,?)",
      bin(id),
      bin(owner),
      start,
      f.activity(),
      scenario == null ? null : bin(scenario),
      bin(f.factorId()),
      q,
      f.unit(),
      calculate(q, f.unit(), f),
      scenario != null
    );
  }

  @GetMapping("/activities")
  Map<String, ?> drafts() {
    return Map.of("items", lines(citizen().id(), null));
  }

  @PostMapping("/activities")
  Map<String, ?> recordActivity(@RequestBody Activity body) {
    var a = citizen();
    return store.once(a, body, () -> {
      var start = month(body.period);
      check(
        !start.isAfter(today()) &&
          body.activity != null &&
          tips.containsKey(body.activity)
      );
      String region = body.region == null ? "IN" : body.region;
      var f = factors.effective(body.activity, start, region);
      var quantity = Catalogue.convert(body.quantity, body.unit, f);
      var amount = calculate(quantity, f.unit(), f);
      state(
        db
          .queryForList(
            "SELECT e.id FROM activity_entry e JOIN factor f ON f.id=e.factor_id WHERE e.citizen=? AND e.actual_start=? AND f.region<>?",
            bin(a.id()),
            start,
            region
          )
          .isEmpty()
      );
      state(
        db
          .queryForList(
            "SELECT id FROM assessment WHERE citizen=? AND actual_start=?",
            bin(a.id()),
            start
          )
          .isEmpty()
      );
      var ids = db.queryForList(
        "SELECT id FROM activity_entry WHERE citizen=? AND actual_start=? AND activity=?",
        byte[].class,
        bin(a.id()),
        start,
        body.activity
      );
      UUID id = ids.isEmpty() ? UUID.randomUUID() : uuid(ids.getFirst());
      if (ids.isEmpty()) insert(id, a.id(), start, f, quantity, null);
      else db.update(
        "UPDATE activity_entry SET quantity=?,co2e=?,factor_id=? WHERE id=? AND assessment_id IS NULL",
        quantity,
        amount,
        bin(f.factorId()),
        bin(id)
      );
      return Map.of("entryId", id);
    });
  }

  @PostMapping("/assessments")
  Map<String, ?> assess(@RequestBody Submission body) {
    var a = citizen();
    return store.once(a, body, () -> {
      var ids = body.entryIds;
      check(
        ("IN".equals(body.region) || "FR".equals(body.region)) &&
          body.assessmentId != null &&
          ids != null &&
          !ids.isEmpty() &&
          ids.size() <= 6 &&
          !ids.contains(null) &&
          new HashSet<>(ids).size() == ids.size()
      );
      var drafts = lines(a.id(), null);
      var chosen = drafts
        .stream()
        .filter(l -> ids.contains(l.entryId()))
        .toList();
      visible(chosen.size() == ids.size());
      String period = chosen.getFirst().period();
      check(
        chosen
          .stream()
          .allMatch(
            l ->
              l.period().equals(period) &&
              body.region.equals(l.factor().region())
          ) &&
          drafts
            .stream()
            .filter(l -> l.period().equals(period))
            .count() == ids.size()
      );
      var start = month(period);
      var sum = total(chosen);
      var id = body.assessmentId;
      save(id, a.id(), start, sum, null);
      for (var line : chosen)
        state(
          db.update(
            "UPDATE activity_entry SET assessment_id=? WHERE id=? AND citizen=? AND assessment_id IS NULL",
            bin(id),
            bin(line.entryId()),
            bin(a.id())
          ) == 1
        );
      chosen
        .stream()
        .filter(l -> l.co2e().signum() > 0)
        .sorted(Comparator.comparing(Line::co2e).reversed())
        .limit(3)
        .forEach(line -> {
          String name = line.factor().activity();
          db.update(
            "INSERT INTO recommendation VALUES(?,?)",
            bin(id),
            name +
              " · " +
              line.co2e().stripTrailingZeros().toPlainString() +
              " kg CO2e. " +
              ("FR".equals(line.factor().region()) && name.equals("cooking")
                ? "Use lids to reduce butane use."
                : tips.get(name))
          );
        });
      if (candidate(start, chosen, today())) {
        db.update(
          "INSERT INTO eligibility VALUES(?,1,?)",
          bin(id),
          a.id() + "/" + period
        );
        store.event(
          id,
          "Carbon.AssessmentEligible",
          Map.of("assessmentId", id, "citizenId", a.id(), "policyVersion", 1)
        );
      }
      return Map.of("co2e", sum);
    });
  }

  void save(UUID id, UUID owner, LocalDate start, BigDecimal sum, UUID base) {
    db.update(
      "INSERT INTO assessment(id,citizen,starts,ends,total,kind,base_id) VALUES(?,?,?,?,?,?,?)",
      bin(id),
      bin(owner),
      start,
      start.plusMonths(1),
      sum,
      base == null ? "ACTUAL" : "SCENARIO",
      base == null ? null : bin(base)
    );
  }

  List<Saved> actual(UUID owner, UUID id) {
    return db.query(
      "SELECT id,starts,total FROM assessment WHERE citizen=? AND kind='ACTUAL' " +
        (id == null ? "" : "AND id=? ") +
        "ORDER BY starts",
      (r, i) ->
        new Saved(
          uuid(r.getBytes(1)),
          r.getDate(2).toLocalDate(),
          r.getBigDecimal(3)
        ),
      id == null
        ? new Object[] { bin(owner) }
        : new Object[] { bin(owner), bin(id) }
    );
  }

  Saved owned(UUID id) {
    check(id != null);
    var result = actual(citizen().id(), id);
    visible(!result.isEmpty());
    return result.getFirst();
  }

  static Map<String, Object> page(List<?> items, int cursor, int limit) {
    check(cursor >= 0 && limit > 0 && limit <= 100);
    var response = new HashMap<String, Object>();
    response.put("items", items.stream().skip(cursor).limit(limit).toList());
    response.put(
      "nextCursor",
      (long) cursor + limit < items.size()
        ? String.valueOf(cursor + limit)
        : null
    );
    return response;
  }

  static Set<String> comparisonKey(List<Line> entries) {
    var keys = new HashSet<String>();
    for (var line : entries) {
      var f = line.factor();
      keys.add(f.region() + "/" + f.activity() + "/" + f.unit());
    }
    return keys;
  }

  @GetMapping("/assessments")
  Map<String, ?> history(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    var owner = citizen().id();
    var first = new HashMap<Set<String>, List<Line>>();
    var rows = new ArrayList<Assessment>();
    for (var saved : actual(owner, null)) {
      var entries = lines(owner, saved.id);
      state(total(entries).compareTo(saved.total) == 0);
      var base = baseline(
        first.computeIfAbsent(comparisonKey(entries), key -> entries),
        entries
      );
      rows.add(
        new Assessment(
          saved.id,
          YearMonth.from(saved.start).toString(),
          saved.total,
          entries,
          base,
          saved.total.subtract(base)
        )
      );
    }
    return page(rows.reversed(), cursor, limit);
  }

  @PostMapping("/simulations")
  Map<String, ?> simulate(@RequestBody Scenario body) {
    var a = citizen();
    return store.once(a, body, () -> {
      var base = owned(body.assessmentId);
      var original = lines(a.id(), base.id);
      var changes = body.changes;
      check(
        changes != null &&
          !changes.isEmpty() &&
          categories(original).containsAll(changes.keySet())
      );
      var altered = original
        .stream()
        .map(l -> {
          var q = changes.getOrDefault(l.factor().activity(), l.quantity());
          return new Line(
            UUID.randomUUID(),
            l.period(),
            l.factor(),
            q,
            calculate(q, l.factor().unit(), l.factor())
          );
        })
        .toList();
      var sum = total(altered);
      var id = UUID.randomUUID();
      save(id, a.id(), base.start, sum, base.id);
      for (var line : altered)
        insert(
          line.entryId(),
          a.id(),
          base.start,
          line.factor(),
          line.quantity(),
          id
        );
      return Map.of("co2e", sum);
    });
  }

  @GetMapping("/assessments/{id}/eligibility")
  Map<String, ?> eligibility(@PathVariable UUID id) {
    owned(id);
    return Map.of(
      "eligible",
      !db
        .queryForList(
          "SELECT source_key FROM eligibility WHERE assessment_id=?",
          bin(id)
        )
        .isEmpty()
    );
  }

  @GetMapping("/assessments/{id}/recommendations")
  Map<String, ?> advice(
    @PathVariable UUID id,
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    owned(id);
    return page(
      db.query(
        "SELECT detail FROM recommendation WHERE assessment_id=? ORDER BY detail",
        (r, i) -> Map.of("text", r.getString(1)),
        bin(id)
      ),
      cursor,
      limit
    );
  }

  @PostMapping("/goals")
  Map<String, ?> goal(@RequestBody Goal goal) {
    var a = citizen();
    return store.once(a, goal, () -> {
      check(
        goal.deadline != null &&
          goal.deadline.isAfter(Instant.now()) &&
          goal.deadline.isBefore(Instant.parse("9999-12-31T00:00:00Z"))
      );
      UUID id = UUID.randomUUID();
      db.update(
        "INSERT INTO goal VALUES(?,?,?,?)",
        bin(id),
        bin(a.id()),
        number(goal.target),
        ts(goal.deadline)
      );
      return Map.of("goalId", id);
    });
  }

  @GetMapping("/goals")
  Map<String, ?> goals() {
    return Map.of(
      "items",
      db.query(
        "SELECT target,deadline FROM goal WHERE citizen=? ORDER BY deadline",
        (r, i) -> new Goal(r.getBigDecimal(1), r.getTimestamp(2).toInstant()),
        bin(citizen().id())
      )
    );
  }
}
