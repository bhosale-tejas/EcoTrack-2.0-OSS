package org.ecotrack.adminanalytics;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

@SpringBootApplication
public class Application {

  public static void main(String[] args) {
    SpringApplication.run(Application.class, args);
  }

  @Bean
  @Profile("!test")
  HealthIndicator messagingHealthIndicator(
    ObjectProvider<Intake> intake,
    Reports reports
  ) {
    return () -> {
      if (
        intake.getIfAvailable() == null ||
        !intake.getObject().ready() ||
        reports.health().stale()
      ) return Health.down().build();
      return Health.up().build();
    };
  }
}
