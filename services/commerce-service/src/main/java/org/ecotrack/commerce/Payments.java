package org.ecotrack.commerce;

import static java.math.BigDecimal.ZERO;
import static org.ecotrack.commerce.OrderBook.*;
import static org.ecotrack.commerce.Store.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/commerce")
@Transactional
class Payments {

  private final Access access;
  private final Store store;
  private final OrderBook book;
  private final JdbcTemplate db;
  private final Gateway gateway;

  private final TransactionTemplate tx;
  private final Fulfillment fulfillment;

  Payments(Access access, OrderBook book, Gateway gateway, TransactionTemplate tx, Fulfillment fulfillment) {
    this.tx = tx;
    this.fulfillment = fulfillment;
    this.access = access;
    this.book = book;
    this.gateway = gateway;
    store = book.store;
    db = book.db;
  }

  record Checkout(@NotNull UUID addressId, @Positive long cartVersion) {}

  record Verification(
    @NotBlank String gatewayOrderId,
    @NotBlank String gatewayPaymentId,
    @NotBlank String signature
  ) {}

  record Reason(@NotBlank @Size(max = 191) String reason) {}

  Access.Actor buyer() {
    var a = access.actor();
    a.require("CITIZEN");
    return a;
  }

  @GetMapping("/checkout-quote")
  Quote quote() {
    return book.quote(buyer().id());
  }

