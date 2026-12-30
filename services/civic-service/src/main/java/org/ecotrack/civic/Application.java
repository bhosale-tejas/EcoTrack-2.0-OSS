package org.ecotrack.civic;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

@org.springframework.boot.context.properties.EnableConfigurationProperties(
  Policy.class
)
@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication
public class Application {

  @org.springframework.context.annotation.Bean
  org.ecotrack.media.Vault mediaVault(org.springframework.jdbc.core.JdbcTemplate db,
      org.springframework.transaction.support.TransactionTemplate tx,
      @org.springframework.beans.factory.annotation.Value("${CIVIC_QUARANTINE:./target/civic-quarantine}") String root) {
    return new org.ecotrack.media.Vault(db, tx, "civic", root,
        "DELETE FROM evidence WHERE id=? AND object_key=? AND complaint_id IS NULL");
  }

  public static void main(String[] args) {
    SpringApplication.run(Application.class, args);
  }

  @Bean
  @Profile("!test")
  HealthIndicator messagingHealthIndicator(
    ObjectProvider<Relay> relay,
    org.springframework.jdbc.core.JdbcTemplate db
  ) {
    return () -> {
      if (
        relay.getIfAvailable() == null ||
        !relay.getObject().ready() ||
        db.queryForObject(
          "SELECT COUNT(*) FROM outbox WHERE sent_at IS NULL AND " +
            "(attempts>=5 OR created_at < ?)",
          Long.class,
          java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(90))
        ) > 0
      ) return Health.down().build();
      return Health.up().build();
    };
  }
}
