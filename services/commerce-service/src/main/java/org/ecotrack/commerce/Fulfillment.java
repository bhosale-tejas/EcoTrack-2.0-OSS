package org.ecotrack.commerce;

import static java.math.BigDecimal.ZERO;
import static org.ecotrack.commerce.OrderBook.*;
import static org.ecotrack.commerce.Store.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/commerce")
@Transactional
class Fulfillment {

  final Access access;
  final Store store;
  final JdbcTemplate db;
  final OrderBook book;
  final Gateway gateway;

  private final TransactionTemplate tx;

  Fulfillment(Access access, OrderBook book, Gateway gateway, TransactionTemplate tx) {
    this.tx = tx;
    this.access = access;
    this.book = book;
    store = book.store;
    db = book.db;
    this.gateway = gateway;
  }

  record Progress(@NotBlank String status, @NotBlank @Size(max = 191) String tracking) {}

  record Reason(@NotBlank @Size(max = 191) String reason) {}

  record Return(
    @NotNull UUID orderLineId,
    @Positive int quantity,
    @NotBlank @Size(max = 191) String reason
  ) {}

  record Decision(
    @NotNull @Pattern(regexp = "APPROVE|REJECT") String decision,
    @NotBlank @Size(max = 191) String reason
  ) {}

  record Refund(
    @NotNull UUID sellerOrderId,
    @NotNull @Pattern(regexp = "[0-9]{1,17}\\.[0-9]{2}") String amount,
    @NotBlank @Size(max = 191) String reason
  ) {}

  record Settlement(@NotNull UUID sellerOrderId, @NotBlank @Size(max = 191) String reason) {}

  Row part(UUID sid) {
    return book.one("SELECT * FROM seller_order WHERE id=?", bin(sid));
  }

  void unSettled(UUID id) {
    state(book.rows("SELECT id FROM settlement WHERE seller_order_id=?", bin(id)).isEmpty());
  }

  void update(Row s, UUID actor, String status, String reason) {
    db.update("UPDATE seller_order SET state=? WHERE id=?", status, bin(s.id()));
    book.derive(s.id("purchase_id"));
    book.log(s.id("purchase_id"), s.id(), actor, status, reason);
  }

  @PatchMapping("/seller-orders/{id}")
  Map<String, ?> fulfill(@PathVariable UUID id, @Valid @RequestBody Progress f) {
    var a = access.actor();
    a.require("SELLER");
    return store.once(a, f, () -> {
      var s = part(id);
      visible(s.id("seller").equals(a.id()));
      switch (f.status) {
        case "PROCESSING" -> s.in("CONFIRMED");
        case "SHIPPED" -> s.in("PROCESSING");
        case "DELIVERED" -> {
          s.in("SHIPPED");
          var buyer = book.order(s.id("purchase_id")).id("buyer");
          var now = ts(Instant.now());
          db.update("UPDATE seller_order SET delivered=? WHERE id=?", now, bin(id));
          for (var line : book.lines(id))
            db.update(
              "INSERT INTO verified_line(id,buyer,product_id,quantity,net_inr,delivered_at) VALUES(?,?,?,?,?,?)",
              bin(line.id()),
              bin(buyer),
              bin(line.id("product_id")),
              line.num("quantity"),
              line.amount("line_total"),
              now
            );
        }
        default -> throw new IllegalArgumentException();
      }
      db.update("UPDATE seller_order SET tracking=? WHERE id=?", f.tracking, bin(id));
      update(s, a.id(), f.status, f.tracking);
      return Map.of("orderId", id);
    });
  }

  @PostMapping("/seller-orders/{id}/cancellations")
  Map<String, ?> cancel(@PathVariable UUID id, @Valid @RequestBody Reason f) {
    var a = access.actor();
    a.require("CITIZEN");
    return store.once(a, f, () -> {
      var s = part(id);
      book.owned(s.id("purchase_id"), a.id());
      s.in("CONFIRMED", "PROCESSING");
      for (var line : book.lines(id)) restock(line, line.num("quantity"));
      db.update("UPDATE seller_order SET refundable=subtotal WHERE id=?", bin(id));
      update(s, a.id(), "CANCELLED", f.reason);
      return Map.of("orderId", id);
    });
  }

  void restock(Row line, int qty) {
    state(
      db.update(
        "UPDATE product SET stock=stock+?,version=version+1 WHERE id=? AND stock<=?",
        qty,
        bin(line.id("product_id")),
        Integer.MAX_VALUE - qty
      ) == 1
    );
  }

  Instant deadline(Row part, Row purchase) {
    return part.time("delivered").plus(Duration.ofDays(purchase.num("return_days")));
  }

