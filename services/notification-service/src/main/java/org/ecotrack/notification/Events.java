package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;

import com.rabbitmq.client.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(
  name = "notification.relay.enabled",
  havingValue = "true"
)
class Events {

  private volatile long lastSuccess;

  boolean ready() {
    long age = System.currentTimeMillis() - lastSuccess;
    return age >= 0 && age < 30_000;
  }

  static final Map<String, String> routes = Map.of(
    "Identity.RoleGranted.v1",
    "identity",
    "Identity.Restricted.v1",
    "identity",
    "Complaint.Submitted.v1",
    "civic",
    "Complaint.Assigned.v1",
    "civic",
    "Order.Confirmed.v1",
    "commerce",
    "Reward.Redeemed.v1",
    "reward",
    "Campaign.ParticipationVerified.v1",
    "community"
  );
  static final String Q = "notification.inbound";
  final ConnectionFactory factory = new ConnectionFactory();
  final Inbox inbox;
  final JsonMapper json;

  Events(
    Inbox inbox,
    JsonMapper json,
    @Value("${NOTIFICATION_BROKER_PASSWORD}") String password
  ) {
    this.inbox = inbox;
    this.json = json;
    factory.setHost("127.0.0.1");
    factory.setPort(15673);
    factory.setVirtualHost("foundation");
    factory.setUsername("notification_dev");
    factory.setPassword(password);
    factory.setAutomaticRecoveryEnabled(false);
    factory.setConnectionTimeout(3000);
  }

  static UUID id(JsonNode node, String key) {
    return UUID.fromString(node.path(key).asString(""));
  }

  static Set<UUID> recipients(String type, UUID aggregate, JsonNode d) {
    var users = new HashSet<UUID>();
    switch (type) {
      case "Identity.RoleGranted.v1", "Identity.Restricted.v1" -> {
        if (
          !aggregate.equals(id(d, "accountId"))
        ) throw new IllegalArgumentException();
        if (type.contains("Restricted")) id(d, "restrictionId");
        else if (
          !Set.of("ADMIN", "WORKER", "CITIZEN", "SELLER").contains(
            d.path("role").asString("")
          )
        ) throw new IllegalArgumentException();
        users.add(aggregate);
      }
      case "Order.Confirmed.v1" -> {
        if (
          !aggregate.equals(id(d, "purchaseId")) ||
          !d.path("sellerOrderIds").isArray() ||
          d.get("sellerOrderIds").isEmpty()
        ) throw new IllegalArgumentException();
        users.add(id(d, "buyerId"));
        for (var o : d.get("sellerOrderIds")) UUID.fromString(o.asString(""));
        if (d.has("sellerIds")) {
          if (
            !d.get("sellerIds").isArray() ||
            d.get("sellerIds").size() != d.get("sellerOrderIds").size()
          ) throw new IllegalArgumentException();
          for (var s : d.get("sellerIds"))
            users.add(UUID.fromString(s.asString("")));
        }
      }
      case "Campaign.ParticipationVerified.v1" -> {
        if (
          !aggregate.equals(id(d, "campaignId"))
        ) throw new IllegalArgumentException();
        id(d, "participantId");
        users.add(id(d, "citizenId"));
      }
      case "Reward.Redeemed.v1" -> {
        if (
          !aggregate.equals(id(d, "redemptionId"))
        ) throw new IllegalArgumentException();
        id(d, "rewardId");
        users.add(id(d, "citizenId"));
      }
      case "Complaint.Submitted.v1", "Complaint.Assigned.v1" -> {
        if (
          !aggregate.equals(id(d, "complaintId"))
        ) throw new IllegalArgumentException();
        users.add(id(d, "citizenId"));
        if (type.contains("Assigned")) {
          id(d, "assignmentId");
          users.add(id(d, "workerId"));
        }
      }
      default -> throw new IllegalArgumentException();
    }
    return users;
  }

  void handle(GetResponse msg) {
    var bytes = msg.getBody();
    if (bytes.length > 65536) throw new IllegalArgumentException();
    var e = json.readTree(bytes);
    var type = e.path("type").asString("");
    var env = msg.getEnvelope();
    var event = id(e, "eventId");
    if (
      !routes.containsKey(type) ||
      !env.getExchange().equals(routes.get(type) + ".events") ||
      !env.getRoutingKey().equals(type) ||
      !event.toString().equals(msg.getProps().getMessageId()) ||
      e.path("sequence").asLong(0) < 1 ||
      e.path("correlationId").asString("").isBlank() ||
      Instant.parse(e.path("occurredAt").asString("")).isAfter(
        Instant.now().plusSeconds(60)
      )
    ) throw new IllegalArgumentException();
    inbox.accept(
      event,
      type,
      recipients(type, id(e, "aggregateId"), e.path("data")),
      ""
    );
  }

  @Scheduled(fixedDelay = 2000)
  void poll() {
    try (var conn = factory.newConnection(); var ch = conn.createChannel()) {
      ch.queueDeclare(Q, true, false, false, null);
      for (var r : routes.entrySet())
        ch.queueBind(Q, r.getValue() + ".events", r.getKey());
      for (int i = 0; i < 40; i++) {
        var msg = ch.basicGet(Q, false);
        if (msg == null) {
          lastSuccess = System.currentTimeMillis();
          return;
        }
        try {
          handle(msg);
        } catch (
          IllegalArgumentException
          | DateTimeException
          | tools.jackson.core.JacksonException ex
        ) {
          try {
            inbox
              .storage()
              .db.update(
                "INSERT INTO rejected VALUES(?,?)",
                digest(msg.getBody()),
                "INVALID_EVENT"
              );
          } catch (org.springframework.dao.DuplicateKeyException ignored) {}
        }
        ch.basicAck(msg.getEnvelope().getDeliveryTag(), false);
      }
    } catch (Exception ex) {
      lastSuccess = 0;
      org.slf4j.LoggerFactory.getLogger(Events.class).warn(
        "Notification intake unavailable: {}",
        ex.getClass().getSimpleName()
      );
    }
  }
}
