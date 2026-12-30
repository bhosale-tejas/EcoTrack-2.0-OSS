package org.ecotrack.commerce;

import static org.ecotrack.commerce.Store.*;

import java.math.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/commerce")
@Transactional(readOnly = true)
class Catalog {

  final JdbcTemplate db;
  final Access access;

  @Value("${market.reviews-enabled}")
  boolean enabled;

  Catalog(Store store, Access access) {
    db = store.db;
    this.access = access;
  }

  record Page(List<?> items, String nextCursor) {}

  private Page page(Map<String, String> q, String sql, List<?> params, RowMapper<?> mapper) {
    int limit = Integer.parseInt(q.getOrDefault("limit", "20")),
      offset = q.containsKey("cursor")
        ? Integer.parseInt(new String(Base64.getUrlDecoder().decode(q.get("cursor"))))
        : 0;
    check(offset >= 0 && limit > 0 && limit <= 100);
    var args = new ArrayList<Object>(params);
    args.add(limit + 1);
    args.add(offset);
    var list = db.query(sql + " LIMIT ? OFFSET ?", mapper, args.toArray());
    return list.size() <= limit
      ? new Page(list, null)
      : new Page(
          list.subList(0, limit),
          Base64.getUrlEncoder().encodeToString(Integer.toString(offset + limit).getBytes())
        );
  }

  static void keys(Map<String, String> q, String... fields) {
    var allowed = new HashSet<>(List.of("cursor", "limit"));
    allowed.addAll(List.of(fields));
    check(allowed.containsAll(q.keySet()));
  }

  @GetMapping("/categories")
  Page categories(@RequestParam Map<String, String> q) {
    keys(q);
    var a = access.actor();
    boolean seller = a.role().equals("SELLER");
    if (!seller) a.require("CITIZEN");
    return page(
      q,
      "SELECT id,label FROM category c WHERE archived=FALSE AND " +
        (seller ? "seller=?" : "EXISTS(SELECT 1 FROM product WHERE category_id=c.id AND archived=FALSE)") +
        " ORDER BY label,id",
      seller ? List.of(bin(a.id())) : List.of(),
      (r, i) -> Map.of("categoryId", uuid(r.getBytes(1)), "name", r.getString(2))
    );
  }

  static final String FROM = """
  FROM product p JOIN category c ON c.id=p.category_id
  LEFT JOIN offer o ON o.product_id=p.id AND o.cancelled=FALSE AND o.starts<=CURRENT_TIMESTAMP(6) AND o.ends>CURRENT_TIMESTAMP(6)
  LEFT JOIN (SELECT v.product_id,AVG(r.rating) stars,COUNT(*) ratings FROM product_review r JOIN delivered_sale v ON v.id=r.order_line_id
  WHERE r.state='APPROVE' AND v.revoked=FALSE GROUP BY v.product_id) reviews ON reviews.product_id=p.id
  """;
  static final String PRICE = "(p.price-COALESCE(o.discount,0))";
  static final String FIELDS = "SELECT p.*,c.label," + PRICE + " effective,stars,ratings";

  static String money(BigDecimal n) {
    return n.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
  }

  private Map<String, Object> product(java.sql.ResultSet r, boolean seller) throws java.sql.SQLException {
    var m = new LinkedHashMap<String, Object>();
    var id = uuid(r.getBytes("id"));
    m.put("productId", id);
    m.put("categoryId", uuid(r.getBytes("category_id")));
    m.put("category", r.getString("label"));
    m.put("title", r.getString("title"));
    m.put("description", r.getString("description"));
    m.put("price", money(r.getBigDecimal("effective")));
    m.put("listPrice", money(r.getBigDecimal("price")));
    int left = r.getInt("stock") - r.getInt("reserved");
    m.put("available", r.getBoolean("archived") ? 0 : left);
    m.put("stock", seller ? r.getInt("stock") : m.get("available"));
    m.put("archived", r.getBoolean("archived"));
    m.put("rating", r.getDouble("stars"));
    m.put("ratings", r.getInt("ratings"));
    if (seller) {
      m.put("version", r.getLong("version"));
      m.put("threshold", r.getInt("threshold"));
      m.put("lowStock", !r.getBoolean("archived") && left <= r.getInt("threshold"));
    }
    m.put("imageIds", new ArrayList<UUID>());
    return m;
  }

