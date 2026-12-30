package org.ecotrack.community;

import static org.ecotrack.community.Space.*;
import static org.ecotrack.community.Store.*;

import java.net.URI;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/community")
@Transactional
class Review {

  private final Space s;
  private final JdbcTemplate db;

  Review(Space s) {
    this.s = s;
    db = s.db;
  }

  record Article(
    UUID articleId,
    String text,
    String source,
    Instant publishAt,
    boolean draft
  ) {}

  record Edition(
    UUID articleId,
    int revision,
    String text,
    String source,
    Instant publishAt,
    boolean mine
  ) {}

  record Report(UUID resourceId, String reason) {}

  record Decision(String decision, String reason) {}

  record Appeal(String reason) {}

  record Settings(String keyword) {}

  record Config(int revision, Settings settings, String reason) {}

  static final UUID CONFIG = new UUID(0, 1);

  static String source(String url) {
    var u = URI.create(clean(url, 500));
    check(
      "https".equals(u.getScheme()) &&
        u.getHost() != null &&
        u.getUserInfo() == null
    );
    check(u.toASCIIString().length() <= 512);
    return u.toASCIIString();
  }

  @PostMapping("/articles")
  Map<String, ?> publish(@RequestBody Article body) {
    var actor = s.admin("publish");
    return s.write(body, () -> {
      var id = body.articleId == null ? UUID.randomUUID() : body.articleId;
      int revision = 1;
      if (body.articleId != null) {
        var previous = s.row(
          "SELECT author,revision FROM article_revision WHERE article_ref=? ORDER BY revision DESC LIMIT 1",
          bin(id)
        );
        permit(actor.equals(ref(previous, "author")));
        revision = ((Number) previous.get("revision")).intValue() + 1;
      }
      check(
        body.draft ||
          (body.publishAt != null &&
            body.publishAt.isAfter(Instant.EPOCH) &&
            body.publishAt.isBefore(Instant.parse("9999-01-01T00:00:00Z")))
      );
      db.update(
        "INSERT INTO article_revision VALUES(?,?,?,?,?,?,?)",
        bin(UUID.randomUUID()),
        bin(id),
        revision,
        bin(actor),
        source(body.source),
        clean(body.text, 10000),
        body.draft ? null : ts(body.publishAt)
      );
      s.audit(id, body.draft ? "DRAFT" : "PUBLISH", "Revision " + revision);
      return Map.of("articleId", id);
    });
  }

  @GetMapping("/articles")
  Map<String, ?> articles() {
    var a = s.access.actor();
    boolean admin = a.role().equals("ADMIN");
    if (admin) s.admin("publish");
    else s.citizen();
    String suffix = admin
      ? "WHERE author=?"
      : "WHERE publish_at<=CURRENT_TIMESTAMP(6) AND revision=(SELECT MAX(b.revision) FROM article_revision b WHERE b.article_ref=a.article_ref AND b.publish_at<=CURRENT_TIMESTAMP(6))";
    return Map.of(
      "items",
      db.query(
        "SELECT * FROM article_revision a " +
          suffix +
          " ORDER BY publish_at DESC,revision DESC",
        (r, i) ->
          new Edition(
            uuid(r.getBytes("article_ref")),
            r.getInt("revision"),
            r.getString("body"),
            r.getString("source_uri"),
            r.getTimestamp("publish_at") == null
              ? null
              : r.getTimestamp("publish_at").toInstant(),
            admin
          ),
        admin ? new Object[] { bin(a.id()) } : new Object[] {}
      )
    );
  }

  Map<String, Object> content(UUID id) {
    check(id != null);
    return s.row(
      "SELECT id AS post_id,author,body,'post' AS kind FROM post WHERE id=? UNION ALL SELECT post_id,author,body,'reply' AS kind FROM reply WHERE id=?",
      bin(id),
      bin(id)
    );
  }

