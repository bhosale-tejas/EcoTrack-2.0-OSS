package org.ecotrack.commerce;

import static org.ecotrack.commerce.Store.*;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/commerce")
@Transactional
class Market {

  final Store store;
  final JdbcTemplate db;
  final Access access;

  @Value("${market.reviews-enabled}")
  boolean reviewsEnabled;

  Market(Store store, Access access) {
    this.store = store;
    db = store.db;
    this.access = access;
  }

  Access.Actor require(String role) {
    var a = access.actor();
    a.require(role);
    return a;
  }

  record Category(@NotBlank @Size(max = 191) String name) {}

  record Product(
    @NotBlank @Size(max = 191) String title,
    @Size(max = 4000) String description,
    UUID categoryId,
    @NotNull @Pattern(regexp = "[0-9]{1,17}\\.[0-9]{2}") String price,
    @NotNull @PositiveOrZero Integer stock,
    @PositiveOrZero Integer threshold,
    @Size(max = 8) List<@NotNull UUID> imageIds,
    @Positive Long version
  ) {}

  record Offer(
    @NotNull UUID productId,
    @NotNull @Pattern(regexp = "[0-9]{1,17}\\.[0-9]{2}") String discount,
    @NotNull Instant starts,
    @NotNull Instant ends
  ) {}

  record Quantity(@NotNull @Positive Integer quantity) {}

  record Review(
    @NotNull UUID orderLineId,
    @Min(1) @Max(5) int rating,
    @NotBlank @Size(max = 2000) String comment
  ) {}

  record Decision(
    @NotNull @Pattern(regexp = "APPROVE|REJECT") String decision,
    @NotBlank @Size(max = 191) String reason
  ) {}

  int count(String sql, Object... args) {
    return db.queryForObject(sql, Integer.class, args);
  }

  void category(UUID seller, UUID id) {
    visible(
      count(
        "SELECT COUNT(*) FROM category WHERE seller=? AND id=? AND archived=FALSE",
        bin(seller),
        bin(id)
      ) == 1
    );
  }

  Map<String, Object> owned(UUID seller, UUID id) {
    var rows = db.queryForList(
      "SELECT * FROM product WHERE id=? AND seller=? AND archived=FALSE FOR UPDATE",
      bin(id),
      bin(seller)
    );
    visible(!rows.isEmpty());
    return rows.getFirst();
  }

  Map<String, ?> receipt(Access.Actor a, String action, String key, UUID id) {
    store.audit(a.id(), action, id, null);
    return Map.of(key, id);
  }

