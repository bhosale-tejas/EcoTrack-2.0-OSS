package org.ecotrack.commerce;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class OrdersTest {

  @Test
  void roundingAndPaise() {
    assertEquals(new BigDecimal("0.51"), OrderBook.fee(new BigDecimal("10.10"), new BigDecimal("0.05")));
    assertEquals(1010L, RazorpayAdapter.paise(new BigDecimal("10.10")));
    assertThrows(ArithmeticException.class, () -> RazorpayAdapter.paise(new BigDecimal("0.001")));
  }

  @Test
  void keysMustBeIndependent() {
    assertThrows(IllegalStateException.class, () -> new RazorpayAdapter(null, "same", "same"));
  }

  @Test
  void verifyRawBytesAndRejectTampering() {
    var gateway = new RazorpayAdapter(null, "checkout", "key");
    var payload = "The quick brown fox jumps over the lazy dog".getBytes(StandardCharsets.UTF_8);
    String tag = "f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8";
    assertTrue(gateway.webhook(payload, tag));
    payload[0] = 0;
    assertFalse(gateway.webhook(payload, tag));
    assertFalse(gateway.verify("order_mock_1", "pay_mock_1", tag));
    assertFalse(gateway.verify("order_mock_1", "pay_mock_1", "bad"));
  }
}
