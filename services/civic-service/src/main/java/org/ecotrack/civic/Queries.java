package org.ecotrack.civic;

import static org.ecotrack.civic.Dispatch.*;
import static org.ecotrack.civic.Store.*;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@Transactional(
  readOnly = true,
  isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ
)
@RequestMapping("/api/v1/civic")
class Queries {

  private final Dispatch ops;
  private final Access access;
  private final JdbcTemplate db;

  Queries(Dispatch ops) {
    this.ops = ops;
    this.access = ops.access;
    this.db = ops.db;
  }

  record Page(List<?> items, String nextCursor) {}

  Page page(List<?> items, Map<String, String> params) {
    check(
      Set.of("cursor", "limit", "filter", "sort").containsAll(params.keySet()) &&
        params.getOrDefault("sort", "created").equals("created")
    );
    int limit = Integer.parseInt(params.getOrDefault("limit", "20"));
    int start = params.containsKey("cursor")
      ? Integer.parseInt(new String(Base64.getUrlDecoder().decode(params.get("cursor"))))
      : 0;
    check(limit >= 1 && limit <= 100 && start >= 0 && start <= items.size());
    int end = Math.min(start + limit, items.size());
    return new Page(
      items.subList(start, end),
      end < items.size() ? Base64.getUrlEncoder().encodeToString(Integer.toString(end).getBytes()) : null
    );
  }

  @GetMapping("/complaints")
  Page list(@RequestParam Map<String, String> params) {
    return summaries(params, false);
  }

  @GetMapping("/assignments/unassigned")
  Page queue(@RequestParam Map<String, String> params) {
    access.actor().require("civic.assign");
    return summaries(params, true);
  }

  private Page summaries(Map<String, String> params, boolean queue) {
    var a = access.actor();
    var args = new ArrayList<Object>();
    String sql =
      "SELECT c.* FROM complaint c LEFT JOIN assignment a ON a.complaint_id=c.id AND a.active_slot=1 WHERE 1=1";
    if (queue) sql += " AND c.state='SUBMITTED'";
    else switch (a.role()) {
      case "CITIZEN" -> {
        sql += " AND c.citizen=?";
        args.add(bin(a.id()));
      }
      case "WORKER" -> {
        sql += " AND a.worker_id=?";
        args.add(bin(a.id()));
      }
      default -> a.require("civic.read");
    }
    if (params.containsKey("filter")) {
      String filter = params.get("filter");
      check(
        Set.of(
          "SUBMITTED",
          "ASSIGNED",
          "IN_PROGRESS",
          "RESOLUTION_SUBMITTED",
          "ADMIN_REVIEW",
          "CANCELLED",
          "CLOSED"
        ).contains(filter)
      );
      sql += " AND c.state=?";
      args.add(filter);
    }
    return page(
      db.query(
        sql + " ORDER BY c.created_at DESC,c.id",
        (r, n) -> {
          var row = new LinkedHashMap<String, Object>();
          row.put("complaintId", uuid(r.getBytes("id")));
          row.put("reference", r.getString("reference"));
          if (!queue) {
            row.put("status", r.getString("state"));
            row.put("category", r.getString("category"));
          }
          return row;
        },
        args.toArray()
      ),
      params
    );
  }

  @GetMapping("/complaints/{id}")
  Map<String, Object> detail(@PathVariable UUID id) {
    var a = access.actor();
    var j = ops.job(id);
    j.read(a);
    var result = new LinkedHashMap<String, Object>();
    db.query(
      "SELECT * FROM complaint WHERE id=?",
      r -> {
        for (String field : List.of(
          "reference",
          "description",
          "title",
          "category",
          "priority",
          "requested",
          "latitude",
          "longitude"
        ))
          result.put(field, r.getObject(field));
        result.put("due", r.getTimestamp("due").toInstant());
      },
      bin(id)
    );
    result.put("status", j.status());
    if (j.assignment() != null) result.put("assignmentId", j.assignment());
    if (j.resolution() != null) {
      result.put("resolutionId", j.resolution());
      result.put(
        "summary",
        db.queryForObject("SELECT summary FROM resolution WHERE id=?", String.class, bin(j.resolution()))
      );
    }
    if (a.role().equals("ADMIN")) {
      result.put(
        "assignments",
        db.query(
          "SELECT * FROM assignment WHERE complaint_id=? ORDER BY created_at",
          (r, n) ->
            Map.of(
              "workerId",
              uuid(r.getBytes("worker_id")),
              "reason",
              r.getString("reason"),
              "occurredAt",
              r.getTimestamp("created_at").toInstant()
            ),
          bin(id)
        )
      );
      db.query(
        "SELECT * FROM review_case WHERE complaint_id=? AND decision IS NULL",
        r -> {
          result.put("reviewId", uuid(r.getBytes("id")));
          result.put("kind", r.getString("kind"));
        },
        bin(id)
      );
    }
    result.put(
      "evidence",
      db.query(
        "SELECT kind,media,created_at,id FROM evidence WHERE complaint_id=? ORDER BY created_at",
        (r, n) ->
          Map.of(
            "fileId", uuid(r.getBytes(4)),
            "kind",
            r.getString(1),
            "media",
            r.getString(2),
            "occurredAt",
            r.getTimestamp(3).toInstant()
          ),
        bin(id)
      )
    );
    return result;
  }

  @GetMapping("/complaints/{id}/history")
  Page history(@PathVariable UUID id, @RequestParam Map<String, String> params) {
    ops.job(id).read(access.actor());
    check(!params.containsKey("filter"));
    return page(
      db.query(
        "SELECT * FROM transition_log WHERE complaint_id=? ORDER BY id",
        (r, n) ->
          Map.of(
            "status",
            r.getString("next_state"),
            "occurredAt",
            r.getTimestamp("created_at").toInstant(),
            "reason",
            r.getString("reason")
          ),
        bin(id)
      ),
      params
    );
  }

  @GetMapping("/complaints/{id}/{view:ranking|candidates}")
  Page rank(@PathVariable UUID id, @PathVariable String view, @RequestParam Map<String, String> params) {
    access.actor().require("civic.assign");
    check(!params.containsKey("filter"));
    var ranking = ops.rank(ops.job(id));
    return page(
      view.equals("ranking")
        ? ranking
        : ranking
            .stream()
            .map(w -> Map.of("workerId", w.workerId(), "available", true))
            .toList(),
      params
    );
  }

  @GetMapping("/workers/me/performance")
  Page metrics(@RequestParam Map<String, String> params) {
    var a = access.actor();
    a.require("WORKER");
    check(!params.containsKey("filter"));
    var active = db.queryForObject(
      "SELECT COUNT(*) FROM assignment WHERE worker_id=? AND active_slot=1",
      Integer.class,
      bin(a.id())
    );
    var verified = db.queryForObject(
      "SELECT COUNT(*) FROM assignment a JOIN resolution r ON r.assignment_id=a.id WHERE a.worker_id=? AND r.state='VERIFIED'",
      Integer.class,
      bin(a.id())
    );
    return page(
      List.of(Map.of("period", "active", "count", active), Map.of("period", "verified", "count", verified)),
      params
    );
  }
}