  private void images(List<?> rows) {
    if (rows.isEmpty()) return;
    var ids = new LinkedHashMap<UUID, List<UUID>>();
    for (var item : rows) {
      var row = (Map<?, ?>) item;
      ids.put((UUID) row.get("productId"), (List<UUID>) row.get("imageIds"));
    }
    db.query(
      "SELECT product_id,id FROM product_image WHERE product_id IN (" +
        String.join(",", Collections.nCopies(ids.size(), "?")) +
        ") ORDER BY position_no",
      r -> {
        ids.get(uuid(r.getBytes(1))).add(uuid(r.getBytes(2)));
      },
      ids.keySet().stream().map(Store::bin).toArray()
    );
  }

  @GetMapping("/products")
  Page search(@RequestParam Map<String, String> q) {
    access.actor().require("CITIZEN");
    return list(q, false);
  }

  @GetMapping("/sellers/me/inventory")
  Page inventory(@RequestParam Map<String, String> q) {
    access.actor().require("SELLER");
    return list(q, true);
  }

  private Page list(Map<String, String> q, boolean seller) {
    keys(q, "q", "categoryId", "filter", "min", "max", "sort");
    String sql = FIELDS + " " + FROM + " WHERE ";
    var args = new ArrayList<Object>();
    if (seller) {
      sql += "p.seller=?";
      args.add(bin(access.actor().id()));
    } else sql += "p.archived=FALSE";
    if (q.containsKey("q")) {
      String term = q.get("q").strip();
      check(term.length() <= 191);
      sql += " AND LOCATE(LOWER(?),LOWER(CONCAT(p.title,' ',p.description,' ',c.label)))>0";
      args.add(term);
    }
    if (q.containsKey("categoryId")) {
      sql += " AND p.category_id=?";
      args.add(bin(UUID.fromString(q.get("categoryId"))));
    }
    for (String k : List.of("min", "max"))
      if (q.containsKey(k)) {
        check(q.get(k).matches("[0-9]{1,17}([.][0-9]{1,2})?"));
        sql += " AND " + PRICE + (k.equals("min") ? ">=?" : "<=?");
        args.add(new BigDecimal(q.get(k)));
      }
    sql += switch (q.getOrDefault("filter", "all")) {
      case "all" -> "";
      case "stock" -> " AND p.stock>p.reserved AND p.archived=FALSE";
      case "offers" -> " AND o.id IS NOT NULL AND p.archived=FALSE";
      case "low" -> {
        check(seller);
        yield " AND p.stock-p.reserved<=p.threshold AND p.archived=FALSE";
      }
      default -> throw new IllegalArgumentException();
    };
    sql +=
      " ORDER BY " +
      switch (q.getOrDefault("sort", "newest")) {
        case "newest" -> "p.created_at DESC";
        case "price" -> "effective";
        case "-price" -> "effective DESC";
        default -> throw new IllegalArgumentException();
      } +
      ",p.id";
    var page = page(q, sql, args, (r, i) -> product(r, seller));
    images(page.items);
    return page;
  }

  @GetMapping("/products/{id}")
  Map<String, Object> detail(@PathVariable UUID id) {
    var a = access.actor();
    a.require("CITIZEN");
    var rows = db.query(
      FIELDS + " " + FROM + " WHERE p.id=? AND p.archived=FALSE",
      (r, i) -> product(r, false),
      bin(id)
    );
    visible(!rows.isEmpty());
    images(rows);
    var m = rows.getFirst();
    if (enabled) m.put(
      "eligibleLines",
      db.query(
        """
        SELECT v.id FROM delivered_sale v JOIN product p ON p.id=v.product_id WHERE v.buyer=? AND v.product_id=? AND v.revoked=FALSE
        AND v.delivered_at<=CURRENT_TIMESTAMP(6) AND p.seller<>v.buyer AND NOT EXISTS(SELECT 1 FROM product_review WHERE order_line_id=v.id) ORDER BY v.delivered_at
        """,
        (r, i) -> uuid(r.getBytes(1)),
        bin(a.id()),
        bin(id)
      )
    );
    return m;
  }

  @GetMapping("/cart")
  Page cart(@RequestParam Map<String, String> q) {
    return basket(q, "CART");
  }

