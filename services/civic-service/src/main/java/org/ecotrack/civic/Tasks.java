package org.ecotrack.civic;

import static org.ecotrack.civic.Dispatch.*;
import static org.ecotrack.civic.Policy.*;
import static org.ecotrack.civic.Store.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@Transactional
@RequestMapping("/api/v1/civic")
class Tasks {

  final Dispatch ops;
  final Access access;
  final Store store;
  final JdbcTemplate db;
  final Evidence evidence;

  Tasks(Dispatch ops, Evidence evidence) {
    this.ops = ops;
    this.evidence = evidence;
    access = ops.access;
    store = ops.store;
    db = ops.db;
  }

  record Availability(@NotNull Boolean available, Double latitude, Double longitude) {}

  record Settings(
    @NotEmpty Set<@NotNull Category> skills,
    @NotBlank @Pattern(regexp = "-?[0-9]{1,2},-?[0-9]{1,3}") String area
  ) {}

  record Configuration(
    @Positive int revision,
    @Valid @NotNull Settings settings,
    @NotBlank @Size(max = 191) String reason
  ) {}

  record Assignment(@NotNull UUID workerId, @NotBlank @Size(max = 191) String reason) {}

  record Start(@NotEmpty List<UUID> evidenceIds) {}

  record Resolve(@NotBlank @Size(max = 4000) String summary, @NotEmpty List<UUID> evidenceIds) {}

  record Flag(@NotBlank @Size(max = 191) String reason, @NotEmpty List<UUID> evidenceIds) {}

  record Decision(@NotBlank String decision, @Size(max = 191) String reason) {}

  @PutMapping("/configuration/{id}")
  Map<String, ?> configure(@PathVariable UUID id, @Valid @RequestBody Configuration f) {
    var a = access.actor();
    a.require("civic.policy");
    return store.once(a, f, () -> {
      check(access.authorized(id));
      state(
        f.revision ==
          1 +
            db.queryForObject(
              "SELECT COUNT(*) FROM audit_log WHERE target=? AND operation='profile'",
              Integer.class,
              bin(id)
            )
      );
      if (f.revision == 1) db.update(
        "INSERT INTO worker(id,account_ref,available,capacity,area) VALUES(?,?,FALSE,?,?)",
        bin(id),
        bin(id),
        ops.policy.capacity(),
        f.settings.area
      );
      else {
        state(
          db.update(
            "UPDATE worker SET area=?,capacity=?,available=FALSE,latitude=NULL,longitude=NULL,located=NULL WHERE id=? AND active_count=0",
            f.settings.area,
            ops.policy.capacity(),
            bin(id)
          ) == 1
        );
        db.update("DELETE FROM skill WHERE worker_id=?", bin(id));
      }
      for (var skill : f.settings.skills) db.update("INSERT INTO skill VALUES(?,?)", bin(id), skill.name());
      store.audit(a.id(), "profile", id, f.reason);
      db.update(
        "INSERT INTO policy_history(actor,target,revision,old_value,new_value,reason_ref) VALUES(?,?,?,?,?,?)",
        Store.bin(a.id()), Store.bin(id), f.revision,
        "profile v"+(f.revision-1),
        "profile v"+f.revision,
        Store.digest(f.reason.getBytes(java.nio.charset.StandardCharsets.UTF_8))
      );
      return Map.of("revision", f.revision);
    });
  }

  @PutMapping("/workers/me/availability")
  Map<String, ?> availability(@Valid @RequestBody Availability f) {
    var a = access.actor();
    a.require("WORKER");
    check(
      f.available
        ? f.latitude != null &&
            f.longitude != null &&
            Math.abs(f.latitude) <= 90 &&
            Math.abs(f.longitude) <= 180
        : f.latitude == null && f.longitude == null
    );
    return store.once(a, f, () -> {
      state(
        db.update(
          "UPDATE worker SET available=?,latitude=?,longitude=?,located=? WHERE id=?",
          f.available,
          f.latitude,
          f.longitude,
          f.available ? ts(Instant.now()) : null,
          bin(a.id())
        ) == 1
      );
      store.audit(a.id(), f.available ? "available" : "offline", a.id(), null);
      return Map.of("workerId", a.id());
    });
  }

  @PostMapping("/complaints/{id}/assignments")
  Map<String, ?> assign(@PathVariable UUID id, @Valid @RequestBody Assignment f) {
    var a = access.actor();
    a.require("civic.assign");
    return store.once(a, f, () -> {
      var j = ops.job(id);
      j.in("SUBMITTED");
      return Map.of("assignmentId", ops.reserve(j, a.id(), f.workerId, f.reason));
    });
  }

  @PostMapping("/assignments/{id}/reassignments")
  Map<String, ?> reassign(@PathVariable UUID id, @Valid @RequestBody Assignment f) {
    var a = access.actor();
    a.require("civic.assign");
    return store.once(a, f, () ->
      Map.of("assignmentId", ops.reserve(ops.assigned(id), a.id(), f.workerId, f.reason))
    );
  }

  Job mine(UUID id) {
    var j = ops.assigned(id);
    j.read(access.actor());
    return j;
  }

