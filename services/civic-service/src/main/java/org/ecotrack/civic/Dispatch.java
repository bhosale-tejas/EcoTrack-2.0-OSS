package org.ecotrack.civic;

import static org.ecotrack.civic.Policy.*;
import static org.ecotrack.civic.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
class Dispatch {

  static final UUID SYSTEM = new UUID(0, 0);
  final Store store;
  final Policy policy;
  final JdbcTemplate db;
  final Access access;

  Dispatch(Store store, Access access) {
    this.store = store;
    this.policy = store.policy;
    this.db = store.db;
    this.access = access;
  }

  record Job(
    UUID id,
    UUID citizen,
    String status,
    Category category,
    double lat,
    double lon,
    UUID assignment,
    UUID worker,
    UUID resolution,
    Instant created
  ) {
    void in(String... states) {
      state(Arrays.asList(states).contains(status));
    }

    void read(Access.Actor a) {
      switch (a.role()) {
        case "CITIZEN" -> visible(citizen.equals(a.id()));
        case "WORKER" -> visible(a.id().equals(worker));
        default -> a.require("civic.read");
      }
    }
  }

  Job job(UUID id) {
    var rows = db.query(
      """
      SELECT c.*,a.id aid,a.worker_id,r.id rid FROM complaint c
      LEFT JOIN assignment a ON a.complaint_id=c.id AND a.active_slot=1
      LEFT JOIN resolution r ON r.assignment_id=a.id WHERE c.id=?
      """,
      (r, n) ->
        new Job(
          id,
          uuid(r.getBytes("citizen")),
          r.getString("state"),
          Category.valueOf(r.getString("category")),
          r.getDouble("latitude"),
          r.getDouble("longitude"),
          r.getBytes("aid") == null ? null : uuid(r.getBytes("aid")),
          r.getBytes("worker_id") == null ? null : uuid(r.getBytes("worker_id")),
          r.getBytes("rid") == null ? null : uuid(r.getBytes("rid")),
          r.getTimestamp("created_at").toInstant()
        ),
      bin(id)
    );
    visible(!rows.isEmpty());
    return rows.getFirst();
  }

  Job assigned(UUID assignment) {
    var rows = db.queryForList(
      "SELECT complaint_id FROM assignment WHERE id=? AND active_slot=1",
      byte[].class,
      bin(assignment)
    );
    visible(!rows.isEmpty());
    return job(uuid(rows.getFirst()));
  }

  void transition(Job j, UUID actor, String next, String reason) {
    state(
      db.update(
        "UPDATE complaint SET state=?,version=version+1 WHERE id=? AND state=?",
        next,
        bin(j.id),
        j.status
      ) == 1
    );
    db.update(
      "INSERT INTO transition_log(complaint_id,actor,previous_state,next_state,reason) VALUES(?,?,?,?,?)",
      bin(j.id),
      bin(actor),
      j.status,
      next,
      reason
    );
    store.audit(actor, next, j.id, reason);
  }

  void release(Job j) {
    state(
      db.update("UPDATE assignment SET active_slot=NULL WHERE id=? AND active_slot=1", bin(j.assignment)) ==
        1
    );
    state(
      db.update(
        "UPDATE worker SET active_count=active_count-1 WHERE id=? AND active_count>0",
        bin(j.worker)
      ) == 1
    );
  }

  record Candidate(UUID workerId, double score) {}

  List<Candidate> rank(Job j) {
    var workers = db.query(
      """
      SELECT w.* FROM worker w JOIN skill s ON w.id=s.worker_id
      WHERE w.available=TRUE AND w.active_count<LEAST(w.capacity,?) AND w.located>=?
      AND w.area=? AND s.category=? AND w.id<>?
      """,
      (r, i) -> {
        var km = distance(j.lat, j.lon, r.getDouble("latitude"), r.getDouble("longitude"));
        return new Candidate(
          uuid(r.getBytes("id")),
          km <= policy.radius() ? policy.score(km, r.getInt("active_count")) : Double.POSITIVE_INFINITY
        );
      },
      policy.capacity(),
      ts(Instant.now().minusSeconds(policy.freshMinutes() * 60L)),
      area(j.lat, j.lon),
      j.category.name(),
      bin(j.citizen)
    );
    return workers
      .stream()
      .filter(w -> Double.isFinite(w.score) && !w.workerId.equals(j.worker))
      .sorted(Comparator.comparingDouble(Candidate::score).thenComparing(w -> w.workerId.toString()))
      .filter(w -> access.authorized(w.workerId))
      .toList();
  }

