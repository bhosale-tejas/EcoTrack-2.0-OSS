package org.ecotrack.commerce;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.*;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

class ActorFailureTest {
  @Test
  void identityOutageFailsClosedWithoutLeakingOrRetrying() {
    var request = new MockHttpServletRequest("GET", "/api/v1/commerce/wishlist");
    request.addHeader("Authorization", "Bearer synthetic-fixture");
    var env = new MockEnvironment();
    env.setActiveProfiles("test");
    var access = new Access(request, env);
    var builder = RestClient.builder().baseUrl("http://localhost:8081");
    var upstream = MockRestServiceServer.bindTo(builder).build();
    upstream.expect(org.springframework.test.web.client.match.MockRestRequestMatchers
        .requestTo("http://localhost:8081/api/internal/actor"))
        .andRespond(withServerError().body("private-upstream-detail"));
    ReflectionTestUtils.setField(access, "client", builder.build());
    var error = assertThrows(ResponseStatusException.class, () ->
        access.preHandle(request, new MockHttpServletResponse(), new Object()));
    assertNull(request.getAttribute("actor"));
    var result = new Errors().error(error);
    assertEquals(503, result.getStatusCode().value());
    assertTrue(result.getBody().toString().contains("COMMERCE_503"));
    assertFalse(result.getBody().toString().contains("private-upstream-detail"));
    upstream.verify();
  }
}
