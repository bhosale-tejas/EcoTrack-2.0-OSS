package org.ecotrack.community;

import static org.ecotrack.community.Space.*;
import static org.ecotrack.community.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/community")
@Transactional
class Groups {

  private final Space s;
  private final JdbcTemplate db;

  Groups(Space s) {
    this.s = s;
    db = s.db;
  }

  record Group(String name, String visibility) {}

  record Member(UUID accountId, String role) {}

  record Campaign(String title, Instant starts, Instant ends, UUID groupId) {}

  record Proof(List<UUID> evidenceIds) {}

  @PostMapping("/groups")
  Map<String, ?> create(@RequestBody Group body) {
    var actor = s.citizen();
    return s.write(body, () -> {
      check(
        "PUBLIC".equals(body.visibility) || "PRIVATE".equals(body.visibility)
      );
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO community_group VALUES(?,?,?,?)",
        bin(id),
        bin(actor),
        clean(body.name, 100),
        body.visibility
      );
      db.update(
        "INSERT INTO membership VALUES(?,?,?,'OWNER')",
        bin(UUID.randomUUID()),
        bin(id),
        bin(actor)
      );
      return Map.of("groupId", id);
    });
  }

  @GetMapping("/groups")
  Map<String, ?> groups() {
    var actor = s.citizen();
    return Map.of(
      "accountId",
      actor,
      "handle",
      s.handle(actor),
      "items",
      db.query("SELECT * FROM community_group ORDER BY name,id", (r, i) -> {
        var id = uuid(r.getBytes("id"));
        var members = s.manager(id, actor)
          ? db.query(
              "SELECT * FROM membership WHERE group_id=? ORDER BY id",
              (m, n) ->
                Map.of(
                  "accountId",
                  uuid(m.getBytes("member_ref")),
                  "handle",
                  s.handle(uuid(m.getBytes("member_ref"))),
                  "role",
                  m.getString("member_role")
                ),
              bin(id)
            )
          : List.of();
        return Map.of(
          "groupId",
          id,
          "name",
          r.getString("name"),
          "visibility",
          r.getString("visibility"),
          "role",
          s.role(id, actor),
          "members",
          members
        );
      })
    );
  }

  @PostMapping("/groups/{id}/members")
  Map<String, ?> member(@PathVariable UUID id, @RequestBody Member body) {
    var actor = s.citizen();
    return s.write(body, () -> {
      check(body.accountId != null && body.role != null);
      var group = s.row(
        "SELECT visibility FROM community_group WHERE id=?",
        bin(id)
      );
      var target = body.accountId;
      String old = s.role(id, target),
        next = body.role;
      permit(!old.equals("OWNER"));
      if (actor.equals(target)) {
        if (next.equals("JOIN")) {
          state(old.equals("NONE"));
          next = group.get("visibility").equals("PRIVATE")
            ? "PENDING"
            : "MEMBER";
        } else permit(next.equals("REMOVE") && !old.equals("NONE"));
      } else {
        permit(s.manager(id, actor));
        visible(!old.equals("NONE"));
        if (!s.role(id, actor).equals("OWNER")) permit(
          !old.equals("MODERATOR") && !next.equals("MODERATOR")
        );
        check(Set.of("MEMBER", "REMOVE", "MODERATOR").contains(next));
        state(
          !next.equals(old) &&
            (!next.equals("MODERATOR") || old.equals("MEMBER"))
        );
      }
      var mid = UUID.randomUUID();
      if (!old.equals("NONE")) {
        mid = uuid(
          db.queryForObject(
            "SELECT id FROM membership WHERE group_id=? AND member_ref=?",
            byte[].class,
            bin(id),
            bin(target)
          )
        );
        db.update("DELETE FROM membership WHERE id=?", bin(mid));
      }
      if (!next.equals("REMOVE")) db.update(
        "INSERT INTO membership VALUES(?,?,?,?)",
        bin(mid),
        bin(id),
        bin(target),
        next
      );
      s.audit(id, "MEMBERSHIP", target + " " + next);
      return Map.of("membershipId", mid);
    });
  }

  @PostMapping("/campaigns")
  Map<String, ?> campaign(@RequestBody Campaign body) {
    var actor = s.citizen();
    return s.write(body, () -> {
      check(
        body.starts != null &&
          body.ends != null &&
          body.ends.isAfter(body.starts) &&
          body.starts.isAfter(Instant.now()) &&
          body.ends.isBefore(Instant.parse("9999-01-01T00:00:00Z"))
      );
      if (body.groupId != null) permit(s.manager(body.groupId, actor));
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO campaign VALUES(?,?,?,?,?,?)",
        bin(id),
        bin(actor),
        clean(body.title, 160),
        ts(body.starts),
        ts(body.ends),
        key(body.groupId)
      );
      return Map.of("campaignId", id);
    });
  }

  @GetMapping("/campaigns")
  Map<String, ?> campaigns() {
    var actor = s.citizen();
    var items = new ArrayList<Object>();
    for (var row : db.queryForList(
      "SELECT * FROM campaign ORDER BY starts DESC,id"
    )) {
      var id = ref(row, "id");
      var group = ref(row, "group_id");
      if (!s.allowed(group, actor)) continue;
      boolean organizer =
        actor.equals(ref(row, "organizer")) &&
        (group == null || s.manager(group, actor));
      var people = db.query(
        "SELECT * FROM participant WHERE campaign_id=?" +
          (organizer ? "" : " AND citizen=?"),
        (r, n) ->
          Map.of(
            "participantId",
            uuid(r.getBytes("id")),
            "handle",
            s.handle(uuid(r.getBytes("citizen"))),
            "verified",
            r.getBytes("verified_by") != null
          ),
        organizer
          ? new Object[] { bin(id) }
          : new Object[] { bin(id), bin(actor) }
      );
      items.add(
        Map.of(
          "campaignId",
          id,
          "title",
          row.get("title"),
          "starts",
          time(id, "starts"),
          "ends",
          time(id, "ends"),
          "organizer",
          organizer,
          "participants",
          people,
          "canRegister",
          !actor.equals(ref(row, "organizer")) &&
            (group == null || s.member(group, actor)) &&
            people.isEmpty() &&
            Instant.now().isBefore(time(id, "starts"))
        )
      );
    }
    return Map.of("items", items);
  }

  private Instant time(UUID id, String col) {
    return db
      .queryForObject(
        "SELECT " + col + " FROM campaign WHERE id=?",
        java.sql.Timestamp.class,
        bin(id)
      )
      .toInstant();
  }

  @PostMapping("/campaigns/{id}/registration")
  Map<String, ?> register(@PathVariable UUID id) {
    var actor = s.citizen();
    return s.write(id, () -> {
      var row = s.row("SELECT * FROM campaign WHERE id=?", bin(id));
      var g = ref(row, "group_id");
      visible(g == null || s.member(g, actor));
      permit(!actor.equals(ref(row, "organizer")));
      state(Instant.now().isBefore(time(id, "starts")));
      var pid = UUID.randomUUID();
      db.update(
        "INSERT INTO participant(id,campaign_id,citizen) VALUES(?,?,?)",
        bin(pid),
        bin(id),
        bin(actor)
      );
      return Map.of("participantId", pid);
    });
  }

  @PostMapping("/participants/{id}/verification")
  Map<String, ?> verify(@PathVariable UUID id, @RequestBody Proof proof) {
    var actor = s.citizen();
    return s.write(proof, () -> {
      var row = s.row(
        "SELECT p.*,c.organizer,c.group_id FROM participant p JOIN campaign c ON c.id=p.campaign_id WHERE p.id=?",
        bin(id)
      );
      var person = ref(row, "citizen");
      var campaign = ref(row, "campaign_id");
      var g = ref(row, "group_id");
      permit(
        !actor.equals(person) &&
          actor.equals(ref(row, "organizer")) &&
          (g == null || (s.manager(g, actor) && s.member(g, person)))
      );
      state(
        row.get("verified_by") == null &&
          !Instant.now().isBefore(time(campaign, "starts"))
      );
      Media.attach(db, actor, proof.evidenceIds, null, id);
      state(
        db.update(
          "UPDATE participant SET verified_by=?,verified_at=CURRENT_TIMESTAMP WHERE id=? AND verified_by IS NULL",
          bin(actor),
          bin(id)
        ) == 1
      );
      s.audit(id, "VERIFIED", "Attendance evidence attached");
      s.store.event(
        campaign,
        "Campaign.ParticipationVerified",
        Map.of("campaignId", campaign, "participantId", id, "citizenId", person)
      );
      return Map.of("participantId", id);
    });
  }
}
