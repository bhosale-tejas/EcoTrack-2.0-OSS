package org.ecotrack.reward;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

@org.springframework.scheduling.annotation.EnableScheduling
@SpringBootApplication
public class Application {

  public static void main(String[] args) {
    SpringApplication.run(Application.class, args);
  }

  @Bean
  @Profile("!test")
  HealthIndicator messagingHealthIndicator(
    ObjectProvider<Relay> relay,
    org.springframework.jdbc.core.JdbcTemplate db,
    ObjectProvider<Consumer> consumer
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
        ) > 0 ||
        consumer.getIfAvailable() == null ||
        !consumer.getObject().ready()
      ) return Health.down().build();
      return Health.up().build();
    };
  }
}
