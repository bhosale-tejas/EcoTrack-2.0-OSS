package org.ecotrack.commerce;

import static org.ecotrack.commerce.Store.*;

import java.math.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
class OrderBook {

  final Store store;
  final JdbcTemplate db;
  final JsonMapper json;
  final BigDecimal commission, tax;
  final Duration hold;
  final int days;
  static final UUID SYSTEM = new UUID(0, 0);

  OrderBook(
    Store store,
    JsonMapper json,
    @Value("${orders.commission}") BigDecimal commission,
    @Value("${orders.tax}") BigDecimal tax,
    @Value("${orders.reservation}") Duration hold,
    @Value("${orders.return-days}") int days
  ) {
    this.store = store;
    db = store.db;
    this.json = json;
    this.commission = commission;
    this.tax = tax;
    this.hold = hold;
    this.days = days;
    for (var rate : List.of(commission, tax))
      check(rate.scale() <= 5 && rate.signum() >= 0 && rate.compareTo(BigDecimal.ONE) <= 0);
    check(hold.isPositive() && days >= 0);
  }

  record Row(Map<String, Object> data) {
    UUID id(String k) {
      return uuid((byte[]) data.get(k));
    }

    UUID id() {
      return id("id");
    }

    String str(String k) {
      return (String) data.get(k);
    }

    String status() {
      return str("state");
    }

    BigDecimal amount(String k) {
      return (BigDecimal) data.get(k);
    }

    String strMoney(String k) {
      return Catalog.money(amount(k));
    }

    int num(String k) {
      return ((Number) data.get(k)).intValue();
    }

    Instant time(String k) {
      var t = data.get(k);
      return t instanceof LocalDateTime d
        ? d.toInstant(ZoneOffset.UTC)
        : ((java.sql.Timestamp) t).toInstant();
    }

    void in(String... states) {
      state(List.of(states).contains(status()));
    }
  }

  List<Row> rows(String sql, Object... args) {
    return db.queryForList(sql, args).stream().map(Row::new).toList();
  }

  Row one(String sql, Object... args) {
    var r = rows(sql, args);
    visible(r.size() == 1);
    return r.getFirst();
  }

  Row order(UUID id) {
    return one("SELECT * FROM purchase WHERE id=?", bin(id));
  }

  Row owned(UUID id, UUID buyer) {
    var p = order(id);
    visible(p.id("buyer").equals(buyer));
    return p;
  }

  List<Row> parts(UUID id) {
    return rows("SELECT * FROM seller_order WHERE purchase_id=? ORDER BY id", bin(id));
  }

  List<Row> lines(UUID sid) {
    return rows("SELECT * FROM order_line WHERE seller_order_id=? ORDER BY id", bin(sid));
  }

  static BigDecimal round(BigDecimal n) {
    return n.setScale(2, RoundingMode.HALF_UP);
  }

  static BigDecimal fee(BigDecimal n, BigDecimal rate) {
    return round(n.multiply(rate));
  }

  void log(UUID purchase, UUID part, UUID actor, String action, String reason) {
    db.update(
      "INSERT INTO order_history(purchase_id,seller_order_id,actor,state) VALUES(?,?,?,?)",
      bin(purchase),
      part == null ? null : bin(part),
      bin(actor),
      action
    );
    store.audit(actor, action, part == null ? purchase : part, reason);
  }

  void entry(UUID sid, UUID ref, String kind, BigDecimal debit, BigDecimal credit) {
    db.update(
      "INSERT INTO financial_entry(seller_order_id,source_key,kind,debit,credit) VALUES(?,?,?,?,?)",
      bin(sid),
      ref + "/" + kind,
      kind,
      debit,
      credit
    );
  }

  record Item(
    UUID productId,
    UUID seller,
    String title,
    int quantity,
    @com.fasterxml.jackson.annotation.JsonFormat(
      shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING
    )
    BigDecimal price,
    @com.fasterxml.jackson.annotation.JsonFormat(
      shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING
    )
    BigDecimal discount,
    @com.fasterxml.jackson.annotation.JsonFormat(
      shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING
    )
    BigDecimal tax,
    @com.fasterxml.jackson.annotation.JsonFormat(
      shape = com.fasterxml.jackson.annotation.JsonFormat.Shape.STRING
    )
    BigDecimal total,
    long version
  ) {}

  record Quote(long cartVersion, String total, List<Item> items) {}

  Quote quote(UUID buyer) {
    var items = db.query(
      """
      SELECT p.*,b.quantity,COALESCE(o.discount,0) discount FROM basket_item b JOIN product p ON b.product_id=p.id
      LEFT JOIN offer o ON p.id=o.product_id AND o.cancelled=FALSE AND o.starts<=CURRENT_TIMESTAMP(6) AND o.ends>CURRENT_TIMESTAMP(6)
      WHERE b.buyer=? AND b.kind='CART' ORDER BY p.id
      """,
      (r, i) -> {
        int qty = r.getInt("quantity");
        UUID seller = uuid(r.getBytes("seller"));
        state(
          !seller.equals(buyer) &&
            !r.getBoolean("archived") &&
            qty <= r.getInt("stock") - r.getInt("reserved")
        );
        var price = r.getBigDecimal("price");
        var discount = round(r.getBigDecimal("discount"));
        var net = price.subtract(discount).multiply(BigDecimal.valueOf(qty));
        var vat = fee(net, tax);
        return new Item(
          uuid(r.getBytes("id")),
          seller,
          r.getString("title"),
          qty,
          price,
          discount,
          vat,
          round(net.add(vat)),
          r.getLong("version")
        );
      },
      bin(buyer)
    );
    var sum = items.stream().map(Item::total).reduce(BigDecimal.ZERO, BigDecimal::add);
    state(!items.isEmpty() && sum.signum() > 0 && sum.precision() <= 18);
    long version =
      Long.parseLong(
        digest((buyer.toString() + items).getBytes(StandardCharsets.UTF_8)).substring(0, 13),
        16
      ) + 1;
    return new Quote(version, Catalog.money(sum), items);
  }

