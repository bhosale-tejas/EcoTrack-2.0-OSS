package org.ecotrack.commerce;

import static org.ecotrack.commerce.Store.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

interface Gateway {
  record Charge(String order, String payment, long amount, String currency, String status) {}

  Charge fetch(String order);
  boolean verify(String order, String payment, String signature);
  boolean webhook(byte[] raw, String signature);
}

// Razorpay protocol checks with a local, durable mock transport only.
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
  name = "orders.mode",
  havingValue = "mock",
  matchIfMissing = true
)
class RazorpayAdapter implements Gateway {

  private final JdbcTemplate db;
  private final String checkoutKey, webhookKey;

  RazorpayAdapter(
    JdbcTemplate db,
    @Value("${orders.mock-key}") String checkoutKey,
    @Value("${orders.webhook-key}") String webhookKey
  ) {
    if (
      checkoutKey.isBlank() || webhookKey.isBlank() || checkoutKey.equals(webhookKey)
    ) throw new IllegalStateException("Separate mock keys required");
    this.db = db;
    this.checkoutKey = checkoutKey;
    this.webhookKey = webhookKey;
  }

  static long paise(BigDecimal money) {
    return money.movePointRight(2).longValueExact();
  }

  static byte[] mac(byte[] raw, String secret) {
    try {
      var h = Mac.getInstance("HmacSHA256");
      h.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return h.doFinal(raw);
    } catch (java.security.GeneralSecurityException ex) {
      throw new IllegalStateException(ex);
    }
  }

  static boolean matches(byte[] expected, String signature) {
    return (
      signature != null &&
      signature.matches("[a-fA-F0-9]{64}") &&
      MessageDigest.isEqual(expected, HexFormat.of().parseHex(signature))
    );
  }

  private byte[] signed(String order, String payment) {
    return mac((order + "|" + payment).getBytes(StandardCharsets.UTF_8), checkoutKey);
  }

  public boolean verify(String order, String payment, String signature) {
    return matches(signed(order, payment), signature);
  }

  public boolean webhook(byte[] raw, String signature) {
    return matches(mac(raw, webhookKey), signature);
  }

  public String create(BigDecimal amount) {
    String id = "order_mock_" + UUID.randomUUID();
    db.update(
      "INSERT INTO mock_charge(gateway_order,paise,currency,state) VALUES(?,?,'INR','created')",
      id,
      paise(amount)
    );
    return id;
  }

  public Charge fetch(String id) {
    return db.queryForObject(
      "SELECT * FROM mock_charge WHERE gateway_order=?",
      (r, i) ->
        new Charge(
          r.getString("gateway_order"),
          r.getString("gateway_payment"),
          r.getLong("paise"),
          r.getString("currency"),
          r.getString("state")
        ),
      id
    );
  }

  void simulate(String order) {
    db.update(
      "UPDATE mock_charge SET gateway_payment=?,state='captured' WHERE gateway_order=? AND state='created'",
      "pay_mock_" + UUID.randomUUID(),
      order
    );
  }

  Map<String, String> callback(String order) {
    var c = fetch(order);
    state(c.payment() != null);
    return Map.of(
      "gatewayOrderId",
      order,
      "gatewayPaymentId",
      c.payment(),
      "signature",
      HexFormat.of().formatHex(signed(order, c.payment()))
    );
  }

  public String refund(String order, long paise) {
    state(
      paise > 0 &&
        db.update(
          "UPDATE mock_charge SET refunded=refunded+? WHERE gateway_order=? AND state='captured' AND paise-refunded>=?",
          paise,
          order,
          paise
        ) == 1
    );
    return "rfnd_mock_" + UUID.randomUUID();
  }
}