  @PostMapping("/assignments/{id}/start")
  Map<String, ?> start(@PathVariable UUID id, @Valid @RequestBody Start f) {
    var a = access.actor();
    a.require("WORKER");
    return store.once(a, f, () -> {
      var j = mine(id);
      j.in("ASSIGNED");
      evidence.attach(f.evidenceIds, a.id(), j.id(), id, "BEFORE");
      ops.transition(j, a.id(), "IN_PROGRESS", "Started");
      return Map.of("assignmentId", id);
    });
  }

  @PostMapping("/assignments/{id}/resolutions")
  Map<String, ?> resolve(@PathVariable UUID id, @Valid @RequestBody Resolve f) {
    var a = access.actor();
    a.require("WORKER");
    return store.once(a, f, () -> {
      var j = mine(id);
      j.in("IN_PROGRESS");
      evidence.attach(f.evidenceIds, a.id(), j.id(), id, "AFTER");
      var rid = UUID.randomUUID();
      db.update(
        "INSERT INTO resolution VALUES(?,?,?,?,'PENDING')",
        bin(rid),
        bin(id),
        f.summary,
        ts(Instant.now().plusSeconds(3600L * ops.policy.verifyHours()))
      );
      ops.transition(j, a.id(), "RESOLUTION_SUBMITTED", "Awaiting citizen review");
      store.event(
        j.id(),
        "ResolutionSubmitted",
        Map.of("complaintId", j.id(), "resolutionId", rid, "assignmentId", id, "citizenId", j.citizen())
      );
      return Map.of("resolutionId", rid);
    });
  }

  UUID review(Job j, String kind, String reason) {
    check(reason != null && !reason.isBlank());
    var a = access.actor();
    var rid = UUID.randomUUID();
    db.update(
      "INSERT INTO review_case(id,complaint_id,kind,reporter,reason) VALUES(?,?,?,?,?)",
      bin(rid),
      bin(j.id()),
      kind,
      bin(a.id()),
      reason
    );
    ops.transition(j, a.id(), "ADMIN_REVIEW", reason);
    return rid;
  }

  @PostMapping("/assignments/{id}/flags")
  Map<String, ?> flag(@PathVariable UUID id, @Valid @RequestBody Flag f) {
    var a = access.actor();
    a.require("WORKER");
    return store.once(a, f, () -> {
      var j = mine(id);
      j.in("ASSIGNED", "IN_PROGRESS");
      evidence.attach(f.evidenceIds, a.id(), j.id(), id, "FLAG");
      return Map.of("reviewId", review(j, "FLAG", f.reason));
    });
  }

  @PostMapping("/resolutions/{id}/reviews")
  Map<String, ?> decide(@PathVariable UUID id, @Valid @RequestBody Decision f) {
    var a = access.actor();
    a.require("CITIZEN");
    return store.once(a, f, () -> {
      var rows = db.queryForList("SELECT assignment_id FROM resolution WHERE id=?", byte[].class, bin(id));
      visible(!rows.isEmpty());
      var j = ops.assigned(uuid(rows.getFirst()));
      j.read(a);
      j.in("RESOLUTION_SUBMITTED");
      if (f.decision.equals("CONFIRM")) {
        ops.close(j, a.id(), "Citizen confirmed");
        return Map.of("reviewId", id);
      }
      check(f.decision.equals("DISPUTE"));
      var rid = review(j, "DISPUTE", f.reason);
      db.update("UPDATE resolution SET state='DISPUTED' WHERE id=?", bin(id));
      store.event(j.id(), "Disputed", Map.of("complaintId", j.id(), "resolutionId", id, "reviewId", rid));
      return Map.of("reviewId", rid);
    });
  }

  @PostMapping("/disputes/{id}/decisions")
  Map<String, ?> dispute(@PathVariable UUID id, @Valid @RequestBody Decision f) {
    return adjudicate(id, f, "DISPUTE");
  }

  @PostMapping("/flags/{id}/reviews")
  Map<String, ?> flagDecision(@PathVariable UUID id, @Valid @RequestBody Decision f) {
    return adjudicate(id, f, "FLAG");
  }

  private Map<String, ?> adjudicate(UUID id, Decision f, String kind) {
    var a = access.actor();
    a.require("civic.review");
    return store.once(a, f, () -> {
      check(Set.of("REOPEN", "CLOSE").contains(f.decision) && f.reason != null && !f.reason.isBlank());
      var rows = db.queryForList(
        "SELECT complaint_id FROM review_case WHERE id=? AND kind=? AND decision IS NULL",
        byte[].class,
        bin(id),
        kind
      );
      visible(!rows.isEmpty());
      var j = ops.job(uuid(rows.getFirst()));
      j.in("ADMIN_REVIEW");
      ops.review(j, a.id(), f.decision);
      ops.release(j);
      var reopen = f.decision.equals("REOPEN");
      if (reopen) db.update("UPDATE complaint SET retry_at=CURRENT_TIMESTAMP(6) WHERE id=?", bin(j.id()));
      ops.transition(j, a.id(), reopen ? "SUBMITTED" : "CLOSED", f.reason);
      return Map.of(kind.equals("FLAG") ? "reviewId" : "decisionId", id);
    });
  }

  @GetMapping("/configuration/history")
  Map<String, ?> policyHistory() {
    access.actor().require("civic.policy");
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
