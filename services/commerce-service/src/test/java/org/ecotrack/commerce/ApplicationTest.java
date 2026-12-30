package org.ecotrack.commerce;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApplicationTest {

  @Value("${local.server.port}")
  int port;

  @Value("${local.management.port}")
  int management;

  private HttpResponse<String> get(int target, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + target + path)).build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void healthIsIsolated() throws Exception {
    assertEquals(404, get(port, "/actuator/health").statusCode());
    assertEquals(404, get(management, "/actuator/env").statusCode());
    assertTrue(get(management, "/actuator/health").body().contains("UP"));
  }

  @org.springframework.beans.factory.annotation.Autowired
  org.springframework.jdbc.core.JdbcTemplate db;

  @Test
  void absentBearerIsDenied() throws Exception {
    for (String path : java.util.List.of("products", "cart", "wishlist", "sellers/me/sales", "reviews")) {
      var response = get(port, "/api/v1/commerce/" + path);
      assertEquals(401, response.statusCode());
      assertTrue(response.body().contains("correlationId"));
    }
  }

  @Test
  void roleAndOperationBothRequired() {
    var id = java.util.UUID.randomUUID();
    var grant = java.util.Set.of("market.moderate");
    new Access.Actor(id, "ADMIN", grant).require("market.moderate");
    assertThrows(org.springframework.web.server.ResponseStatusException.class, () ->
      new Access.Actor(id, "ADMIN", java.util.Set.of()).require("market.moderate")
    );
    assertThrows(org.springframework.web.server.ResponseStatusException.class, () ->
      new Access.Actor(id, "SELLER", grant).require("market.moderate")
    );
  }

  @Test
  void pricesNeverRoundSilently() {
    assertEquals("3.00", Catalog.money(new java.math.BigDecimal("3")));
    assertThrows(ArithmeticException.class, () -> Catalog.money(new java.math.BigDecimal("3.005")));
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void databaseGuardsStockAndUniqueBaskets() {
    byte[] id = Store.bin(java.util.UUID.randomUUID());
    db.update("INSERT INTO category(id,seller,label) VALUES(?,?,'Fixture')", id, id);
    db.update(
      "INSERT INTO product(id,seller,category_id,title,description,price,stock,threshold) VALUES(?,?,?,'Test','',1.00,2,5)",
      id,
      id,
      id
    );
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
      db.update("UPDATE product SET reserved=3 WHERE id=?", id)
    );
    assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () ->
      db.update("UPDATE product SET price=-1 WHERE id=?", id)
    );
    db.update("INSERT INTO basket_item VALUES(?,'CART',?,1)", id, id);
    assertThrows(org.springframework.dao.DuplicateKeyException.class, () ->
      db.update("INSERT INTO basket_item VALUES(?,'CART',?,2)", id, id)
    );
  }

  @Test
  @org.springframework.transaction.annotation.Transactional
  void readinessTracksDisabledStaleExhaustedAndRecoveredPublisher() {
    var beans = new org.springframework.beans.factory.support.DefaultListableBeanFactory();
    var indicator = new Application().messagingHealthIndicator(beans.getBeanProvider(Relay.class), db);
    assertEquals("DOWN", indicator.health().getStatus().getCode());
    var relay = new Relay(db, "unused");
    beans.registerSingleton("relay", relay);
    assertEquals("DOWN", indicator.health().getStatus().getCode());
    org.springframework.test.util.ReflectionTestUtils.setField(relay, "lastSuccess", System.currentTimeMillis());
    assertEquals("UP", indicator.health().getStatus().getCode());
    var id = new byte[16];
    db.update("INSERT INTO outbox(id,aggregate_ref,sequence_no,event_type,payload,correlation_id,attempts) VALUES(?,?,1,'fixture','{}','local',5)",id,id);
    assertEquals("DOWN", indicator.health().getStatus().getCode());
    db.update("UPDATE outbox SET attempts=0,created_at=? WHERE id=?",java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(120)),id);
    assertEquals("DOWN", indicator.health().getStatus().getCode());
    db.update("UPDATE outbox SET sent_at=CURRENT_TIMESTAMP WHERE id=?",id);
    assertEquals("UP", indicator.health().getStatus().getCode());
  }

  @Test
  void anonymousMediaReadIsDenied() throws Exception {
    var response=get(port, "/api/v1/commerce/files/00000000-0000-0000-0000-000000000001");
    assertTrue(response.statusCode()==401 || response.statusCode()==403, "status="+response.statusCode());
  }
}
