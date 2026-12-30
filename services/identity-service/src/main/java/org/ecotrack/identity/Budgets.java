package org.ecotrack.identity;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;

@Component
class Budgets {

  final JdbcTemplate db;
  final TransactionTemplate independent;

  Budgets(JdbcTemplate db, TransactionTemplate tx) {
    this.db = db;
    independent = new TransactionTemplate(tx.getTransactionManager());
    independent.setPropagationBehavior(
      TransactionTemplate.PROPAGATION_REQUIRES_NEW
    );
  }

  boolean allow(String scope, int max, int seconds) {
    long slot = Instant.now().getEpochSecond() / seconds;
    String key = Accounts.hash(scope + "|" + slot);
    return independent.execute(status -> {
      db.update(
        "INSERT INTO auth_budget VALUES(?,1,?) ON DUPLICATE KEY UPDATE attempts=attempts+1",
        key,
        Timestamp.from(Instant.ofEpochSecond((slot + 1) * seconds))
      );
      return (
        db.queryForObject(
          "SELECT attempts FROM auth_budget WHERE bucket=?",
          Integer.class,
          key
        ) <= max
      );
    });
  }
}