  @PostMapping("/categories")
  Map<String, ?> addCategory(@Valid @RequestBody Category f) {
    var a = require("SELLER");
    return store.once(a, f, () -> {
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO category(id,seller,label) VALUES(?,?,?)",
        bin(id),
        bin(a.id()),
        f.name.strip()
      );
      return receipt(a, "category.create", "categoryId", id);
    });
  }

  @PatchMapping("/categories/{id}")
  Map<String, ?> rename(@PathVariable UUID id, @Valid @RequestBody Category f) {
    var a = require("SELLER");
    return store.once(a, f, () -> {
      category(a.id(), id);
      db.update("UPDATE category SET label=? WHERE id=?", f.name.strip(), bin(id));
      return receipt(a, "category.rename", "categoryId", id);
    });
  }

  @DeleteMapping("/categories/{id}")
  Map<String, ?> removeCategory(@PathVariable UUID id) {
    var a = require("SELLER");
    return store.once(a, id, () -> {
      category(a.id(), id);
      state(count("SELECT COUNT(*) FROM product WHERE category_id=? AND archived=FALSE", bin(id)) == 0);
      db.update("UPDATE category SET archived=TRUE WHERE id=?", bin(id));
      return receipt(a, "category.archive", "categoryId", id);
    });
  }

  @PostMapping("/products")
  Map<String, ?> create(@Valid @RequestBody Product f) {
    check(f.categoryId != null && f.imageIds != null && f.version == null);
    return save(null, f);
  }

  @PatchMapping("/products/{id}")
  Map<String, ?> edit(@PathVariable UUID id, @Valid @RequestBody Product f) {
    return save(id, f);
  }

  private Map<String, ?> save(UUID existing, Product f) {
    var a = require("SELLER");
    return store.once(a, f, () -> {
      var id = existing == null ? UUID.randomUUID() : existing;
      var price = new BigDecimal(f.price);
      if (f.categoryId != null) category(a.id(), f.categoryId);
      if (existing == null) {
        db.update(
          "INSERT INTO product(id,seller,category_id,title,description,price,stock,threshold) VALUES(?,?,?,?,?,?,?,?)",
          bin(id),
          bin(a.id()),
          bin(f.categoryId),
          f.title.strip(),
          Objects.requireNonNullElse(f.description, ""),
          price,
          f.stock,
          Objects.requireNonNullElse(f.threshold, 5)
        );
      } else {
        var row = owned(a.id(), id);
        state(f.version == null || f.version.equals(((Number) row.get("version")).longValue()));
        state(f.stock >= ((Number) row.get("reserved")).intValue());
        state(
          count(
            "SELECT COUNT(*) FROM offer WHERE product_id=? AND cancelled=FALSE AND ends>CURRENT_TIMESTAMP(6) AND discount>?",
            bin(id),
            price
          ) == 0
        );
        db.update(
          "UPDATE product SET category_id=?,title=?,description=?,price=?,stock=?,threshold=?,version=version+1 WHERE id=?",
          f.categoryId == null ? row.get("category_id") : bin(f.categoryId),
          f.title.strip(),
          f.description == null ? row.get("description") : f.description,
          price,
          f.stock,
          f.threshold == null ? row.get("threshold") : f.threshold,
          bin(id)
        );
      }
      if (f.imageIds != null) {
        check(new HashSet<>(f.imageIds).size() == f.imageIds.size());
        db.update("UPDATE product_image SET product_id=NULL,position_no=NULL WHERE product_id=?", bin(id));
        int i = 0;
        for (UUID image : f.imageIds)
          visible(
            db.update(
              "UPDATE product_image SET product_id=?,position_no=? WHERE id=? AND seller=? AND product_id IS NULL",
              bin(id),
              i++,
              bin(image),
              bin(a.id())
            ) == 1
          );
      }
      return receipt(a, existing == null ? "product.create" : "product.update", "productId", id);
    });
  }

  @DeleteMapping("/products/{id}")
  Map<String, ?> archive(@PathVariable UUID id) {
    var a = require("SELLER");
    return store.once(a, id, () -> {
      owned(a.id(), id);
      state(count("SELECT COUNT(*) FROM product WHERE id=? AND reserved=0", bin(id)) == 1);
      db.update("UPDATE product SET archived=TRUE,version=version+1 WHERE id=?", bin(id));
      return receipt(a, "product.archive", "productId", id);
    });
  }

  @PostMapping("/offers")
  Map<String, ?> offer(@Valid @RequestBody Offer f) {
    var a = require("SELLER");
    return store.once(a, f, () -> {
      var row = owned(a.id(), f.productId);
      var discount = new BigDecimal(f.discount);
      check(
        discount.signum() > 0 &&
          discount.compareTo((BigDecimal) row.get("price")) <= 0 &&
          f.starts.isBefore(f.ends) &&
          f.ends.isAfter(Instant.now())
      );
      state(
        count(
          "SELECT COUNT(*) FROM offer WHERE product_id=? AND cancelled=FALSE AND starts<? AND ends>?",
          bin(f.productId),
          ts(f.ends),
          ts(f.starts)
        ) == 0
      );
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO offer(id,product_id,discount,starts,ends) VALUES(?,?,?,?,?)",
        bin(id),
        bin(f.productId),
        discount,
        ts(f.starts),
        ts(f.ends)
      );
      return receipt(a, "offer.create", "offerId", id);
    });
  }

  @DeleteMapping("/offers/{id}")
  Map<String, ?> revoke(@PathVariable UUID id) {
    var a = require("SELLER");
    return store.once(a, id, () -> {
      visible(
        db.update(
          "UPDATE offer SET cancelled=TRUE WHERE id=? AND cancelled=FALSE AND product_id IN (SELECT id FROM product WHERE seller=?)",
          bin(id),
          bin(a.id())
        ) == 1
      );
      return receipt(a, "offer.cancel", "offerId", id);
    });
  }

  @PutMapping("/cart/{id}")
  Map<String, ?> cart(@PathVariable UUID id, @Valid @RequestBody Quantity f) {
    return basket(id, "CART", f.quantity);
  }

  @DeleteMapping("/cart/{id}")
  Map<String, ?> remove(@PathVariable UUID id) {
    return basket(id, "CART", 0);
  }

  @PutMapping("/wishlist/{id}")
  Map<String, ?> wish(@PathVariable UUID id) {
    return basket(id, "WISH", 1);
  }

  @DeleteMapping("/wishlist/{id}")
  Map<String, ?> unWish(@PathVariable UUID id) {
    return basket(id, "WISH", 0);
  }

  private Map<String, ?> basket(UUID id, String kind, int quantity) {
    var a = require("CITIZEN");
    return store.once(a, quantity, () -> {
      db.update(
        "DELETE FROM basket_item WHERE product_id=? AND buyer=? AND kind=?",
        bin(id),
        bin(a.id()),
        kind
      );
      if (quantity > 0) {
        var available = db.queryForList(
          "SELECT stock-reserved FROM product WHERE id=? AND archived=FALSE FOR UPDATE",
          Integer.class,
          bin(id)
        );
        visible(!available.isEmpty());
        state(!kind.equals("CART") || quantity <= available.getFirst());
        db.update("INSERT INTO basket_item VALUES(?,?,?,?)", bin(a.id()), kind, bin(id), quantity);
      }
      return receipt(a, kind + ".quantity." + quantity, "productId", id);
    });
  }

  @PostMapping("/products/{id}/reviews")
  Map<String, ?> review(@PathVariable UUID id, @Valid @RequestBody Review f) {
    var a = require("CITIZEN");
    return store.once(a, f, () -> {
      state(reviewsEnabled);
      visible(
        count(
          """
          SELECT COUNT(*) FROM delivered_sale v JOIN product p ON p.id=v.product_id
          WHERE v.id=? AND v.product_id=? AND v.buyer=? AND p.seller<>? AND v.revoked=FALSE AND v.delivered_at<=CURRENT_TIMESTAMP(6)
          """,
          bin(f.orderLineId),
          bin(id),
          bin(a.id()),
          bin(a.id())
        ) == 1
      );
      UUID review = UUID.randomUUID();
      db.update(
        "INSERT INTO product_review VALUES(?,?,?,?,?,'PENDING')",
        bin(review),
        bin(f.orderLineId),
        bin(a.id()),
        f.rating,
        f.comment.strip()
      );
      return receipt(a, "review.submit", "reviewId", review);
    });
  }

  @PatchMapping("/reviews/{id}")
  Map<String, ?> moderate(@PathVariable UUID id, @Valid @RequestBody Decision f) {
    var a = require("market.moderate");
    return store.once(a, f, () -> {
      visible(
        db.update(
          """
          UPDATE product_review SET state=? WHERE id=? AND buyer<>? AND order_line_id IN
          (SELECT v.id FROM delivered_sale v JOIN product p ON p.id=v.product_id WHERE p.seller<>? AND v.revoked=FALSE)
          """,
          f.decision,
          bin(id),
          bin(a.id()),
          bin(a.id())
        ) == 1
      );
      store.audit(a.id(), "review." + f.decision, id, f.reason);
      return Map.of("reviewId", id);
    });
  }
}