  @GetMapping("/wishlist")
  Page wish(@RequestParam Map<String, String> q) {
    return basket(q, "WISH");
  }

  private Page basket(Map<String, String> q, String kind) {
    keys(q);
    var a = access.actor();
    a.require("CITIZEN");
    var page = page(
      q,
      FIELDS +
        ",b.quantity " +
        FROM +
        " JOIN basket_item b ON p.id=b.product_id WHERE b.buyer=? AND b.kind=? ORDER BY p.id",
      List.of(bin(a.id()), kind),
      (r, i) -> {
        var m = product(r, false);
        int n = r.getInt("quantity");
        m.put("quantity", n);
        m.put("valid", n <= (int) m.get("available"));
        m.put("subtotal", money(r.getBigDecimal("effective").multiply(BigDecimal.valueOf(n))));
        return m;
      }
    );
    images(
      page.items
        .stream()
        .filter(x -> !Boolean.TRUE.equals(((Map<?, ?>) x).get("archived")))
        .toList()
    );
    return page;
  }

  @GetMapping("/sellers/me/offers")
  Page offers(@RequestParam Map<String, String> q) {
    keys(q);
    var a = access.actor();
    a.require("SELLER");
    return page(
      q,
      "SELECT o.*,p.title FROM offer o JOIN product p ON p.id=o.product_id WHERE p.seller=? AND o.cancelled=FALSE AND o.ends>CURRENT_TIMESTAMP(6) AND p.archived=FALSE ORDER BY o.starts,o.id",
      List.of(bin(a.id())),
      (r, i) ->
        Map.of(
          "offerId",
          uuid(r.getBytes("id")),
          "productId",
          uuid(r.getBytes("product_id")),
          "title",
          r.getString("title"),
          "discount",
          money(r.getBigDecimal("discount")),
          "starts",
          r.getTimestamp("starts").toInstant(),
          "ends",
          r.getTimestamp("ends").toInstant()
        )
    );
  }

  @GetMapping("/sellers/me/sales")
  Page sales(@RequestParam Map<String, String> q) {
    keys(q);
    var a = access.actor();
    a.require("SELLER");
    return page(
      q,
      """
      SELECT YEAR(v.delivered_at) yr,MONTH(v.delivered_at) mo,SUM(v.net_inr) revenue,SUM(v.quantity) units,COUNT(*) lines_sold
      FROM delivered_sale v JOIN product p ON v.product_id=p.id WHERE p.seller=? AND v.revoked=FALSE AND v.delivered_at<=CURRENT_TIMESTAMP(6)
      GROUP BY YEAR(v.delivered_at),MONTH(v.delivered_at) ORDER BY yr DESC,mo DESC
      """,
      List.of(bin(a.id())),
      (r, i) ->
        Map.of(
          "period",
          java.time.YearMonth.of(r.getInt(1), r.getInt(2)).toString(),
          "total",
          money(r.getBigDecimal(3)),
          "units",
          r.getLong(4),
          "lines",
          r.getLong(5)
        )
    );
  }

  @GetMapping("/products/{id}/reviews")
  Page reviews(@PathVariable UUID id, @RequestParam Map<String, String> q) {
    access.actor().require("CITIZEN");
    return reviewsPage(q, id);
  }

  @GetMapping("/reviews")
  Page pending(@RequestParam Map<String, String> q) {
    access.actor().require("market.moderate");
    return reviewsPage(q, null);
  }

  private Page reviewsPage(Map<String, String> q, UUID id) {
    keys(q);
    return page(
      q,
      "SELECT r.*,p.title FROM product_review r JOIN delivered_sale v ON v.id=r.order_line_id JOIN product p ON p.id=v.product_id WHERE v.revoked=FALSE AND " +
        (id == null ? "r.state='PENDING'" : "r.state='APPROVE' AND p.archived=FALSE AND p.id=?") +
        " ORDER BY r.id",
      id == null ? List.of() : List.of(bin(id)),
      (r, i) ->
        Map.of(
          "reviewId",
          uuid(r.getBytes("id")),
          "title",
          r.getString("title"),
          "rating",
          r.getInt("rating"),
          "comment",
          r.getString("comment")
        )
    );
  }
}
