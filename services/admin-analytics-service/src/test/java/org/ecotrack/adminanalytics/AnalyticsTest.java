package org.ecotrack.adminanalytics;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AnalyticsTest {

  @Autowired
  Projection projection;

  @Autowired
  Store store;

  @Autowired
  JsonMapper mapper;

  final UUID complaint = UUID.randomUUID();
  final LocalDate day = LocalDate.now(ZoneOffset.UTC).minusDays(1);

  Reports reports(String... roles) {
    var access = mock(Access.class);
    when(access.actor()).thenReturn(
      new Access.Actor(UUID.randomUUID(), "ADMIN", Set.of(roles))
    );
    return new Reports(access, store);
  }

  void submit(UUID event, String exchange, String region) {
    String type = "Complaint.Submitted.v1";
    projection.apply(
      exchange,
      type,
      event.toString(),
      mapper.valueToTree(
        Map.of(
          "type",
          type,
          "aggregateId",
          complaint,
          "eventId",
          event,
          "sequence",
          1,
          "correlationId",
          "synthetic",
          "occurredAt",
          day + "T23:59:59Z",
          "data",
          Map.of("complaintId", complaint, "region", region)
        )
      )
    );
  }

  @Test
  void unattributedClosuresDoNotRankWorkers() {
    var event = UUID.randomUUID();
    String type = "Complaint.VerifiedClosed.v1";
    projection.apply(
      "civic.events",
      type,
      event.toString(),
      mapper.valueToTree(
        Map.of(
          "type",
          type,
          "aggregateId",
          complaint,
          "eventId",
          event,
          "sequence",
          1,
          "correlationId",
          "synthetic",
          "occurredAt",
          day + "T23:59:59Z",
          "data",
          Map.of("complaintId", complaint, "resolutionId", UUID.randomUUID())
        )
      )
    );
    assertEquals(0, reports("analytics.civic").read("performance", day, day, "", 0, 10).total());
  }

  @Test
  void replayAndRange() {
    var event = UUID.randomUUID();
    submit(event, "civic.events", "cell_19_72");
    submit(event, "civic.events", "cell_19_72");
    submit(UUID.randomUUID(), "civic.events", "cell_19_72");
    var report = reports("analytics.civic");
    assertEquals(
      1,
      report.read("hotspots", day, day, "cell_19_72", 0, 10).total()
    );
    assertEquals(
      0,
      report.read("trends", day.plusDays(1), day.plusDays(1), "", 0, 10).total()
    );
    assertThrows(ResponseStatusException.class, () ->
      report.read("captures", day, day, "", 0, 10)
    );
  }

  @Test
  void rejectUntrustedSourceAndDimension() {
    assertThrows(IllegalArgumentException.class, () ->
      submit(UUID.randomUUID(), "reward.events", "cell_19_72")
    );
    assertThrows(IllegalArgumentException.class, () ->
      submit(UUID.randomUUID(), "civic.events", "=private")
    );
  }

  @Test
  void freshness() {
    var r = reports("analytics.civic");
    assertTrue(r.health().stale());
    store.db.update(
      "INSERT INTO freshness VALUES(1,CURRENT_TIMESTAMP,?)",
      Store.ts(Instant.now().minusSeconds(60))
    );
    assertTrue(r.health().stale());
    store.db.update("UPDATE freshness SET checked=CURRENT_TIMESTAMP");
    assertFalse(r.health().stale());
    store.db.update("UPDATE freshness SET checked=?", Store.ts(Instant.now().plusSeconds(60)));
    assertTrue(r.health().stale());
    store.db.update("UPDATE freshness SET checked=CURRENT_TIMESTAMP");
    store.db.update("INSERT INTO rejection(digest) VALUES(?)", "x".repeat(64));
    assertTrue(r.health().stale());
  }

  @Test
  void roleIsolation() {
    var actor = new Access.Actor(
      UUID.randomUUID(),
      "CITIZEN",
      Set.of("analytics.export")
    );
    assertThrows(ResponseStatusException.class, () ->
      actor.require("analytics.export")
    );
    assertThrows(ResponseStatusException.class, () ->
      reports("analytics.civic").snapshot(UUID.randomUUID())
    );
  }
}
