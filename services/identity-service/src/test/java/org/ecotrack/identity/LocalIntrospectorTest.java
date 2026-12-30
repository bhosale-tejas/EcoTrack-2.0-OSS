package org.ecotrack.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;

class LocalIntrospectorTest {
  final Grants grants;
  final RegisteredClient client = RegisteredClient.withId("fixture")
    .clientId("fixture").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
    .redirectUri("http://localhost/callback").scope("identity").build();
  final LocalIntrospector reader;

  LocalIntrospectorTest() {
    grants=GrantFixture.create(client); reader=new LocalIntrospector(grants,new InMemoryRegisteredClientRepository(client));
    grants.lifetime = Duration.ofHours(1);
  }

  OAuth2Authorization grant(String value, String scope, int seconds) {
    Instant now = Instant.now();
    return OAuth2Authorization.withRegisteredClient(client)
      .principalName("synthetic@example.test")
      .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
      .authorizedScopes(Set.of("identity"))
      .accessToken(new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, value,
        now.minusSeconds(120), now.plusSeconds(seconds), Set.of(scope)))
      .refreshToken(new OAuth2RefreshToken("refresh-" + value, now)).build();
  }

  @Test
  void noPositiveCacheAfterRevocation() {
    grants.save(grant("valid", "identity", 60));
    var who = reader.introspect("valid");
    assertEquals("synthetic@example.test", who.getName());
    assertEquals(Set.of("SCOPE_identity"), who.getAuthorities().stream()
      .map(a -> a.getAuthority()).collect(java.util.stream.Collectors.toSet()));
    grants.revoke(who.getName());
    assertThrows(BadOpaqueTokenException.class, () -> reader.introspect("valid"));
  }

  @Test
  void rejectsExpiredUnknownAndRefreshValues() {
    grants.save(grant("expired", "identity", -90));
    for (String token : Set.of("invalid", "expired", "refresh-expired")) {
      assertThrows(BadOpaqueTokenException.class, () -> reader.introspect(token));
    }
  }

  @Test
  void rejectsUnapprovedScopeAndMissingClient() {
    grants.save(grant("wrong", "identity.reward", 60));
    assertThrows(BadOpaqueTokenException.class, () -> reader.introspect("wrong"));
    grants.save(grant("missing", "identity", 60));
    var removed = new LocalIntrospector(grants,
      new InMemoryRegisteredClientRepository(RegisteredClient.from(client).id("other").build()));
    assertThrows(BadOpaqueTokenException.class, () -> removed.introspect("missing"));
  }
}
