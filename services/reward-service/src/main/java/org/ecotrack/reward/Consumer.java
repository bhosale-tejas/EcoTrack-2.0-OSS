package org.ecotrack.reward;

import com.rabbitmq.client.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "reward.relay.enabled", havingValue = "true")
class Consumer {

  private volatile long lastSuccess;

  boolean ready() {
    long age = System.currentTimeMillis() - lastSuccess;
    return age >= 0 && age < 30_000;
  }

  private static final String QUEUE = "reward.verified";
  private final Awards awards;
  private final JsonMapper json;
  private final JdbcTemplate db;
  private final ConnectionFactory factory = new ConnectionFactory();

  Consumer(
    Awards awards,
    JsonMapper json,
    JdbcTemplate db,
    @Value("${REWARD_BROKER_PASSWORD}") String secret
  ) {
    this.awards = awards;
    this.json = json;
    this.db = db;
    factory.setHost("127.0.0.1");
    factory.setPort(15673);
    factory.setVirtualHost("foundation");
    factory.setUsername("reward_dev");
    factory.setPassword(secret);
    factory.setAutomaticRecoveryEnabled(false);
    factory.setConnectionTimeout(3000);
  }

  @Scheduled(fixedDelay = 3000)
  void poll() {
    try (var conn = factory.newConnection(); var ch = conn.createChannel()) {
      ch.queueDeclare(QUEUE, true, false, false, null);
      ch.queueBind(QUEUE, "civic.events", Awards.CIVIC);
      ch.queueBind(QUEUE, "carbon.events", Awards.CARBON);
      ch.queueBind(QUEUE, "community.events", Awards.COMMUNITY);
      for (int i = 0; i < 25; i++) {
        var packet = ch.basicGet(QUEUE, false);
        if (packet == null) {
          lastSuccess = System.currentTimeMillis();
          return;
        }
        var env = packet.getEnvelope();
        var bytes = packet.getBody();
        String hash = Store.digest(bytes);
        try {
          if (bytes.length > 8192) throw new IllegalArgumentException();
          var e = json.readValue(bytes, Awards.Event.class);
          if (
            !env.getRoutingKey().equals(e.type()) ||
            !(
              ("civic.events".equals(env.getExchange()) &&
                Awards.CIVIC.equals(e.type())) ||
              ("community.events".equals(env.getExchange()) &&
                Awards.COMMUNITY.equals(e.type())) ||
              ("carbon.events".equals(env.getExchange()) &&
                Awards.CARBON.equals(e.type()))
            ) ||
            !e.eventId().toString().equals(packet.getProps().getMessageId())
          ) throw new IllegalArgumentException();
          awards.accept(e);
        } catch (RuntimeException ex) {
          org.slf4j.LoggerFactory.getLogger(Consumer.class).warn(
            "Intake {} failed with {}",
            hash,
            ex.getClass().getSimpleName()
          );
          db.update(
            "INSERT INTO rejected(digest,attempts,payload,reason) VALUES(?,1,?,?) ON DUPLICATE KEY UPDATE attempts=attempts+1",
            hash,
            bytes.length <= 8192
              ? java.util.Base64.getEncoder().encodeToString(bytes)
              : null,
            ex.getClass().getSimpleName()
          );
          if (
            db.queryForObject(
              "SELECT attempts FROM rejected WHERE digest=?",
              Integer.class,
              hash
            ) < 5
          ) {
            ch.basicNack(env.getDeliveryTag(), false, true);
            return;
          }
        }
        ch.basicAck(env.getDeliveryTag(), false);
      }
    } catch (Exception e) {
      lastSuccess = 0;
      org.slf4j.LoggerFactory.getLogger(Consumer.class).warn(
        "Reward intake unavailable: {}",
        e.getClass().getSimpleName()
      );
    }
  }
}
