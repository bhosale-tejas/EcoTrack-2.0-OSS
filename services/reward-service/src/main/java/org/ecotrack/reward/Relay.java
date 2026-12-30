package org.ecotrack.reward;

import com.rabbitmq.client.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;

// Opt-in single local publisher. The probe queue is not a domain consumer.
@Component
@EnableScheduling
@ConditionalOnProperty(name = "reward.relay.enabled", havingValue = "true")
class Relay {

  private volatile long lastSuccess;

  boolean ready() {
    long age = System.currentTimeMillis() - lastSuccess;
    return age >= 0 && age < 30_000;
  }

  private final JdbcTemplate db;
  private final ConnectionFactory factory = new ConnectionFactory();

  Relay(JdbcTemplate db, @Value("${REWARD_BROKER_PASSWORD}") String secret) {
    this.db = db;
    factory.setHost("127.0.0.1");
    factory.setPort(15673);
    factory.setVirtualHost("foundation");
    factory.setUsername("reward_dev");
    factory.setPassword(secret);
    factory.setAutomaticRecoveryEnabled(false);
    factory.setConnectionTimeout(3000);
  }

  record Event(
    byte[] id,
    String type,
    String payload,
    String correlation,
    int attempts
  ) {}

  @Scheduled(fixedDelay = 3000)
  void publish() {
    var rows = db.query(
      """
      SELECT id,event_type,payload,correlation_id,attempts FROM outbox
       WHERE sent_at IS NULL AND attempts<5 AND retry_at<=?
       ORDER BY created_at,sequence_no LIMIT 20
      """,
      (r, i) ->
        new Event(
          r.getBytes(1),
          r.getString(2),
          r.getString(3),
          r.getString(4),
          r.getInt(5)
        ),
      Timestamp.from(Instant.now())
    );
    // Establish the exchange even before the first business event.
    if (rows.isEmpty() && System.currentTimeMillis() - lastSuccess >= 15_000) {
      try (var conn = factory.newConnection(); var ch = conn.createChannel()) {
        ch.exchangeDeclare("reward.events", "topic", true);
        lastSuccess = System.currentTimeMillis();
      } catch (Exception unavailable) {
        lastSuccess = 0;
      }
    }
    for (var row : rows) {
      try (
        var connection = factory.newConnection();
        var channel = connection.createChannel()
      ) {
        channel.exchangeDeclare("reward.events", "topic", true);
        channel.queueDeclare("reward.local-probe", true, false, false, null);
        channel.queueBind("reward.local-probe", "reward.events", "#");
        var returned = new AtomicBoolean();
        channel.addReturnListener(message -> returned.set(true));
        channel.confirmSelect();
        var props = new AMQP.BasicProperties.Builder()
          .contentType("application/json")
          .deliveryMode(2)
          .messageId(Store.uuid(row.id).toString())
          .correlationId(row.correlation)
          .build();
        channel.basicPublish(
          "reward.events",
          row.type,
          true,
          props,
          row.payload.getBytes(StandardCharsets.UTF_8)
        );
        channel.waitForConfirmsOrDie(5000);
        if (returned.get()) throw new java.io.IOException("Unroutable");
        db.update(
          "UPDATE outbox SET sent_at=? WHERE id=?",
          Timestamp.from(Instant.now()),
          row.id
        );
        lastSuccess = System.currentTimeMillis();
      } catch (Exception failure) {
        lastSuccess = 0;
        db.update(
          "UPDATE outbox SET attempts=attempts+1,retry_at=? WHERE id=? AND sent_at IS NULL",
          Timestamp.from(Instant.now().plusSeconds(5L << row.attempts)),
          row.id
        );
        org.slf4j.LoggerFactory.getLogger(Relay.class).warn(
          "Delivery failed for event {} on attempt {}",
          Store.uuid(row.id),
          row.attempts + 1
        );
      }
    }
  }
}
