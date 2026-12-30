package org.ecotrack.commerce;

import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(name = "orders.mode", havingValue = "test")
final class RazorpayTestAdapter implements Gateway {

  interface Transport {
    byte[] send(HttpRequest request) throws Exception;
  }

  private static Transport https() {
    var client = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(3))
      .followRedirects(HttpClient.Redirect.NEVER)
      .build();
    return request -> {
      var result = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
      require(result.statusCode() >= 200 && result.statusCode() < 300);
      return result.body();
    };
  }

  private final Transport transport;
  private final JsonMapper json;
  private final String authorization;
  private final String secret, webhookSecret;
  final String keyId;

  @Autowired
  RazorpayTestAdapter(
    JsonMapper json,
    @Value("${RAZORPAY_TEST_KEY_ID}") String key,
    @Value("${RAZORPAY_TEST_KEY_SECRET}") String secret,
    @Value("${RAZORPAY_TEST_WEBHOOK_SECRET}") String webhook
  ) {
    this(json, key, secret, webhook, https());
  }

  RazorpayTestAdapter(JsonMapper json, String key, String secret, String webhook, Transport transport) {
    if (
      !key.matches("rzp_test_[A-Za-z0-9]+") ||
      secret.isBlank() ||
      webhook.isBlank() ||
      secret.equals(webhook) ||
      key.equals(secret) ||
      key.equals(webhook)
    ) throw new IllegalStateException("Separate Test Mode credentials required");
    this.keyId = key;
    this.transport = transport;
    this.json = json;
    authorization =
      "Basic " + Base64.getEncoder().encodeToString((key + ":" + secret).getBytes(StandardCharsets.UTF_8));
    this.secret = secret;
    this.webhookSecret = webhook;
  }

  public boolean verify(String order, String payment, String signature) {
    return (
      order.matches("order_[A-Za-z0-9]+") &&
      payment.matches("pay_[A-Za-z0-9]+") &&
      RazorpayAdapter.matches(
        RazorpayAdapter.mac((order + "|" + payment).getBytes(StandardCharsets.UTF_8), secret),
        signature
      )
    );
  }

  public boolean webhook(byte[] raw, String signature) {
    return RazorpayAdapter.matches(RazorpayAdapter.mac(raw, webhookSecret), signature);
  }

  static ResponseStatusException uncertain() {
    return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
  }

  private static void require(boolean valid) {
    if (!valid) throw uncertain();
  }

  private JsonNode call(String path, Map<String, ?> body) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException(
      "Provider request inside transaction"
    );
    try {
      var builder = HttpRequest.newBuilder(URI.create("https://api.razorpay.com/v1/" + path))
        .timeout(Duration.ofSeconds(6))
        .header("Authorization", authorization);
      if (body != null) builder
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)));
      var bytes = transport.send(builder.build());
      require(bytes.length <= 1048576);
      var value = json.readTree(bytes);
      require(value != null && value.isObject());
      return value;
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw uncertain();
    } catch (Exception ex) {
      throw uncertain();
    }
  }

  private static String field(JsonNode value, String name) {
    var node = value.path(name);
    require(node.isString());
    return node.asString();
  }

  private static void money(JsonNode item, long amount) {
    require(
      amount > 0 &&
        item.path("amount").isIntegralNumber() &&
        item.path("amount").canConvertToLong() &&
        item.path("amount").asLong() == amount &&
        "INR".equals(field(item, "currency"))
    );
  }

  private JsonNode items(String path) {
    var result = call(path, null);
    var list = result.path("items");
    require(
      list.isArray() &&
        result.path("count").isIntegralNumber() &&
        result.path("count").asInt() == list.size() &&
        list.size() < 100
    );
    return list;
  }

  // Only the transaction that inserted the intent may POST. Recover by receipt on every replay.
  private JsonNode submit(String path, UUID receipt, long amount, boolean fresh, boolean order) {
    String key = receipt.toString();
    if (fresh) return call(
      path,
      order
        ? Map.of("receipt", key, "amount", amount, "currency", "INR")
        : Map.of("receipt", key, "amount", amount, "speed", "normal")
    );
    JsonNode match = null;
    for (var item : items(path + "?count=100" + (order ? "&receipt=" + key : ""))) {
      if (key.equals(item.path("receipt").asString(""))) {
        require(match == null);
        match = item;
      }
    }
    require(match != null);
    return match;
  }

  String order(UUID receipt, long amount, boolean fresh) {
    var result = submit("orders", receipt, amount, fresh, true);
    money(result, amount);
    var id = field(result, "id");
    require(
      id.matches("order_[A-Za-z0-9]{1,74}") &&
        receipt.toString().equals(field(result, "receipt")) &&
        Set.of("created", "attempted", "paid").contains(field(result, "status"))
    );
    return id;
  }

  public Charge fetch(String order) {
    require(order.matches("order_[A-Za-z0-9]{1,74}"));
    Charge captured = null;
    for (var item : items("orders/" + order + "/payments")) {
      require(order.equals(field(item, "order_id")));
      String status = field(item, "status");
      if (Set.of("created", "authorized", "failed").contains(status)) continue;
      require(
        captured == null &&
          Set.of("captured", "refunded").contains(status) &&
          item.path("captured").isBoolean() &&
          item.path("captured").asBoolean() &&
          field(item, "id").matches("pay_[A-Za-z0-9]{1,76}")
      );
      long amount = item.path("amount").asLong(-1);
      money(item, amount);
      captured = new Charge(order, field(item, "id"), amount, "INR", status);
    }
    require(captured != null);
    return captured;
  }

  String refund(String payment, UUID receipt, long amount, boolean fresh) {
    require(payment.matches("pay_[A-Za-z0-9]{1,76}"));
    var result = submit(
      "payments/" + payment + (fresh ? "/refund" : "/refunds"),
      receipt,
      amount,
      fresh,
      false
    );
    money(result, amount);
    String id = field(result, "id");
    require(
      receipt.toString().equals(field(result, "receipt")) &&
        payment.equals(field(result, "payment_id")) &&
        id.matches("rfnd_[A-Za-z0-9]{1,75}") &&
        "processed".equals(field(result, "status"))
    );
    return id;
  }
}
