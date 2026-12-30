package org.ecotrack.commerce;

import static org.ecotrack.commerce.OrderBook.*;
import static org.ecotrack.commerce.Store.*;

import java.util.*;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/commerce")
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class OrderViews {

  final OrderBook book;
  final Access access;

  OrderViews(OrderBook book, Access access) {
    this.book = book;
    this.access = access;
  }

  record Page(List<?> items, String nextCursor) {}

  Page page(List<?> items, Map<String, String> q) {
    Catalog.keys(q);
    int start = q.containsKey("cursor")
      ? Integer.parseInt(new String(Base64.getUrlDecoder().decode(q.get("cursor"))))
      : 0;
    int size = Integer.parseInt(q.getOrDefault("limit", "20"));
    check(start >= 0 && start <= items.size() && size > 0 && size <= 100);
    int end = Math.min(start + size, items.size());
    return new Page(
      items.subList(start, end),
      end < items.size() ? Base64.getUrlEncoder().encodeToString(Integer.toString(end).getBytes()) : null
    );
  }

  UUID buyer() {
    var a = access.actor();
    a.require("CITIZEN");
    return a.id();
  }

  @GetMapping("/purchases")
  Page purchases(@RequestParam Map<String, String> q) {
    return page(
      book
        .rows("SELECT * FROM purchase WHERE buyer=? ORDER BY created_at DESC,id", bin(buyer()))
        .stream()
        .map(p -> Map.of("purchaseId", p.id(), "status", p.status(), "total", p.strMoney("total")))
        .toList(),
      q
    );
  }

  Map<String, ?> payment(Row m) {
    return Map.of("paymentId", m.id(), "status", m.status(), "amount", m.strMoney("amount"));
  }

  @GetMapping("/purchases/{id}/payments")
  Page payments(@PathVariable UUID id, @RequestParam Map<String, String> q) {
    book.owned(id, buyer());
    return page(
      book.rows("SELECT * FROM payment WHERE purchase_id=?", bin(id)).stream().map(this::payment).toList(),
      q
    );
  }

  @GetMapping("/purchases/{id}/reservations")
  Page reservations(@PathVariable UUID id, @RequestParam Map<String, String> q) {
    book.owned(id, buyer());
    return page(
      book
        .rows(
          "SELECT l.product_id,r.quantity,r.expires FROM reservation r JOIN order_line l ON r.order_line_id=l.id JOIN seller_order s ON s.id=l.seller_order_id WHERE s.purchase_id=? AND r.state='HELD' ORDER BY l.id",
          bin(id)
        )
        .stream()
        .map(r ->
          Map.of(
            "productId",
            r.id("product_id"),
            "quantity",
            r.num("quantity"),
            "expires",
            r.time("expires")
          )
        )
        .toList(),
      q
    );
  }

  @GetMapping("/purchases/{id}/invoices")
  Page invoices(@PathVariable UUID id, @RequestParam Map<String, String> q) {
    book.owned(id, buyer());
    return page(
      book
        .rows(
          "SELECT i.*,s.subtotal FROM invoice i JOIN seller_order s ON i.seller_order_id=s.id WHERE s.purchase_id=? ORDER BY i.id",
          bin(id)
        )
        .stream()
        .map(i ->
          Map.of(
            "invoiceId",
            i.id(),
            "total",
            i.strMoney("subtotal"),
            "snapshot",
            book.json.readTree(i.str("snapshot"))
          )
        )
        .toList(),
      q
    );
  }

  @GetMapping("/reconciliation")
  Page reconciliation(@RequestParam Map<String, String> q) {
    access.actor().require("finance.reconcile");
    return page(
      book
        .rows(
          "SELECT m.* FROM payment m JOIN purchase p ON p.id=m.purchase_id ORDER BY p.created_at DESC,m.id"
        )
        .stream()
        .map(this::payment)
        .toList(),
      q
    );
  }

  @GetMapping("/seller-orders")
  Page seller(@RequestParam Map<String, String> q) {
    var a = access.actor();
    a.require("SELLER");
    return page(
      book
        .rows(
          "SELECT s.* FROM seller_order s JOIN purchase p ON p.id=s.purchase_id WHERE s.seller=? AND s.state NOT IN ('PENDING_PAYMENT','EXPIRED','REFUND_REQUIRED','REFUNDED') ORDER BY p.created_at DESC,s.id",
          bin(a.id())
        )
        .stream()
        .map(s -> part(s, true))
        .toList(),
      q
    );
  }

  Map<String, Object> part(Row s, boolean seller) {
    var result = new LinkedHashMap<String, Object>();
    result.put("sellerOrderId", s.id());
    result.put("status", s.status());
    result.put("subtotal", s.strMoney("subtotal"));
    result.put("tracking", Objects.toString(s.str("tracking"), ""));
    result.put("refunded", s.strMoney("refunded"));
    result.put("eligible", Catalog.money(s.amount("refundable").subtract(s.amount("refunded"))));
    result.put("items", book.snapshot(s).get("items"));
    result.put(
      "returns",
      book
        .rows(
          "SELECT r.* FROM return_request r JOIN order_line l ON r.order_line_id=l.id WHERE l.seller_order_id=? ORDER BY r.id",
          bin(s.id())
        )
        .stream()
        .map(r ->
          Map.of(
            "returnId",
            r.id(),
            "status",
            r.status(),
            "quantity",
            r.num("quantity"),
            "orderLineId",
            r.id("order_line_id"),
            "reason",
            r.str("reason")
          )
        )
        .toList()
    );
    if (seller) {
      result.put("commission", s.strMoney("commission"));
      if (Set.of("CONFIRMED", "PROCESSING", "SHIPPED").contains(s.status())) result.put(
        "address",
        book.order(s.id("purchase_id")).str("address_snapshot")
      );
    }
    return result;
  }

  @GetMapping("/purchases/{id}")
  Map<String, ?> history(@PathVariable UUID id) {
    var p = book.owned(id, buyer());
    return Map.of(
      "status",
      p.status(),
      "total",
      p.strMoney("total"),
      "expires",
      p.time("expires"),
      "orders",
      book
        .parts(id)
        .stream()
        .map(s -> part(s, false))
        .toList(),
      "history",
      book
        .rows("SELECT * FROM order_history WHERE purchase_id=? ORDER BY id", bin(id))
        .stream()
        .map(r -> Map.of("status", r.status(), "at", r.time("created_at")))
        .toList()
    );
  }

  @GetMapping("/payments/{id}/ledger")
  Map<String, ?> ledger(@PathVariable UUID id) {
    var a = access.actor();
    if (
      !a.permissions().contains("finance.refund") && !a.permissions().contains("finance.settle")
    ) a.require("finance.reconcile");
    else a.require("ADMIN");
    var m = book.one("SELECT * FROM payment WHERE id=?", bin(id));
    return Map.of(
      "paymentId",
      id,
      "status",
      m.status(),
      "amount",
      m.strMoney("amount"),
      "refunded",
      m.strMoney("refunded"),
      "orders",
      book
        .parts(m.id("purchase_id"))
        .stream()
        .map(s ->
          Map.of(
            "sellerOrderId",
            s.id(),
            "subtotal",
            s.strMoney("subtotal"),
            "status",
            s.status(),
            "commission",
            s.strMoney("commission"),
            "eligible",
            Catalog.money(s.amount("refundable").subtract(s.amount("refunded"))),
            "entries",
            book
              .rows("SELECT * FROM financial_entry WHERE seller_order_id=? ORDER BY id", bin(s.id()))
              .stream()
              .map(r ->
                Map.of(
                  "kind",
                  r.str("kind"),
                  "debit",
                  r.strMoney("debit"),
                  "credit",
                  r.strMoney("credit"),
                  "source",
                  r.str("source_key")
                )
              )
              .toList()
          )
        )
        .toList()
    );
  }
}
