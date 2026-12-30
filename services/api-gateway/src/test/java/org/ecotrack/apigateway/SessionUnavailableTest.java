package org.ecotrack.apigateway;

import static org.junit.jupiter.api.Assertions.*;

import io.lettuce.core.RedisCommandTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

class SessionUnavailableTest {
  final SessionUnavailable handler = new SessionUnavailable();

  @Test
  void sessionFailuresDoNotExposePrivateData() {
    for (var cause : java.util.List.of(
        new RedisCommandTimeoutException("private"),
        new RedisConnectionFailureException("private"))) {
      var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/commerce/wishlist"));
      handler.handle(exchange, new RuntimeException(cause)).block();
      var response = exchange.getResponse();
      assertEquals(503, response.getStatusCode().value());
      assertEquals("no-store", response.getHeaders().getCacheControl());
      assertTrue(response.getCookies().isEmpty());
      var body = response.getBodyAsString().block();
      assertTrue(body.contains("SESSION_UNAVAILABLE"));
      assertTrue(body.contains(response.getHeaders().getFirst("X-Correlation-ID")));
      assertFalse(body.contains("private"));
    }
  }

  @Test
  void unrelatedTimeoutStillPropagates() {
    var exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/"));
    var other = new IllegalStateException("unrelated");
    assertSame(other, assertThrows(IllegalStateException.class, () -> handler.handle(exchange, other).block()));
  }
}