  @PostMapping("/reports")
  Map<String, ?> report(@RequestBody Report body) {
    var actor = s.citizen();
    return s.write(body, () -> {
      var c = content(body.resourceId);
      s.view(ref(c, "post_id"));
      permit(!actor.equals(ref(c, "author")));
      if (c.get("kind").equals("reply")) visible(
        s.exists(
          "SELECT id FROM reply WHERE id=? AND hidden=FALSE",
          bin(body.resourceId)
        )
      );
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO moderation_case(id,resource,reporter,reason,snapshot) VALUES(?,?,?,?,?)",
        bin(id),
        bin(body.resourceId),
        bin(actor),
        clean(body.reason, 190),
        c.get("body")
      );
      return Map.of("reportId", id);
    });
  }

  record CaseView(
    UUID reportId,
    String reason,
    String text,
    String signal,
    String decision,
    String appeal,
    String outcome,
    boolean canReview
  ) {}

  @GetMapping("/reports")
  Map<String, ?> reports() {
    var actor = s.access.actor();
    boolean admin = actor.role().equals("ADMIN");
    if (admin) s.admin("moderate");
    else s.citizen();
    var items = new ArrayList<CaseView>();
    for (var row : db.queryForList(
      "SELECT c.*,a.reason AS appeal_reason,a.decision AS outcome FROM moderation_case c LEFT JOIN appeal a ON a.case_id=c.id"
    )) {
      var c = content(ref(row, "resource"));
      boolean owner = actor.id().equals(ref(c, "author"));
      if (!admin && (!owner || !"HIDE".equals(row.get("decision")))) continue;
      items.add(
        new CaseView(
          ref(row, "id"),
          admin ? (String) row.get("reason") : "Content hidden",
          (String) row.get("snapshot"),
          Objects.toString(row.get("ai_signal"), ""),
          Objects.toString(row.get("decision"), ""),
          Objects.toString(row.get("appeal_reason"), ""),
          Objects.toString(row.get("outcome"), ""),
          admin &&
            !owner &&
            !actor.id().equals(ref(row, "moderator")) &&
            !actor.id().equals(ref(row, "reporter"))
        )
      );
    }
    return Map.of("items", items);
  }

  @PostMapping("/reports/{id}/decisions")
  Map<String, ?> decide(@PathVariable UUID id, @RequestBody Decision d) {
    var actor = s.admin("moderate");
    return s.write(d, () -> {
      var row = s.row("SELECT * FROM moderation_case WHERE id=?", bin(id));
      var resource = ref(row, "resource");
      var c = content(resource);
      permit(
        !actor.equals(ref(c, "author")) && !actor.equals(ref(row, "reporter"))
      );
      check(d.decision != null);
      String table = (String) c.get("kind");
      if (row.get("decision") == null) {
        check(Set.of("HIDE", "DISMISS").contains(d.decision));
        if (d.decision.equals("HIDE")) {
          state(row.get("snapshot").equals(c.get("body")));
          state(
            db.update(
              "UPDATE " +
                table +
                " SET hidden=TRUE WHERE id=? AND hidden=FALSE",
              bin(resource)
            ) == 1
          );
        }
        db.update(
          "UPDATE moderation_case SET decision=?,moderator=? WHERE id=?",
          d.decision,
          bin(actor),
          bin(id)
        );
      } else {
        permit(!actor.equals(ref(row, "moderator")));
        check(Set.of("RESTORE", "UPHOLD").contains(d.decision));
        state(
          db.update(
            "UPDATE appeal SET decision=?,reviewer=? WHERE case_id=? AND decision IS NULL",
            d.decision,
            bin(actor),
            bin(id)
          ) == 1
        );
        if (d.decision.equals("RESTORE")) db.update(
          "UPDATE " + table + " SET hidden=FALSE WHERE id=?",
          bin(resource)
        );
      }
      s.audit(id, d.decision, d.reason);
      return Map.of("reportId", id);
    });
  }

  @PostMapping("/reports/{id}/appeals")
  Map<String, ?> appeal(@PathVariable UUID id, @RequestBody Appeal d) {
    var actor = s.citizen();
    return s.write(d, () -> {
      var row = s.row(
        "SELECT resource FROM moderation_case WHERE id=? AND decision='HIDE'",
        bin(id)
      );
      permit(actor.equals(ref(content(ref(row, "resource")), "author")));
      var appeal = UUID.randomUUID();
      db.update(
        "INSERT INTO appeal(id,case_id,citizen,reason) VALUES(?,?,?,?)",
        bin(appeal),
        bin(id),
        bin(actor),
        clean(d.reason, 190)
      );
      return Map.of("appealId", appeal);
    });
  }

  @GetMapping("/configuration")
  Map<String, ?> config() {
    s.admin("moderate");
    var r = s.row(
      "SELECT * FROM moderation_config ORDER BY revision DESC LIMIT 1"
    );
    return Map.of(
      "id",
      CONFIG,
      "revision",
      r.get("revision"),
      "keyword",
      r.get("keyword")
    );
  }

  @PutMapping("/configuration/{id}")
  Map<String, ?> configure(@PathVariable UUID id, @RequestBody Config body) {
    s.admin("moderate");
    return s.write(body, () -> {
      check(CONFIG.equals(id) && body.settings != null);
      state(
        body.revision ==
          db.queryForObject(
            "SELECT MAX(revision)+1 FROM moderation_config",
            Integer.class
          )
      );
      db.update(
        "INSERT INTO moderation_config VALUES(?,?)",
        body.revision,
        clean(body.settings.keyword, 40).toLowerCase(Locale.ROOT)
      );
      s.audit(id, "MOCK_RULE", body.reason);
      db.update(
        "INSERT INTO policy_history(actor,target,revision,old_value,new_value,reason_ref) VALUES(?,?,?,?,?,?)",
        Store.bin(s.admin("moderate")), Store.bin(id), body.revision,
        "masked v"+(body.revision-1),
        "masked v"+body.revision,
        Store.digest(body.reason.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      );
      return Map.of("revision", body.revision);
    });
  }

  @GetMapping("/configuration/history")
  Map<String, ?> policyHistory() {
    s.admin("moderate");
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