  UUID reserve(Job j, UUID actor, UUID target, String reason) {
    j.in("SUBMITTED", "ASSIGNED", "IN_PROGRESS", "ADMIN_REVIEW");
    var choices = rank(j);
    if (target == null && choices.isEmpty()) {
      db.update(
        "UPDATE complaint SET retry_at=? WHERE id=?",
        ts(Instant.now().plusSeconds(60L * policy.retryMinutes())),
        bin(j.id)
      );
      return null;
    }
    UUID worker = target == null ? choices.getFirst().workerId : target;
    state(choices.stream().anyMatch(w -> w.workerId.equals(worker)));
    if (j.assignment != null) {
      if (j.status.equals("ADMIN_REVIEW")) {
        access.actor().require("civic.review");
        review(j, actor, "REASSIGN");
      }
      release(j);
    }
    state(
      db.update(
        """
        UPDATE worker SET active_count=active_count+1 WHERE id=? AND available=TRUE
        AND located>=? AND active_count<LEAST(capacity,?)
        """,
        bin(worker),
        ts(Instant.now().minusSeconds(60L * policy.freshMinutes())),
        policy.capacity()
      ) == 1
    );
    UUID aid = UUID.randomUUID();
    db.update(
      "INSERT INTO assignment(id,complaint_id,worker_id,assigned_by,reason,active_slot) VALUES(?,?,?,?,?,1)",
      bin(aid),
      bin(j.id),
      bin(worker),
      bin(actor),
      reason
    );
    transition(j, actor, "ASSIGNED", reason);
    store.event(
      j.id,
      j.assignment == null ? "Assigned" : "Reassigned",
      Map.of("complaintId", j.id, "citizenId", j.citizen, "workerId", worker, "assignmentId", aid)
    );
    return aid;
  }

  void review(Job j, UUID actor, String decision) {
    state(
      db.update(
        "UPDATE review_case SET decision=?,reviewer=? WHERE complaint_id=? AND decision IS NULL",
        decision,
        bin(actor),
        bin(j.id)
      ) == 1
    );
  }

  void close(Job j, UUID actor, String reason) {
    j.in("RESOLUTION_SUBMITTED");
    state(
      j.resolution != null &&
        db.queryForObject(
          "SELECT COUNT(DISTINCT kind) FROM evidence WHERE assignment_id=? AND kind IN ('BEFORE','AFTER')",
          Integer.class,
          bin(j.assignment)
        ) == 2
    );
    state(
      db.update(
        "UPDATE resolution SET state='VERIFIED' WHERE id=? AND state='PENDING'",
        bin(j.resolution)
      ) == 1
    );
    release(j);
    transition(j, actor, "CLOSED", reason);
    store.event(
      j.id,
      "VerifiedClosed",
      Map.of("complaintId", j.id, "citizenId", j.citizen, "resolutionId", j.resolution, "workerId", j.worker)
    );
  }

  UUID escalate(Job j, int stage, UUID actor, String reason) {
    j.in("SUBMITTED", "ASSIGNED", "IN_PROGRESS", "ADMIN_REVIEW");
    check(stage == 1 || stage == 2);
    var existing = db.queryForList(
      "SELECT id FROM escalation WHERE complaint_id=? AND stage=?",
      byte[].class,
      bin(j.id),
      stage
    );
    if (!existing.isEmpty()) return uuid(existing.getFirst());
    var id = UUID.randomUUID();
    db.update("INSERT INTO escalation VALUES(?,?,?)", bin(id), bin(j.id), stage);
    transition(j, actor, j.status, reason);
    store.event(j.id, "Escalated", Map.of("complaintId", j.id, "stage", stage, "escalationId", id));
    return id;
  }
}
