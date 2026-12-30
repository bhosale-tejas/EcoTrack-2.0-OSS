package org.ecotrack.apigateway;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

class EdgePolicyTest {

  @Test
  void failClosed() {
    var env = new MockEnvironment();
    env.setActiveProfiles("production", "local");
    assertThrows(IllegalStateException.class, () ->
      new EdgePolicy(null, env, "https://example.invalid", 5)
    );
    env.setActiveProfiles("test");
    for (int status : new int[] { 403, 429, 503 }) {
      var edge = new EdgePolicy(null, env, "https://example.invalid", 5) {
        @Override
        Mono<Long> count(String peer) {
          return status == 503
            ? Mono.error(new RuntimeException("private"))
            : Mono.just(6L);
        }
      };
      var e = MockServerWebExchange.from(
        MockServerHttpRequest.post("/api/v1/identity/session/role").header(
          "Origin",
          status == 403 ? "https://other.invalid" : "https://example.invalid"
        )
      );
      edge
        .filter(e, x -> {
          throw new AssertionError();
        })
        .block();
      assertEquals(status, e.getResponse().getStatusCode().value());
      assertFalse(
        e.getResponse().getBodyAsString().block().contains("private")
      );
      assertEquals("no-store", e.getResponse().getHeaders().getCacheControl());
    }
  }
}
