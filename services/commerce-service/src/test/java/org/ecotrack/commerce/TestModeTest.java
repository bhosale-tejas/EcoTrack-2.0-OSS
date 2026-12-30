package org.ecotrack.commerce;

import static org.ecotrack.commerce.Store.*;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.net.http.HttpRequest;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class TestModeTest {

  final JsonMapper json = JsonMapper.builder().build();
  final String key = "rzp_test_fixture",
    secret = "synthetic",
    hook = "webhook";
  final List<String> calls = new ArrayList<>();
  final Queue<String> replies = new ArrayDeque<>();
  final RazorpayTestAdapter test = new RazorpayTestAdapter(json, key, secret, hook, this::reply);
  final String captured = """
  {"id":"pay_A","order_id":"order_A","amount":1000,"currency":"INR","status":"captured","captured":true}
  """;

  byte[] reply(HttpRequest r) throws Exception {
    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    assertEquals("https", r.uri().getScheme());
    assertEquals("api.razorpay.com", r.uri().getHost());
    assertTrue(r.headers().firstValue("Authorization").orElseThrow().startsWith("Basic "));
    calls.add(r.method() + " " + r.uri().getPath());
    String next = replies.remove();
    if (next.equals("timeout")) throw new java.net.http.HttpTimeoutException("timeout");
    return next.getBytes();
  }

  String list(String item) {
    return "{\"count\":1,\"items\":[" + item + "]}";
  }

  String sign(String data, String key) {
    return HexFormat.of().formatHex(RazorpayAdapter.mac(data.getBytes(), key));
  }

  @Test
  void credentialsAndSignatures() {
    assertThrows(IllegalStateException.class, () ->
      new RazorpayTestAdapter(json, "rzp_live_invalid", secret, hook, this::reply)
    );
    assertThrows(IllegalStateException.class, () ->
      new RazorpayTestAdapter(json, key, secret, secret, this::reply)
    );
    var signature = sign("order_A|pay_A", secret);
    assertTrue(test.verify("order_A", "pay_A", signature));
    assertFalse(test.verify("order_B", "pay_A", signature));
    assertFalse(test.verify("order_A", "pay_B", signature));
    assertFalse(test.webhook("order_A|pay_A".getBytes(), signature));
  }

  @Test
  void uncertainOrConflictingChargesFailClosed() {
    for (String body : List.of(
      "timeout",
      "{}",
      list(captured.replace("captured", "authorized")),
      list(captured.replace("INR", "USD")),
      list(captured.replace("order_A", "order_B")),
      list(captured.replace("1000", "10.2")),
      list(captured.replace("true", "false")),
      "{\"count\":2,\"items\":[" + captured + "," + captured + "]}"
    )) {
      replies.add(body);
      assertEquals(
        503,
        assertThrows(ResponseStatusException.class, () -> test.fetch("order_A"))
          .getStatusCode()
          .value()
      );
    }
    assertEquals(8, calls.size());
  }

  @Test
  void lostResponseRecoveryAndExactlyOnceEffects() {
    exercise(false, false);
  }

  @Test
  void lateCaptureLeavesStockUntouched() {
    exercise(true, false);
  }

  @Test
  void mockRemainsLocal() {
    exercise(false, true);
  }

  void exercise(boolean late, boolean mock) {
    var ds = new DriverManagerDataSource(
      "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
      "sa",
      ""
    );
    var scripts = new ResourceDatabasePopulator();
    for (String name : List.of("V1__market", "V2__orders", "V3__admin_policy", "V4__test_refund_intent"))
      scripts.addScript(new ClassPathResource("db/migration/" + name + ".sql"));
    scripts.execute(ds);
    var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    var db = new JdbcTemplate(ds);
    var request = new MockHttpServletRequest("POST", "/orders");
    request.addHeader("Idempotency-Key", "synthetic-key");
    var env = new MockEnvironment();
    env.setActiveProfiles("test");
    var access = new Access(request, env);
    var store = new Store(db, json, request);
    var book = new OrderBook(store, json, new BigDecimal("0.05"), BigDecimal.ZERO, Duration.ofMinutes(15), 7);
    Gateway provider = mock ? new RazorpayAdapter(db, secret, hook) : test;
    var fulfillment = new Fulfillment(access, book, provider, tx);
    var payments = new Payments(access, book, provider, tx, fulfillment);
    var buyer = UUID.randomUUID();
    var pid = UUID.randomUUID();
    var sid = UUID.randomUUID();
    var id = bin(sid);
    db.update(
      "INSERT INTO purchase(id,buyer,address_snapshot,total,currency,state,expires,commission_rate,tax_rate,return_days) VALUES(?,?,'fixture',10,'INR','PENDING_PAYMENT',?,0.05,0,7)",
      bin(pid),
      bin(buyer),
      ts(Instant.now().plusSeconds(900))
    );
    db.update(
      "INSERT INTO seller_order(id,purchase_id,seller,subtotal,commission,state) VALUES(?,?,?,10,0.5,'PENDING_PAYMENT')",
      id,
      bin(pid),
      id
    );
    db.update("INSERT INTO category(id,seller,label) VALUES(?,?,'fixture')", id, id);
    db.update(
      "INSERT INTO product(id,seller,category_id,title,description,price,stock,reserved,threshold) VALUES(?,?,?,'item','fixture',10,1,1,0)",
      id,
      id,
      id
    );
    db.update("INSERT INTO order_line VALUES(?,?,?,'item',10,0,0,1,10)", id, id, id);
    db.update("INSERT INTO reservation VALUES(?,1,?,'HELD')", id, ts(Instant.now().plusSeconds(900)));
    request.setAttribute("actor", new Access.Actor(UUID.randomUUID(), "CITIZEN", Set.of()));
    assertThrows(ResponseStatusException.class, () -> payments.create(pid));
    assertTrue(calls.isEmpty());
    request.setAttribute("actor", new Access.Actor(buyer, "CITIZEN", Set.of()));
    if (mock) {
      var result = tx.execute(t -> payments.create(pid));
      assertFalse(result.containsKey("testKeyId"));
      var mid = UUID.fromString(result.get("paymentId").toString());
      request.setRequestURI("/mock-capture");
      var data = tx.execute(t -> payments.mock(mid));
      request.setRequestURI("/verify");
      var verification = json.convertValue(data, Payments.Verification.class);
      assertEquals("VERIFIED_CAPTURED", payments.verify(mid, verification).get("status"));
      assertTrue(calls.isEmpty());
      return;
    }
    replies.add("timeout");
    assertThrows(ResponseStatusException.class, () -> payments.create(pid));
    UUID mid = book.one("SELECT * FROM payment").id();
    replies.add(
      list(
        """
        {"id":"order_A","receipt":"%s","status":"created","currency":"INR","amount":1000}
        """.formatted(mid)
      )
    );
    assertEquals(key, payments.create(pid).get("testKeyId"));
    assertEquals(List.of("POST /v1/orders", "GET /v1/orders"), calls);
    request.setRequestURI("/verify");
    assertThrows(ResponseStatusException.class, () -> payments.mock(mid));
    var callback = new Payments.Verification("order_A", "pay_A", sign("order_A|pay_A", secret));
    replies.add(list(captured.replace("1000", "999")));
    assertThrows(ResponseStatusException.class, () -> payments.verify(mid, callback));
    assertEquals(1, book.one("SELECT * FROM product").num("reserved"));
    replies.add(list(captured));
    if (late) {
      db.update("UPDATE purchase SET expires=?", ts(Instant.now().minusSeconds(30)));
      assertEquals("REFUND_REQUIRED", payments.verify(mid, callback).get("status"));
      assertEquals(1, book.one("SELECT * FROM product").num("stock"));
      assertEquals(0, book.one("SELECT * FROM product").num("reserved"));
      assertTrue(book.rows("SELECT * FROM invoice").isEmpty());
      return;
    }
    assertEquals("VERIFIED_CAPTURED", payments.verify(mid, callback).get("status"));
    assertEquals("VERIFIED_CAPTURED", payments.verify(mid, callback).get("status"));
    var payload = "{\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":" + captured + "}}}";
    assertThrows(ResponseStatusException.class, () ->
      payments.webhook(payload.getBytes(), "evt", sign(payload, secret))
    );
    replies.add(list(captured));
    var receipt = payments.webhook(payload.getBytes(), "evt", sign(payload, hook));
    assertEquals(receipt, payments.webhook(payload.getBytes(), "evt", sign(payload, hook)));
    assertEquals(1, book.rows("SELECT * FROM invoice").size());
    assertEquals(2, book.rows("SELECT * FROM financial_entry").size());
    assertEquals(0, book.one("SELECT * FROM product").num("stock"));
    request.setRequestURI("/refunds");
    var refund = new Fulfillment.Refund(sid, "4.00", "fixture");
    assertThrows(ResponseStatusException.class, () -> fulfillment.refund(mid, refund));
    request.setAttribute("actor", new Access.Actor(UUID.randomUUID(), "ADMIN", Set.of("finance.refund")));
    db.update("UPDATE seller_order SET refundable=10");
    replies.add("timeout");
    assertThrows(ResponseStatusException.class, () -> fulfillment.refund(mid, refund));
    UUID rid = book.one("SELECT * FROM test_refund_intent").id();
    String response = """
    {"receipt":"%s","amount":400,"currency":"INR","id":"rfnd_A","payment_id":"pay_A","status":"processed"}
    """.formatted(rid);
    replies.add(list(response.replace("processed", "pending")));
    assertThrows(ResponseStatusException.class, () -> fulfillment.refund(mid, refund));
    assertTrue(book.rows("SELECT * FROM refund").isEmpty());
    request.removeHeader("Idempotency-Key");
    request.addHeader("Idempotency-Key", "another");
    assertThrows(ResponseStatusException.class, () -> fulfillment.refund(mid, refund));
    replies.add(list(response));
    request.setRequestURI("/reconcile");
    request.setAttribute("actor", new Access.Actor(UUID.randomUUID(), "ADMIN", Set.of("finance.reconcile")));
    replies.add(list(captured));
    var why = new Payments.Reason("fixture");
    assertEquals("PARTIALLY_REFUNDED", payments.manual(mid, why).get("status"));
    assertEquals("PARTIALLY_REFUNDED", payments.manual(mid, why).get("status"));
    request.setRequestURI("/refunds");
    request.setAttribute("actor", new Access.Actor(UUID.randomUUID(), "ADMIN", Set.of("finance.refund")));
    assertEquals("4.00", payments.payment(mid).strMoney("refunded"));
    assertEquals(1, book.rows("SELECT * FROM financial_entry WHERE kind='REFUND'").size());
    assertEquals(1, Collections.frequency(calls, "POST /v1/payments/pay_A/refund"));
    assertThrows(ResponseStatusException.class, () ->
      fulfillment.refund(mid, new Fulfillment.Refund(sid, "6.01", "excess"))
    );
  }

  @Test
  void testModeWiringRequiresNoMockSecrets() {
    try (var context = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
      var env = new MockEnvironment()
        .withProperty("orders.mode", "test")
        .withProperty("RAZORPAY_TEST_KEY_ID", key)
        .withProperty("RAZORPAY_TEST_KEY_SECRET", secret)
        .withProperty("RAZORPAY_TEST_WEBHOOK_SECRET", hook);
      context.setEnvironment(env);
      context.registerBean(JsonMapper.class, () -> json);
      context.register(RazorpayAdapter.class, RazorpayTestAdapter.class);
      context.refresh();
      assertInstanceOf(RazorpayTestAdapter.class, context.getBean(Gateway.class));
      assertTrue(context.getBeansOfType(RazorpayAdapter.class).isEmpty());
    }
  }

  @Test
  void validatesImmediateOrderAndRefundResponses() {
    var receipt = UUID.randomUUID();
    String order = """
    {"id":"order_A","amount":1000,"currency":"INR","status":"created","receipt":"%s"}
    """.formatted(receipt);
    replies.add(order);
    assertEquals("order_A", test.order(receipt, 1000, true));
    replies.add(order);
    assertThrows(ResponseStatusException.class, () -> test.order(UUID.randomUUID(), 1000, true));
    String refund = """
    {"id":"rfnd_B","payment_id":"pay_A","amount":1000,"currency":"INR","status":"processed","receipt":"%s"}
    """.formatted(receipt);
    replies.add(refund);
    assertEquals("rfnd_B", test.refund("pay_A", receipt, 1000, true));
    replies.add(refund);
    assertThrows(ResponseStatusException.class, () -> test.refund("pay_B", receipt, 1000, true));
    replies.add(refund);
    assertThrows(ResponseStatusException.class, () -> test.refund("pay_A", receipt, 500, true));
  }
}