  @PostMapping("/seller-orders/{id}/returns")
  Map<String, ?> request(@PathVariable UUID id, @Valid @RequestBody Return f) {
    var a = access.actor();
    a.require("CITIZEN");
    return store.once(a, f, () -> {
      var s = part(id);
      var p = book.owned(s.id("purchase_id"), a.id());
      s.in("DELIVERED", "PARTIALLY_RETURNED");
      unSettled(id);
      state(Instant.now().isBefore(deadline(s, p)));
      var l = book.one(
        "SELECT * FROM order_line WHERE id=? AND seller_order_id=?",
        bin(f.orderLineId),
        bin(id)
      );
      check(f.quantity <= l.num("quantity"));
      UUID rid = UUID.randomUUID();
      var value = l
        .amount("line_total")
        .multiply(BigDecimal.valueOf(f.quantity))
        .divide(BigDecimal.valueOf(l.num("quantity")), 2, RoundingMode.HALF_UP);
      db.update(
        "INSERT INTO return_request VALUES(?,?,?,?,'REQUESTED',?)",
        bin(rid),
        bin(l.id()),
        f.quantity,
        f.reason,
        value
      );
      update(s, a.id(), "RETURN_REQUESTED", f.reason);
      return Map.of("returnId", rid);
    });
  }

