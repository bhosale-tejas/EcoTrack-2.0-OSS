package org.ecotrack.adminanalytics;

import com.rabbitmq.client.*;
import java.time.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "analytics.relay.enabled", havingValue = "true")
class Intake {

  private volatile long lastSuccess;

  boolean ready() {
    long age = System.currentTimeMillis() - lastSuccess;
    return age >= 0 && age < 30_000;
  }

  static final String QUEUE = "analytics.inbound";
  final ConnectionFactory factory = new ConnectionFactory();
  final Store store;
  final Projection projection;
  final JsonMapper json;

  Intake(
    Store s,
    Projection p,
    JsonMapper j,
    @Value("${ANALYTICS_BROKER_PASSWORD}") String password
  ) {
    store = s;
    projection = p;
    json = j;
    factory.setHost("127.0.0.1");
    factory.setPort(15673);
    factory.setVirtualHost("foundation");
    factory.setUsername("analytics_dev");
    factory.setPassword(password);
    factory.setAutomaticRecoveryEnabled(false);
    factory.setConnectionTimeout(3000);
  }

  @Scheduled(fixedDelay = 3000)
  void consume() {
    var db = store.db;
    try (var conn = factory.newConnection(); var ch = conn.createChannel()) {
      ch.queueDeclare(QUEUE, true, false, false, null);
      for (var entry : Projection.routes.entrySet())
        ch.queueBind(QUEUE, entry.getValue() + ".events", entry.getKey());
      if (
        db.queryForObject("SELECT COUNT(*) FROM freshness", Integer.class) == 0
      ) db.update("INSERT INTO freshness VALUES(1,CURRENT_TIMESTAMP(6),NULL)");
      for (int i = 0; i < 100; i++) {
        var packet = ch.basicGet(QUEUE, false);
        if (packet == null) {
          db.update(
            "UPDATE freshness SET checked=CURRENT_TIMESTAMP(6) WHERE id=1"
          );
          lastSuccess = System.currentTimeMillis();
          return;
        }
        if (i == 0) {
          lastSuccess = 0;
          db.update("UPDATE freshness SET checked=NULL WHERE id=1");
        }
        var env = packet.getEnvelope();
        var bytes = packet.getBody();
        try {
          Projection.validate(bytes.length <= 65536);
          projection.apply(
            env.getExchange(),
            env.getRoutingKey(),
            packet.getProps().getMessageId(),
            json.readTree(bytes)
          );
        } catch (
          IllegalArgumentException
          | DateTimeException
          | tools.jackson.core.JacksonException bad
        ) {
          try {
            db.update(
              "INSERT INTO rejection(digest) VALUES(?)",
              Store.digest(bytes)
            );
          } catch (org.springframework.dao.DuplicateKeyException duplicate) {}
        }
        ch.basicAck(env.getDeliveryTag(), false);
      }
    } catch (Exception e) {
      lastSuccess = 0;
      db.update("UPDATE freshness SET checked=NULL WHERE id=1");
      org.slf4j.LoggerFactory.getLogger(Intake.class).warn(
        "Analytics intake unavailable: {}",
        e.getClass().getSimpleName()
      );
    }
  }
}