  @PostMapping("/checkouts")
  Map<String, ?> checkout(@Valid @RequestBody Checkout f) {
    var a = buyer();
    String address = access.address(f.addressId);
    return store.once(a, f, () -> book.checkout(a.id(), f.cartVersion, address));
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @PostMapping("/purchases/{id}/payments")
  Map<String, ?> create(@PathVariable UUID id) {
    var a = buyer();
    var fresh = new AtomicBoolean();
    var result = tx.execute(t ->
      store.once(a, id, () -> {
        var p = book.owned(id, a.id());
        p.in("PENDING_PAYMENT");
        state(p.time("expires").isAfter(Instant.now()));
        var existing = book.rows("SELECT * FROM payment WHERE purchase_id=?", bin(id));
        UUID payment;
        String order;
        if (existing.isEmpty()) {
          payment = UUID.randomUUID();
          fresh.set(true);
          order =
            gateway instanceof RazorpayAdapter mock ? mock.create(p.amount("total")) : "intent_" + payment;
          db.update(
            "INSERT INTO payment(id,purchase_id,gateway_order,amount,currency,state) VALUES(?,?,?,?,'INR','PENDING')",
            bin(payment),
            bin(id),
            order,
            p.amount("total")
          );
          book.log(id, null, a.id(), "PAYMENT_PENDING", null);
        } else {
          payment = existing.getFirst().id();
          order = existing.getFirst().str("gateway_order");
          state(order.startsWith("order_mock_") == gateway instanceof RazorpayAdapter);
        }
        return Map.of(
          "paymentId",
          payment,
          "gatewayOrderId",
          order,
          "amount",
          Catalog.money(p.amount("total")),
          "currency",
          "INR"
        );
      })
    );
    if (!(gateway instanceof RazorpayTestAdapter test)) {
      state(result.get("gatewayOrderId").toString().startsWith("order_mock_"));
      return result;
    }
    UUID mid = UUID.fromString(result.get("paymentId").toString());
    var m = payment(mid);
    String current = m.str("gateway_order");
    String resolved = current.startsWith("intent_")
      ? test.order(mid, RazorpayAdapter.paise(m.amount("amount")), fresh.get())
      : current;
    state(resolved.matches("order_[A-Za-z0-9]+"));
    return tx.execute(t -> {
      store.lock();
      var p = book.owned(id, a.id());
      db.update(
        "UPDATE payment SET gateway_order=? WHERE id=? AND gateway_order=?",
        resolved,
        bin(mid),
        "intent_" + mid
      );
      state(resolved.equals(payment(mid).str("gateway_order")));
      p.in("PENDING_PAYMENT");
      state(p.time("expires").isAfter(Instant.now()));
      return Map.of(
        "paymentId",
        mid,
        "gatewayOrderId",
        resolved,
        "amount",
        m.strMoney("amount"),
        "currency",
        "INR",
        "testKeyId",
        test.keyId
      );
    });
  }

  Row payment(UUID id) {
    return book.one("SELECT * FROM payment WHERE id=?", bin(id));
  }

  @PostMapping("/payments/{id}/mock-capture")
  Map<String, ?> mock(@PathVariable UUID id) {
    var a = buyer();
    state(gateway instanceof RazorpayAdapter);
    var adapter = (RazorpayAdapter) gateway;
    var receipt = store.once(a, id, () -> {
      var m = payment(id);
      var purchase = book.owned(m.id("purchase_id"), a.id());
      m.in("PENDING");
      state(purchase.time("expires").isAfter(Instant.now()));
      String order = m.str("gateway_order");
      adapter.simulate(order);
      return Map.of("order", order);
    });
    return adapter.callback((String) receipt.get("order"));
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @PostMapping("/payments/{id}/verification")
  Map<String, ?> verify(@PathVariable UUID id, @Valid @RequestBody Verification f) {
    var a = buyer();
    var m = payment(id);
    book.owned(m.id("purchase_id"), a.id());
    String order = m.str("gateway_order");
    check(order.equals(f.gatewayOrderId) && gateway.verify(order, f.gatewayPaymentId, f.signature));
    var previous = store.previous(a, f);
    if (previous != null) return previous;
    var charge = gateway.fetch(order);
    return tx.execute(t ->
      store.once(a, f, () -> {
        book.owned(m.id("purchase_id"), a.id());
        return Map.of("status", reconcile(payment(id), f.gatewayPaymentId, a.id(), charge));
      })
    );
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @PostMapping("/payments/{id}/reconciliation")
  Map<String, ?> manual(@PathVariable UUID id, @Valid @RequestBody Reason f) {
    var a = access.actor();
    a.require("finance.reconcile");
    var previous = store.previous(a, f);
    if (previous != null) return previous;
    var m = payment(id);
    var order = m.str("gateway_order");
    if (gateway instanceof RazorpayTestAdapter test) {
      tx.executeWithoutResult(t -> store.audit(a.id(), "reconcile_attempt", id, f.reason));
      if (order.startsWith("intent_")) {
        String found = test.order(id, RazorpayAdapter.paise(m.amount("amount")), false);
        tx.executeWithoutResult(t -> {
          store.lock();
          db.update(
            "UPDATE payment SET gateway_order=? WHERE id=? AND gateway_order=?",
            found,
            bin(id),
            order
          );
        });
      }
      fulfillment.recover(id, test);
    }
    var charge = gateway.fetch(payment(id).str("gateway_order"));
    return tx.execute(t ->
      store.once(a, f, () -> {
        store.audit(a.id(), "reconcile", id, f.reason);
        return Map.of("status", reconcile(payment(id), null, a.id(), charge));
      })
    );
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @PostMapping("/webhooks/razorpay")
  @ResponseStatus(HttpStatus.ACCEPTED)
  Map<String, ?> webhook(
    @RequestBody byte[] raw,
    @RequestHeader("X-Razorpay-Event-Id") String event,
    @RequestHeader("X-Razorpay-Signature") String signature
  ) {
    if (!gateway.webhook(raw, signature)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    check(!event.isBlank() && event.length() <= 191);
    String hash = digest(raw);
    var old = book.rows("SELECT * FROM callback WHERE provider_event=?", event);
    if (!old.isEmpty()) {
      state(hash.equals(old.getFirst().str("digest")));
      return Map.of("receiptId", old.getFirst().id());
    }
    var body = book.json.readTree(raw);
    check("payment.captured".equals(body.path("event").asString("")));
    var entity = body.path("payload").path("payment").path("entity");
    String order = entity.path("order_id").asString(""),
      pay = entity.path("id").asString("");
    var m = book.one("SELECT * FROM payment WHERE gateway_order=?", order);
    check(
      !pay.isBlank() &&
        entity.path("amount").isIntegralNumber() &&
        entity.path("amount").canConvertToLong() &&
        entity.path("amount").asLong() == RazorpayAdapter.paise(m.amount("amount")) &&
        "INR".equals(entity.path("currency").asString("")) &&
        "captured".equals(entity.path("status").asString(""))
    );
    check(order.equals(m.str("gateway_order")));
    var charge = gateway.fetch(order);
    return tx.execute(t -> {
      store.lock();
      var duplicate = book.rows("SELECT * FROM callback WHERE provider_event=?", event);
      if (!duplicate.isEmpty()) {
        state(hash.equals(duplicate.getFirst().str("digest")));
        return Map.of("receiptId", duplicate.getFirst().id());
      }
      reconcile(payment(m.id()), pay, SYSTEM, charge);
      var id = UUID.randomUUID();
      db.update("INSERT INTO callback(id,provider_event,digest) VALUES(?,?,?)", bin(id), event, hash);
      return Map.of("receiptId", id);
    });
  }

  String reconcile(Row m, String expected, UUID actor, Gateway.Charge charge) {
    String order = m.str("gateway_order");

    state(
      order.equals(charge.order()) &&
        charge.amount() == RazorpayAdapter.paise(m.amount("amount")) &&
        "INR".equals(charge.currency())
    );
    if (expected != null) check(expected.equals(charge.payment()) && "captured".equals(charge.status()));
    if (m.data().get("captured") != null) {
      state(m.str("gateway_payment").equals(charge.payment()));
      return m.status();
    }
    state(!"refunded".equals(charge.status()));
    var pid = m.id("purchase_id");
    book.expire(book.order(pid));
    if (!"captured".equals(charge.status())) return payment(m.id()).status();
    state(charge.payment() != null && !charge.payment().isBlank());
    var p = book.order(pid);
    boolean late = !p.status().equals("PENDING_PAYMENT");
    var parts = book.parts(pid);
    String status = late ? "REFUND_REQUIRED" : "VERIFIED_CAPTURED";
    db.update(
      "UPDATE payment SET state=?,gateway_payment=?,captured=CURRENT_TIMESTAMP(6) WHERE id=?",
      status,
      charge.payment(),
      bin(m.id())
    );
    if (!late) book.release(pid, true);
    for (var s : parts) {
      var amount = s.amount("subtotal");
      db.update(
        "UPDATE seller_order SET state=?,refundable=? WHERE id=?",
        late ? "REFUND_REQUIRED" : "CONFIRMED",
        late ? amount : ZERO,
        bin(s.id())
      );
      book.entry(s.id(), s.id(), "CAPTURE", ZERO, amount);
      if (!late) {
        book.entry(s.id(), s.id(), "COMMISSION", s.amount("commission"), ZERO);
        db.update(
          "INSERT INTO invoice(id,seller_order_id,snapshot) VALUES(?,?,?)",
          bin(UUID.randomUUID()),
          bin(s.id()),
          book.json.writeValueAsString(book.snapshot(s))
        );
      }
    }
    book.derive(pid);
    book.log(pid, null, actor, status, null);
    store.event(
      pid,
      "Payment.Verified",
      Map.of(
        "paymentId",
        m.id(),
        "purchaseId",
        pid,
        "amount",
        Catalog.money(m.amount("amount")),
        "currency",
        "INR"
      )
    );
    if (!late) store.event(
      pid,
      "Order.Confirmed",
      Map.of(
        "purchaseId",
        pid,
        "buyerId",
        p.id("buyer"),
        "sellerIds",
        parts
          .stream()
          .map(part -> part.id("seller"))
          .toList(),
        "sellerOrderIds",
        parts.stream().map(Row::id).toList()
      )
    );
    return status;
  }

  @Scheduled(fixedDelay = 3000)
  public void tick() {
    store.lock();
    for (var p : book.rows(
      "SELECT * FROM purchase WHERE state='PENDING_PAYMENT' AND expires<=CURRENT_TIMESTAMP(6) LIMIT 100"
    ))
      book.expire(p);
    if (!(gateway instanceof RazorpayAdapter)) return;
    for (var m : book.rows(
      """
      SELECT m.* FROM payment m JOIN mock_charge g ON m.gateway_order=g.gateway_order
      WHERE m.captured IS NULL AND g.state='captured' AND g.paise=m.amount*100 AND g.currency=m.currency AND g.gateway_payment IS NOT NULL LIMIT 100
      """
    ))
      reconcile(m, null, SYSTEM, gateway.fetch(m.str("gateway_order")));
  }
}
