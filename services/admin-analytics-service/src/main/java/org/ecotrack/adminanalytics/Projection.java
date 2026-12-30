package org.ecotrack.adminanalytics;

import static org.ecotrack.adminanalytics.Store.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Component
class Projection {

  final Store store;

  Projection(Store s) {
    store = s;
  }

  static UUID id(JsonNode n, String field) {
    return UUID.fromString(n.path(field).asString(""));
  }

  static final Map<String, String> routes = Map.of(
    "Identity.RoleGranted.v1",
    "identity",
    "Complaint.Submitted.v1",
    "civic",
    "Complaint.Assigned.v1",
    "civic",
    "Complaint.Escalated.v1",
    "civic",
    "Complaint.VerifiedClosed.v1",
    "civic",
    "Payment.Verified.v1",
    "commerce",
    "Reward.Redeemed.v1",
    "reward"
  );

  static void validate(boolean ok) {
    if (!ok) throw new IllegalArgumentException();
  }

  @Transactional
  public void apply(
    String exchange,
    String route,
    String messageId,
    JsonNode e
  ) {
    var type = e.path("type").asString("");
    var event = id(e, "eventId");
    var aggregate = id(e, "aggregateId");
    var when = Instant.parse(e.path("occurredAt").asString(""));
    var seq = e.path("sequence").asLong(0);
    validate(
      seq > 0 &&
        routes.containsKey(type) &&
        route.equals(type) &&
        exchange.equals(routes.get(type) + ".events") &&
        event.toString().equals(messageId) &&
        !when.isAfter(Instant.now().plusSeconds(60)) &&
        !e.path("correlationId").asString("").isBlank()
    );
    var d = e.path("data");
    String metric,
      dimension = "all",
      source = type + "/" + aggregate;
    BigDecimal amount = BigDecimal.ONE;
    if (type.startsWith("Complaint.")) validate(
      aggregate.equals(id(d, "complaintId"))
    );
    switch (type) {
      case "Complaint.Submitted.v1" -> {
        metric = "trends";
        dimension = d.path("region").asString("unknown");
        validate(
          dimension.equals("unknown") ||
            dimension.matches("cell_-?[0-9]{1,2}_-?[0-9]{1,3}")
        );
      }
      case "Complaint.Assigned.v1" -> {
        metric = "assignments";
        source = type + "/" + id(d, "assignmentId");
      }
      case "Complaint.Escalated.v1" -> {
        metric = "escalations";
        source = type + "/" + id(d, "escalationId");
      }
      case "Complaint.VerifiedClosed.v1" -> {
        metric = "performance";
        id(d, "resolutionId");
        if (!d.has("workerId")) return;
        dimension = "worker_" + digest(bin(id(d, "workerId"))).substring(0, 16);
      }
      case "Identity.RoleGranted.v1" -> {
        metric = "grants";
        validate(aggregate.equals(id(d, "accountId")));
        dimension = d.path("role").asString("");
        validate(
          Set.of("CITIZEN", "SELLER", "WORKER", "ADMIN").contains(dimension)
        );
        source += "/" + dimension;
      }
      case "Payment.Verified.v1" -> {
        metric = "captures";
        validate(
          aggregate.equals(id(d, "purchaseId")) &&
            "INR".equals(d.path("currency").asString(""))
        );
        source = type + "/" + id(d, "paymentId");
        String value = d.path("amount").asString("");
        validate(value.matches("[0-9]{1,16}[.][0-9]{2}"));
        amount = new BigDecimal(value);
        validate(amount.signum() > 0);
      }
      case "Reward.Redeemed.v1" -> {
        metric = "redemptions";
        validate(aggregate.equals(id(d, "redemptionId")));
      }
      default -> throw new IllegalArgumentException();
    }
    store.lock();
    var db = store.db;
    if (
      !db
        .queryForList(
          "SELECT event_id FROM checkpoint WHERE event_id=? OR source_key=?",
          bin(event),
          source
        )
        .isEmpty()
    ) return;
    db.update(
      "INSERT INTO checkpoint(event_id,stream_key,source_key,position_no) VALUES(?,?,?,?)",
      bin(event),
      type,
      source,
      seq
    );
    db.update(
      "INSERT INTO projection VALUES(?,?,?,?,?)",
      bin(event),
      metric,
      java.sql.Date.valueOf(when.atZone(ZoneOffset.UTC).toLocalDate()),
      dimension,
      amount
    );
  }
}