  @PostMapping("/returns/{id}/decisions")
  Map<String, ?> decide(@PathVariable UUID id, @Valid @RequestBody Decision f) {
    var a = access.actor();
    a.require("SELLER");
    return store.once(a, f, () -> {
      var r = book.one("SELECT * FROM return_request WHERE id=?", bin(id));
      var l = book.one("SELECT * FROM order_line WHERE id=?", bin(r.id("order_line_id")));
      var s = part(l.id("seller_order_id"));
      visible(s.id("seller").equals(a.id()));
      r.in("REQUESTED");
      s.in("RETURN_REQUESTED");
      db.update("UPDATE return_request SET state=? WHERE id=?", f.decision, bin(id));
      if (f.decision.equals("APPROVE")) {
        restock(l, r.num("quantity"));
        db.update(
          "UPDATE seller_order SET refundable=refundable+? WHERE id=?",
          r.amount("amount"),
          bin(s.id())
        );
        if (r.num("quantity") == l.num("quantity")) db.update(
          "UPDATE verified_line SET revoked=TRUE WHERE id=?",
          bin(l.id())
        );
        else db.update(
          "UPDATE verified_line SET quantity=quantity-?,net_inr=net_inr-? WHERE id=?",
          r.num("quantity"),
          r.amount("amount"),
          bin(l.id())
        );
      }
      var fresh = part(s.id());
      var available = fresh.amount("refundable");
      update(
        s,
        a.id(),
        available.compareTo(s.amount("subtotal")) == 0
          ? "RETURNED"
          : available.signum() > 0
            ? "PARTIALLY_RETURNED"
            : "DELIVERED",
        f.reason
      );
      return Map.of("returnId", id);
    });
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @PostMapping("/payments/{id}/refunds")
  Map<String, ?> refund(@PathVariable UUID id, @Valid @RequestBody Refund f) {
    var a = access.actor();
    a.require("finance.refund");
    var fresh = new AtomicBoolean();
    var result = tx.execute(t ->
      store.once(a, f, () -> {
        state(book.rows("SELECT id FROM test_refund_intent WHERE payment_id=?", bin(id)).isEmpty());
        UUID rid = UUID.randomUUID();
        apply(id, f, a.id(), rid, null);
        fresh.set(true);
        return Map.of("refundId", rid);
      })
    );
    if (gateway instanceof RazorpayTestAdapter test) {
      UUID rid = UUID.fromString(result.get("refundId").toString());
      resolve(id, test, rid, fresh.get());
    }
    return result;
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  void recover(UUID id, RazorpayTestAdapter test) {
    var rows = book.rows("SELECT id FROM test_refund_intent WHERE payment_id=?", bin(id));
    if (!rows.isEmpty()) resolve(id, test, rows.getFirst().id(), false);
  }

  private void resolve(UUID id, RazorpayTestAdapter test, UUID rid, boolean fresh) {
    var pending = book.rows(
      "SELECT i.*,m.gateway_payment FROM test_refund_intent i JOIN payment m ON i.payment_id=m.id WHERE i.id=? AND i.payment_id=?",
      bin(rid),
      bin(id)
    );
    if (pending.isEmpty()) {
      state(!book.rows("SELECT id FROM refund WHERE id=? AND payment_id=?", bin(rid), bin(id)).isEmpty());
      return;
    }
    var intent = pending.getFirst();
    String ref = test.refund(
      intent.str("gateway_payment"),
      rid,
      RazorpayAdapter.paise(intent.amount("amount")),
      fresh
    );
    tx.executeWithoutResult(t -> {
      store.lock();
      if (db.update("DELETE FROM test_refund_intent WHERE id=?", bin(rid)) == 0) return;
      var request = new Refund(intent.id("seller_order_id"), intent.strMoney("amount"), intent.str("reason"));
      apply(id, request, intent.id("actor"), rid, ref);
    });
  }

  private void apply(UUID id, Refund f, UUID actor, UUID rid, String ref) {
    var m = book.one("SELECT * FROM payment WHERE id=? FOR UPDATE", bin(id));
    var s = part(f.sellerOrderId);
    visible(s.id("purchase_id").equals(m.id("purchase_id")));
    unSettled(s.id());
    var amount = new BigDecimal(f.amount);
    check(amount.signum() > 0);
    var refunded = s.amount("refunded").add(amount);
    state(
      m.data().get("captured") != null &&
        refunded.compareTo(s.amount("refundable")) <= 0 &&
        m.amount("refunded").add(amount).compareTo(m.amount("amount")) <= 0
    );
    if (ref == null) {
      if (gateway instanceof RazorpayAdapter mock) {
        state(m.str("gateway_order").startsWith("order_mock_"));
        ref = mock.refund(m.str("gateway_order"), RazorpayAdapter.paise(amount));
      } else {
        state(m.str("gateway_payment").matches("pay_[A-Za-z0-9]+"));
        db.update(
          "INSERT INTO test_refund_intent(id,payment_id,seller_order_id,actor,amount,reason) VALUES(?,?,?,?,?,?)",
          bin(rid),
          bin(id),
          bin(s.id()),
          bin(actor),
          amount,
          f.reason
        );
        book.log(m.id("purchase_id"), s.id(), actor, "REFUND_PENDING", f.reason);
        return;
      }
    }
    db.update(
      "INSERT INTO refund(id,payment_id,seller_order_id,amount,gateway_ref,reason) VALUES(?,?,?,?,?,?)",
      bin(rid),
      bin(id),
      bin(s.id()),
      amount,
      ref,
      f.reason
    );
    db.update("UPDATE seller_order SET refunded=? WHERE id=?", refunded, bin(s.id()));
    String status =
      m.amount("refunded").add(amount).compareTo(m.amount("amount")) == 0 ? "REFUNDED" : "PARTIALLY_REFUNDED";
    db.update("UPDATE payment SET state=?,refunded=refunded+? WHERE id=?", status, amount, bin(id));
    book.entry(s.id(), rid, "REFUND", amount, ZERO);
    if (s.status().equals("REFUND_REQUIRED")) {
      if (refunded.compareTo(s.amount("subtotal")) == 0) update(s, actor, "REFUNDED", f.reason);
    } else {
      var rate = book.order(s.id("purchase_id")).amount("commission_rate");
      var adjusted = fee(s.amount("subtotal").subtract(refunded), rate);
      var reversal = s.amount("commission").subtract(adjusted);
      db.update("UPDATE seller_order SET commission=? WHERE id=?", adjusted, bin(s.id()));
      book.entry(s.id(), rid, "COMMISSION_REVERSAL", ZERO, reversal);
    }
    book.log(s.id("purchase_id"), s.id(), actor, status, f.reason);
  }

  @PostMapping("/settlements")
  Map<String, ?> settle(@Valid @RequestBody Settlement f) {
    var a = access.actor();
    a.require("finance.settle");
    return store.once(a, f, () -> {
      var s = part(f.sellerOrderId);
      s.in("DELIVERED", "PARTIALLY_RETURNED");
      unSettled(s.id());
      state(
        !Instant.now().isBefore(deadline(s, book.order(s.id("purchase_id")))) &&
          s.amount("refundable").compareTo(s.amount("refunded")) == 0
      );
      var amount = s.amount("subtotal").subtract(s.amount("refunded")).subtract(s.amount("commission"));
      state(
        amount.compareTo(
          db.queryForObject(
            "SELECT SUM(credit-debit) FROM financial_entry WHERE seller_order_id=?",
            BigDecimal.class,
            bin(s.id())
          )
        ) == 0
      );
      UUID id = UUID.randomUUID();
      db.update(
        "INSERT INTO settlement(id,seller_order_id,amount) VALUES(?,?,?)",
        bin(id),
        bin(s.id()),
        amount
      );
      book.entry(s.id(), id, "SIMULATED_SETTLEMENT", amount, ZERO);
      book.log(s.id("purchase_id"), s.id(), a.id(), "SIMULATED_SETTLEMENT", f.reason);
      return Map.of("settlementId", id);
    });
  }
}
