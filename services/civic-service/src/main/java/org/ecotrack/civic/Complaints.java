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
import org.springframework.web.multipart.MultipartFile;

@RestController
@Transactional
@RequestMapping("/api/v1/civic")
class Complaints {

  final Dispatch ops;
  final Access access;
  final Store store;
  final JdbcTemplate db;
  final Evidence evidence;

  Complaints(Dispatch ops, Evidence evidence) {
    this.ops = ops;
    this.evidence = evidence;
    access = ops.access;
    store = ops.store;
    db = ops.db;
  }

  record Submission(
    @NotBlank @Size(max = 191) String title,
    @NotBlank @Size(max = 8000) String description,
    @NotNull Category category,
    @NotNull @Min(-90) @Max(90) Double latitude,
    @NotNull @Min(-180) @Max(180) Double longitude,
    @NotNull Priority priority,
    List<UUID> evidenceIds
  ) {}

  record Reason(@NotBlank @Size(max = 191) String reason) {}

  record Remark(Priority priority, @NotBlank @Size(max = 191) String reason) {}

  record OverrideSla(
    @NotNull Category category,
    @NotNull Priority priority,
    @Min(1) @Max(31536000) int duration,
    @NotBlank @Size(max = 191) String reason
  ) {}

  record Stage(int stage, @NotBlank @Size(max = 191) String reason) {}

  int seconds(Category category, Priority priority) {
    return db
      .queryForList(
        "SELECT duration_seconds FROM sla_policy WHERE category=? AND priority=? ORDER BY revision DESC LIMIT 1",
        Integer.class,
        category.name(),
        priority.name()
      )
      .stream()
      .findFirst()
      .orElse(ops.policy.seconds(priority));
  }

  Instant warning(Instant start, int seconds) {
    return start.plusMillis(10L * seconds * ops.policy.warningPercent());
  }

  @GetMapping(value="/complaints/{id}/evidence/{fileId}",produces="image/png")
  org.springframework.http.ResponseEntity<byte[]> preview(@PathVariable UUID id,@PathVariable UUID fileId){
    var a=access.actor();
    ops.job(id).read(a);
    return evidence.preview(id,fileId,a.id());
  }

  @PostMapping("/files")
  @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
  Map<String, ?> file(@RequestParam MultipartFile file) throws java.io.IOException {
    var a = access.actor();
    if (!a.role().equals("CITIZEN")) a.require("WORKER");
    return evidence.upload(a, file);
  }

  @PostMapping("/complaints")
  Map<String, ?> submit(@Valid @RequestBody Submission f) {
    var a = access.actor();
    a.require("CITIZEN");
    check(
      Double.isFinite(f.latitude) &&
        Double.isFinite(f.longitude) &&
        Math.abs(f.latitude) <= 90 &&
        Math.abs(f.longitude) <= 180
    );
    return store.once(a, f, () -> {
      UUID id = UUID.randomUUID();
      String ref = "ECO-" + id;
      var now = Instant.now();
      int duration = seconds(f.category, f.priority);
      db.update(
        """
        INSERT INTO complaint(id,citizen,reference,title,description,category,requested,priority,latitude,longitude,state,created_at,warning_at,due,retry_at)
        VALUES(?,?,?,?,?,?,?,?,?,?,'NEW',?,?,?,?)
        """,
        bin(id),
        bin(a.id()),
        ref,
        f.title,
        f.description,
        f.category.name(),
        f.priority.name(),
        f.priority.name(),
        f.latitude,
        f.longitude,
        ts(now),
        ts(warning(now, duration)),
        ts(now.plusSeconds(duration)),
        ts(now)
      );
      evidence.attach(f.evidenceIds, a.id(), id, null, "REPORT");
      ops.transition(ops.job(id), a.id(), "SUBMITTED", "Registered");
      store.event(id, "Submitted", Map.of("complaintId", id, "citizenId", a.id(), "region", "cell_" + (int)Math.floor(f.latitude) + "_" + (int)Math.floor(f.longitude)));
      return Map.of("complaintId", id, "reference", ref);
    });
  }

  @PostMapping("/complaints/{id}/cancellations")
  Map<String, ?> cancel(@PathVariable UUID id, @Valid @RequestBody Reason f) {
    var a = access.actor();
    a.require("CITIZEN");
    return store.once(a, f, () -> {
      var j = ops.job(id);
      j.read(a);
      j.in("SUBMITTED");
      ops.transition(j, a.id(), "CANCELLED", f.reason);
      return Map.of("complaintId", id);
    });
  }

  @PostMapping("/complaints/{id}/remarks")
  Map<String, ?> remark(@PathVariable UUID id, @Valid @RequestBody Remark f) {
    var a = access.actor();
    a.require("civic.review");
    return store.once(a, f, () -> {
      var j = ops.job(id);
      j.in("SUBMITTED", "ASSIGNED", "IN_PROGRESS", "ADMIN_REVIEW");
      if (f.priority != null) {
        int duration = seconds(j.category(), f.priority);
        db.update(
          "UPDATE complaint SET priority=?,warning_at=?,due=? WHERE id=?",
          f.priority.name(),
          ts(warning(j.created(), duration)),
          ts(j.created().plusSeconds(duration)),
          bin(id)
        );
        store.audit(a.id(), "priority." + f.priority, id, f.reason);
      }
      ops.transition(j, a.id(), j.status(), f.reason);
      return Map.of("complaintId", id);
    });
  }

  @PostMapping("/complaints/{id}/escalations")
  Map<String, ?> stage(@PathVariable UUID id, @Valid @RequestBody Stage f) {
    var a = access.actor();
    a.require("civic.review");
    return store.once(a, f, () ->
      Map.of("escalationId", ops.escalate(ops.job(id), f.stage, a.id(), f.reason))
    );
  }

  @PutMapping("/sla/{id}")
  Map<String, ?> sla(@PathVariable UUID id, @Valid @RequestBody OverrideSla f) {
    var a = access.actor();
    a.require("civic.policy");
    return store.once(a, f, () -> {
      int rev =
        1 +
        db.queryForObject(
          "SELECT COUNT(*) FROM sla_policy WHERE category=? AND priority=?",
          Integer.class,
          f.category.name(),
          f.priority.name()
        );
      db.update(
        "INSERT INTO sla_policy VALUES(?,?,?,?,?)",
        bin(id),
        f.category.name(),
        f.priority.name(),
        rev,
        f.duration
      );
      store.audit(a.id(), "sla.update", id, f.reason);
      return Map.of("policyId", id);
    });
  }
}
