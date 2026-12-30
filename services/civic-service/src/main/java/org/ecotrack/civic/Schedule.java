package org.ecotrack.civic;

import static org.ecotrack.civic.Dispatch.*;
import static org.ecotrack.civic.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
class Schedule {

  private final Dispatch ops;
  private final JdbcTemplate db;
  private final TransactionTemplate tx;

  Schedule(Dispatch ops, TransactionTemplate tx) {
    this.ops = ops;
    this.db = ops.db;
    this.tx = tx;
  }

  @Scheduled(fixedDelay = 5000)
  void scan() {
    db.update(
      "UPDATE worker SET latitude=NULL,longitude=NULL,located=NULL,available=FALSE WHERE located<=?",
      ts(Instant.now().minusSeconds(3600L * ops.policy.retentionHours()))
    );
    var ids = db.queryForList(
      """
      SELECT c.id FROM complaint c
      LEFT JOIN assignment a ON a.complaint_id=c.id AND a.active_slot=1
      LEFT JOIN resolution r ON r.assignment_id=a.id
      WHERE (c.state='SUBMITTED' AND c.retry_at<=CURRENT_TIMESTAMP(6))
      OR (c.state='RESOLUTION_SUBMITTED' AND r.state='PENDING' AND r.verify_by<=CURRENT_TIMESTAMP(6))
      OR (c.state IN ('SUBMITTED','ASSIGNED','IN_PROGRESS','ADMIN_REVIEW') AND
      ((c.warning_at<=CURRENT_TIMESTAMP(6) AND NOT EXISTS(SELECT 1 FROM escalation e WHERE e.complaint_id=c.id AND stage=1))
      OR (c.due<=CURRENT_TIMESTAMP(6) AND NOT EXISTS(SELECT 1 FROM escalation e WHERE e.complaint_id=c.id AND stage=2))))
      ORDER BY c.retry_at,c.id LIMIT 50
      """,
      byte[].class
    );
    for (var raw : ids) {
      try {
        tx.executeWithoutResult(s -> {
          ops.store.lock();
          var j = ops.job(uuid(raw));
          if (j.status().equals("RESOLUTION_SUBMITTED")) {
            if (
              db.queryForObject(
                "SELECT COUNT(*) FROM resolution WHERE id=? AND state='PENDING' AND verify_by<=CURRENT_TIMESTAMP(6)",
                Integer.class,
                bin(j.resolution())
              ) == 1
            ) ops.close(j, SYSTEM, "Verification window elapsed");
            return;
          }
          if (Set.of("CLOSED", "CANCELLED").contains(j.status())) return;
          db.query(
            "SELECT warning_at,due FROM complaint WHERE id=?",
            r -> {
              if (!r.getTimestamp(1).toInstant().isAfter(Instant.now())) ops.escalate(
                j,
                1,
                SYSTEM,
                "SLA warning"
              );
              if (!r.getTimestamp(2).toInstant().isAfter(Instant.now())) ops.escalate(
                j,
                2,
                SYSTEM,
                "SLA exceeded"
              );
            },
            raw
          );
        });
        tx.executeWithoutResult(s -> {
          ops.store.lock();
          if (
            db.queryForObject(
              "SELECT COUNT(*) FROM complaint WHERE id=? AND state='SUBMITTED' AND retry_at<=CURRENT_TIMESTAMP(6)",
              Integer.class,
              raw
            ) == 1
          ) ops.reserve(ops.job(uuid(raw)), SYSTEM, null, "Automatic matching");
        });
      } catch (RuntimeException failure) {
        org.slf4j.LoggerFactory.getLogger(Schedule.class).warn(
          "Dispatch deferred: {}",
          failure.getClass().getSimpleName()
        );
        db.update(
          "UPDATE complaint SET retry_at=? WHERE id=? AND state='SUBMITTED'",
          ts(Instant.now().plusSeconds(60L * ops.policy.retryMinutes())),
          raw
        );
      }
    }
  }
}
