package org.ecotrack.ecomate;

import static org.ecotrack.ecomate.Inference.*;
import static org.ecotrack.ecomate.Store.*;

import java.util.*;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ecomate")
@Transactional
class Management {

  record Fixture(UUID fixtureId, String locale, String text, String expected) {}

  static final List<Fixture> fixtures = List.of(
    new Fixture(new UUID(0, 10), "en", "paper", "PAPER"),
    new Fixture(new UUID(0, 11), "hi", "कांच", "GLASS"),
    new Fixture(new UUID(0, 12), "mr", "बॅटरी", "BATTERY"),
    new Fixture(new UUID(0, 13), "en", "container", "UNKNOWN")
  );

  record Publication(String source, String text) {}

  record Prompt(String capability, String text) {}

  record Evaluation(UUID promptId, UUID fixtureId) {}

  record Settings(int dailyLimit) {}

  record Config(int revision, Settings settings, String reason) {}

  static final UUID CONFIG = new UUID(0, 20);
  private final Access access;
  private final Store store;
  private final JdbcTemplate db;
  private final Jobs jobs;
  private final Knowledge kb;

  Management(Access access, Store store, Jobs jobs, Knowledge kb) {
    this.store = store;
    this.access = access;
    this.jobs = jobs;
    this.kb = kb;
    this.db = store.db;
  }

  Access.Actor admin() {
    var actor = access.actor();
    actor.require("ai.manage");
    return actor;
  }

  Map<String, ?> write(String key, Object request, Supplier<UUID> operation) {
    var actor = admin();
    return store.once(actor, request, () -> {
      var id = operation.get();
      store.audit(actor.id(), key, id);
      return Map.of(key, id);
    });
  }

  @PostMapping("/knowledge")
  Map<String, ?> publish(@RequestBody Publication p) {
    return write("knowledgeId", p, () -> kb.publish(p.source, p.text));
  }

  @PostMapping("/prompts")
  Map<String, ?> prompt(@RequestBody Prompt p) {
    return write("promptId", p, () -> {
      check(
        "chat".equals(p.capability) || "classification".equals(p.capability)
      );
      var id = UUID.randomUUID();
      int next = db.queryForObject(
        "SELECT MAX(revision)+1 FROM prompt_revision WHERE capability=?",
        Integer.class,
        p.capability
      );
      db.update(
        "INSERT INTO prompt_revision VALUES(?,?,?,?)",
        bin(id),
        p.capability,
        next,
        clean(p.text)
      );
      return id;
    });
  }

  @Transactional(
    propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED
  )
  @PostMapping("/evaluations")
  Map<String, ?> evaluate(@RequestBody Evaluation e) {
    var actor = admin();
    return jobs.run(actor, e, () -> {
      check(e.promptId != null);
      var fixture = fixtures
        .stream()
        .filter(f -> f.fixtureId.equals(e.fixtureId))
        .findFirst()
        .orElseThrow(IllegalArgumentException::new);
      var prompts = db.queryForList(
        "SELECT * FROM prompt_revision WHERE id=?",
        bin(e.promptId)
      );
      visible(!prompts.isEmpty());
      var prompt = prompts.getFirst();
      return new Jobs.Plan(
        null,
        e.promptId,
        new Request(
          (String) prompt.get("capability"),
          fixture.locale,
          (String) prompt.get("template"),
          fixture.text,
          List.of(),
          "UNKNOWN"
        ),
        (result, candidates) -> {
          var observed = result.items().getFirst().category();
          var id = UUID.randomUUID();
          db.update(
            "INSERT INTO evaluation VALUES(?,?,?,?,?,?)",
            bin(id),
            bin(e.promptId),
            fixture.fixtureId.toString(),
            fixture.expected,
            observed,
            observed.equals(fixture.expected) ? 1 : 0
          );
          EcoMate.logCall(db, null, e.promptId, result);
          store.audit(actor.id(), "evaluationId", id);
          return Map.of("evaluationId", id);
        }
      );
    });
  }

  int revision() {
    return db.queryForObject(
      "SELECT COALESCE(MAX(revision),0) FROM eco_config",
      Integer.class
    );
  }

  @PutMapping("/configuration/{id}")
  Map<String, ?> configure(@PathVariable UUID id, @RequestBody Config config) {
    var actor = admin();
    return store.once(actor, config, () -> {
      check(
        id.equals(CONFIG) &&
          config.settings != null &&
          config.settings.dailyLimit > 0 &&
          config.settings.dailyLimit <= 100
      );
      state(config.revision == revision() + 1);
      String reason = clean(config.reason);
      check(reason.length() <= 191);
      var ref = UUID.randomUUID();
      db.update(
        "INSERT INTO eco_config VALUES(?,?,?,?)",
        bin(ref),
        config.revision,
        config.settings.dailyLimit,
        reason
      );
      store.audit(actor.id(), "quota", ref);
      db.update(
        "INSERT INTO policy_history(actor,target,revision,old_value,new_value,reason_ref) VALUES(?,?,?,?,?,?)",
        Store.bin(actor.id()),
        Store.bin(id),
        config.revision,
        String.valueOf(
          db.queryForObject(
            "SELECT COALESCE(MAX(daily_limit),20) FROM eco_config WHERE revision=?",
            Integer.class,
            config.revision - 1
          )
        ),
        String.valueOf(config.settings.dailyLimit),
        Store.digest(reason.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      );
      return Map.of("revision", config.revision);
    });
  }

  @GetMapping("/management")
  Map<String, ?> dashboard() {
    admin();
    var metrics = db.queryForMap(
      "SELECT COUNT(*) AS calls,COUNT(*)-COUNT(cost) AS unknown_costs,(SELECT COUNT(*) FROM inference_job WHERE status='UNCERTAIN') AS uncertain_jobs,COALESCE(SUM(tokens),0) AS tokens,COALESCE(SUM(cost),0) AS cost,COALESCE(SUM(attempts),0) AS attempts,(SELECT COUNT(*) FROM evaluation) AS evaluations,(SELECT COALESCE(AVG(score),0) FROM evaluation) AS quality,(SELECT COUNT(*) FROM feedback) AS ratings,(SELECT COALESCE(AVG(rating),0) FROM feedback) AS satisfaction FROM provider_call"
    );
    var prompts = db.query(
      "SELECT * FROM prompt_revision ORDER BY revision DESC",
      (r, n) ->
        Map.of(
          "promptId",
          uuid(r.getBytes("id")),
          "revision",
          r.getInt("revision"),
          "text",
          r.getString("template"),
          "capability",
          r.getString("capability")
        )
    );
    return Map.of(
      "metrics",
      metrics,
      "prompts",
      prompts,
      "fixtures",
      fixtures,
      "source",
      Knowledge.SOURCE,
      "editions",
      Knowledge.editions,
      "published",
      kb.find("PAPER", "en").map(Retrieval.Passage::revision).orElse(0),
      "configId",
      CONFIG,
      "revision",
      revision(),
      "dailyLimit",
      db.queryForObject(
        "SELECT COALESCE(MAX(daily_limit),20) FROM eco_config WHERE revision=(SELECT MAX(revision) FROM eco_config)",
        Integer.class
      )
    );
  }

  @GetMapping("/configuration/history")
  Map<String, ?> policyHistory() {
    access.actor().require("ai.manage");
    return Map.of(
      "history",
      db.query(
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
