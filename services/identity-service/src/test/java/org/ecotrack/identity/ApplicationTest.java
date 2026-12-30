package org.ecotrack.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.web.authentication.WebAuthenticationDetails;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApplicationTest {

  @Value("${local.server.port}")
  int port;

  @Value("${local.management.port}")
  int management;

  private HttpResponse<String> get(int target, String path) throws Exception {
    var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + target + path)).build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void healthIsIsolated() throws Exception {
    assertEquals(404, get(port, "/actuator/health").statusCode());
    assertEquals(404, get(management, "/actuator/env").statusCode());
    assertTrue(get(management, "/actuator/health").body().contains("UP"));
  }

  @org.springframework.beans.factory.annotation.Autowired
  Credentials credentials;

  @org.springframework.beans.factory.annotation.Autowired
  Accounts store;

  @Test
  @org.springframework.transaction.annotation.Transactional
  void expiredChallengesCannotBeConsumed() {
    var token = java.util.UUID.randomUUID().toString();
    for (String kind : java.util.List.of("VERIFY", "RESET", "WORKER")) {
      store.db.update(
        "INSERT INTO challenge VALUES(?,NULL,?,?,?,?,NULL)",
        Accounts.bin(java.util.UUID.randomUUID()),
        "expired@example.test",
        kind,
        Accounts.hash(kind + token),
        java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1))
      );
      assertThrows(IllegalArgumentException.class, () -> credentials.consume(kind + token, kind));
    }
  }

  @org.springframework.beans.factory.annotation.Autowired
  Security security;

  @Test
  @org.springframework.transaction.annotation.Transactional
  void throttleIsBoundedAndDoesNotExtendDuringBackoff() {
    var request = new MockHttpServletRequest();
    var old = RequestContextHolder.getRequestAttributes();
    var auth = UsernamePasswordAuthenticationToken.unauthenticated("throttle@example.test", "synthetic");
    auth.setDetails(new WebAuthenticationDetails(request));
    var event = new AuthenticationFailureBadCredentialsEvent(auth, new BadCredentialsException("test"));
    String key = Accounts.hash(request.getRemoteAddr() + "|throttle@example.test");
    try {
      RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
      for (int i = 0; i < 5; i++) security.failure(event);
      String query = "SELECT retry_at FROM login_delay WHERE bucket=?";
      var deadline = store.db.queryForObject(query, java.sql.Timestamp.class, key);
      assertTrue(deadline.toInstant().isAfter(java.time.Instant.now()));
      security.failure(event);
      assertEquals(deadline,store.db.queryForObject(query,java.sql.Timestamp.class,key));
      store.db.update("UPDATE login_delay SET retry_at=? WHERE bucket=?",
        java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1)),key);
      security.failure(event);
      assertTrue(store.db.queryForObject(query,java.sql.Timestamp.class,key)
        .toInstant().isAfter(java.time.Instant.now().plusSeconds(1)));
    } finally {
      RequestContextHolder.setRequestAttributes(old);
    }
  }

  @Test
  void anonymousMediaReadIsDenied() throws Exception {
    var response=get(port, "/api/v1/identity/seller-applications/00000000-0000-0000-0000-000000000001/document");
    assertTrue(response.statusCode()==401 || response.statusCode()==403, "status="+response.statusCode());
  }
}