  BigDecimal currentCommission(){return db.queryForList("SELECT new_value FROM admin_policy ORDER BY revision DESC LIMIT 1",Integer.class).stream().findFirst().map(v -> BigDecimal.valueOf(v,4)).orElse(commission);}
  Map<String, ?> checkout(UUID buyer, long version, String address) {
    var commission = currentCommission();
    var quote = quote(buyer);
    state(version == quote.cartVersion);
    UUID id = UUID.randomUUID();
    var until = ts(Instant.now().plus(hold));
    db.update(
      "INSERT INTO purchase(id,buyer,address_snapshot,total,currency,state,expires,commission_rate,tax_rate,return_days) VALUES(?,?,?,?,'INR','PENDING_PAYMENT',?,?,?,?)",
      bin(id),
      bin(buyer),
      address,
      new BigDecimal(quote.total),
      until,
      commission,
      tax,
      days
    );
    var groups = quote.items.stream().collect(java.util.stream.Collectors.groupingBy(Item::seller));
    for (var group : groups.entrySet()) {
      UUID sid = UUID.randomUUID();
      var subtotal = group.getValue().stream().map(Item::total).reduce(BigDecimal.ZERO, BigDecimal::add);
      db.update(
        "INSERT INTO seller_order(id,purchase_id,seller,subtotal,commission,state) VALUES(?,?,?,?,?,'PENDING_PAYMENT')",
        bin(sid),
        bin(id),
        bin(group.getKey()),
        subtotal,
        fee(subtotal, commission)
      );
      for (var item : group.getValue()) {
        state(
          db.update(
            "UPDATE product SET reserved=reserved+? WHERE id=? AND archived=FALSE AND stock-reserved>=?",
            item.quantity,
            bin(item.productId),
            item.quantity
          ) == 1
        );
        var line = UUID.randomUUID();
        db.update(
          "INSERT INTO order_line VALUES(?,?,?,?,?,?,?,?,?)",
          bin(line),
          bin(sid),
          bin(item.productId),
          item.title,
          item.price,
          item.discount,
          item.tax,
          item.quantity,
          item.total
        );
        db.update("INSERT INTO reservation VALUES(?,?,?,'HELD')", bin(line), item.quantity, until);
      }
    }
    db.update("DELETE FROM basket_item WHERE buyer=? AND kind='CART'", bin(buyer));
    log(id, null, buyer, "PENDING_PAYMENT", null);
    return Map.of("purchaseId", id, "total", quote.total);
  }

  void release(UUID pid, boolean paid) {
    for (var part : parts(pid))
      for (var line : lines(part.id())) {
        int qty = line.num("quantity");
        state(
          db.update(
            "UPDATE reservation SET state=? WHERE order_line_id=? AND state='HELD'",
            paid ? "CONSUMED" : "RELEASED",
            bin(line.id())
          ) == 1
        );
        state(
          db.update(
            "UPDATE product SET reserved=reserved-?,stock=stock-?,version=version+1 WHERE id=? AND reserved>=?",
            qty,
            paid ? qty : 0,
            bin(line.id("product_id")),
            qty
          ) == 1
        );
      }
  }

  void expire(Row p) {
    if (p.status().equals("PENDING_PAYMENT") && !p.time("expires").isAfter(Instant.now())) {
      release(p.id(), false);
      db.update("UPDATE purchase SET state='EXPIRED' WHERE id=?", bin(p.id()));
      db.update("UPDATE seller_order SET state='EXPIRED' WHERE purchase_id=?", bin(p.id()));
      db.update("UPDATE payment SET state='EXPIRED' WHERE purchase_id=?", bin(p.id()));
      log(p.id(), null, SYSTEM, "EXPIRED", null);
    }
  }

  void derive(UUID pid) {
    var states = parts(pid).stream().map(Row::status).distinct().toList();
    db.update(
      "UPDATE purchase SET state=? WHERE id=?",
      states.size() == 1 ? states.getFirst() : "PARTIAL",
      bin(pid)
    );
  }

  Map<String, ?> snapshot(Row part) {
    var p = order(part.id("purchase_id"));
    var items = lines(part.id())
      .stream()
      .map(l ->
        Map.of(
          "orderLineId",
          l.id(),
          "title",
          l.str("title_snapshot"),
          "quantity",
          l.num("quantity"),
          "unitPrice",
          l.amount("unit_price").toPlainString(),
          "discount",
          l.amount("discount").toPlainString(),
          "tax",
          l.amount("tax").toPlainString(),
          "total",
          l.amount("line_total").toPlainString()
        )
      )
      .toList();
    return Map.of(
      "sellerOrderId",
      part.id(),
      "seller",
      part.id("seller"),
      "address",
      p.str("address_snapshot"),
      "currency",
      "INR",
      "total",
      part.amount("subtotal").toPlainString(),
      "items",
      items
    );
  }
}
