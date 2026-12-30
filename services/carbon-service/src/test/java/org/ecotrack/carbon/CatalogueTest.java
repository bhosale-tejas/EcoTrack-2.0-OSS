package org.ecotrack.carbon;

import static org.ecotrack.carbon.Footprint.*;
import static org.junit.jupiter.api.Assertions.*;

import java.math.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class CatalogueTest {

  final MockHttpServletRequest request = new MockHttpServletRequest(
    "PUT",
    "/api/v1/carbon/configuration"
  );
  final UUID admin = UUID.randomUUID(),
    citizen = UUID.randomUUID();
  final JdbcTemplate db;
  final TransactionTemplate tx;
  final Factors factors;
  final Carbon carbon;
  final JsonMapper json = JsonMapper.builder().build();

  CatalogueTest() {
    var ds = new DriverManagerDataSource(
      "jdbc:h2:mem:" +
        admin +
        ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
      "sa",
      ""
    );
    new ResourceDatabasePopulator(
      new ClassPathResource("db/migration/V1__carbon.sql"),
      new ClassPathResource("db/migration/V2__policy_history.sql")
    ).execute(ds);
    db = new JdbcTemplate(ds);
    tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    var env = new MockEnvironment();
    env.setActiveProfiles("test");
    var access = new Access(request, env);
    var store = new Store(db, json, request);
    factors = new Factors(store, access);
    carbon = new Carbon(access, store, factors) {
      @Override
      LocalDate today() {
        return LocalDate.of(2027, 1, 2);
      }
    };
    role(true);
  }

  void role(boolean manager) {
    request.setAttribute(
      "actor",
      manager
        ? new Access.Actor(admin, "ADMIN", Set.of("carbon.manage"))
        : new Access.Actor(citizen, "CITIZEN", Set.of())
    );
  }

  void key() {
    request.removeHeader("Idempotency-Key");
    request.addHeader("Idempotency-Key", UUID.randomUUID().toString());
  }

  Factors.Update review(Factor f) {
    return new Factors.Update(
      f.revision(),
      new Factors.Settings(
        f.coefficient(),
        f.effective(),
        f.source(),
        f.methodology()
      ),
      "Checked scope and attribution"
    );
  }

  Map<String, ?> publish(Factor f) {
    request.setRequestURI("/api/v1/carbon/configuration/" + f.factorId());
    return tx.execute(t -> factors.revise(f.factorId(), review(f)));
  }

  @Test
  void gatedPublicationAndNoFallback() {
    var f = Catalogue.FR.getFirst();
    key();
    role(false);
    assertFalse(factors.list().containsKey("candidates"));
    assertEquals(
      403,
      assertThrows(ResponseStatusException.class, () -> publish(f))
        .getStatusCode()
        .value()
    );
    assertEquals(
      422,
      assertThrows(ResponseStatusException.class, () ->
        factors.effective("transport", f.effective(), "FR")
      )
        .getStatusCode()
        .value()
    );
    role(true);
    var fake = new Factors.Update(
      1,
      new Factors.Settings(
        BigDecimal.ONE,
        f.effective(),
        f.source(),
        f.methodology()
      ),
      "changed"
    );
    assertThrows(ResponseStatusException.class, () ->
      factors.revise(f.factorId(), fake)
    );
    assertEquals(1, publish(f).get("revision"));
    assertEquals(1, publish(f).get("revision"));
    key();
    assertThrows(ResponseStatusException.class, () -> publish(f));
    assertEquals(
      1,
      db.queryForObject("SELECT COUNT(*) FROM policy_history", Integer.class)
    );
    assertThrows(ResponseStatusException.class, () ->
      factors.effective("transport", f.effective().minusMonths(1), "FR")
    );
    assertEquals(
      "km",
      factors.effective("transport", f.effective(), "IN").unit()
    );
    assertThrows(ResponseStatusException.class, () ->
      factors.effective("transport", f.effective(), "XX")
    );
  }

  @Test
  void exactConversionAndRegionalBoundaries() {
    String[] smaller = {
      "bus m",
      "Wh",
      "g butane",
      "egg meal",
      "cotton T-shirt",
      "g PET",
    };
    String[] units = { "km", "kW", "kg LPG", "meal", "INR", "kg" };
    for (int i = 0; i < 6; i++) {
      var f = Catalogue.FR.get(i);
      var q = Catalogue.convert(
        BigDecimal.valueOf(i == 3 || i == 4 ? 1 : 1000),
        smaller[i],
        f
      );
      assertEquals(0, q.compareTo(BigDecimal.ONE));
      String incompatible = units[i];
      assertThrows(ResponseStatusException.class, () ->
        Catalogue.convert(BigDecimal.ONE, incompatible, f)
      );
    }
    assertThrows(ResponseStatusException.class, () ->
      Catalogue.convert(
        new BigDecimal("0.000000001"),
        "Wh",
        Catalogue.FR.get(1)
      )
    );
    var legacy = new Carbon.Activity(
      "electricity",
      "kWh",
      BigDecimal.ONE,
      "2024-02",
      null
    );
    assertFalse(json.writeValueAsString(legacy).contains("region"));
  }

  @Test
  void assessmentReplayAndContractSamples() throws Exception {
    Map<String, Object> samples = new LinkedHashMap<>();
    samples.put("catalogue", factors.list());
    samples.put("review", review(Catalogue.FR.getFirst()));
    for (var f : Catalogue.FR) {
      key();
      publish(f);
    }
    role(false);
    var ids = new ArrayList<UUID>();
    for (var f : Catalogue.FR) {
      key();
      request.setRequestURI("/api/v1/carbon/activities");
      var activity = new Carbon.Activity(
        f.activity(),
        f.unit(),
        BigDecimal.ONE,
        "2026-12",
        "FR"
      );
      samples.put("input", activity);
      ids.add(
        (UUID) tx.execute(t -> carbon.recordActivity(activity)).get("entryId")
      );
    }
    key();
    assertThrows(ResponseStatusException.class, () ->
      carbon.recordActivity(
        new Carbon.Activity(
          "electricity",
          "kWh",
          BigDecimal.ONE,
          "2026-12",
          "IN"
        )
      )
    );
    samples.put("draft", carbon.drafts());
    request.setRequestURI("/api/v1/carbon/assessments");
    key();
    var id = UUID.randomUUID();
    assertThrows(ResponseStatusException.class, () ->
      carbon.assess(new Carbon.Submission(id, ids, "IN"))
    );
    var input = new Carbon.Submission(id, ids, "FR");
    samples.put("submission", input);
    var saved = tx.execute(t -> carbon.assess(input));
    assertEquals("2.100000000", saved.get("co2e").toString());
    samples.put("saved", saved);
    var history = carbon.history(0, 10);
    samples.put("history", history);
    var entries = carbon.lines(citizen, id);
    assertFalse(
      candidate(LocalDate.of(2026, 12, 1), entries, LocalDate.of(2027, 2, 1))
    );
    assertEquals(false, carbon.eligibility(id).get("eligible"));
    assertEquals(
      0,
      db.queryForObject("SELECT COUNT(*) FROM outbox", Integer.class)
    );
    key();
    var scenario = carbon.simulate(
      new Carbon.Scenario(id, Map.of("shopping", BigDecimal.ZERO))
    );
    assertEquals("1.600000000", scenario.get("co2e").toString());
    assertEquals(history, carbon.history(0, 10));
    Files.writeString(
      Path.of("target/carbon-contract.json"),
      json.writeValueAsString(samples)
    );
  }
}
