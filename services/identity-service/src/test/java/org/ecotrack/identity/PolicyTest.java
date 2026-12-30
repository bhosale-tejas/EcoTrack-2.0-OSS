package org.ecotrack.identity;

import static org.junit.jupiter.api.Assertions.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

class PolicyTest {

  @Test
  void passwordPolicy() {
    var encoder = new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
    var rules = new Credentials(null, encoder) {
      @Override int requiredMinimum() { return minimum; }
    };
    rules.minimum = 15;
    rules.blocklist = "";
    assertThrows(IllegalArgumentException.class, () -> rules.encode("short"));
    assertThrows(IllegalArgumentException.class, () -> rules.encode("Password123456789"));
    assertThrows(IllegalArgumentException.class, () -> rules.encode("ＥｃｏＴｒａｃｋ!202612345"));
    var longSecret = "thirty calm birds passed over the river and landed on the far bank";
    var encoded = rules.encode(longSecret);
    assertTrue(encoded.startsWith("$argon2id$v=19$m=19456,t=2,p=1$"));
    assertTrue(encoder.matches(longSecret, encoded));
  }

  @Test
  void malformedMedia() {
    assertThrows(IllegalArgumentException.class, () -> Documents.inspect("%PDF-broken".getBytes()));
    assertThrows(IllegalArgumentException.class, () -> Documents.inspect("not png data".getBytes()));
  }

  @Test
  void reusedRefreshRevokesCurrentFamily() {
    var client = RegisteredClient.withId("test")
      .clientId("test")
      .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
      .redirectUri("https://localhost/callback")
      .build();
    var grants = GrantFixture.create(client);
    grants.lifetime = Duration.ofDays(7);
    var now = Instant.now();
    var auth = OAuth2Authorization.withRegisteredClient(client)
      .principalName("fixture")
      .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
      .refreshToken(new OAuth2RefreshToken("first", now, now.plusSeconds(600)))
      .build();
    grants.save(auth);
    grants.save(
      OAuth2Authorization.from(grants.findById(auth.getId()))
        .refreshToken(new OAuth2RefreshToken("second", now, now.plusSeconds(600)))
        .build()
    );
    assertNotNull(grants.findByToken("second", OAuth2TokenType.REFRESH_TOKEN));
    assertNull(grants.findByToken("first", OAuth2TokenType.REFRESH_TOKEN));
    assertNull(grants.findByToken("second", OAuth2TokenType.REFRESH_TOKEN));
  }

  @Test
  void expiredAdminAndAbsoluteSessionFailClosed() {
    for (boolean admin : List.of(true, false)) {
      var client = RegisteredClient.withId("test")
        .clientId("test")
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("https://localhost/callback")
        .build();
      var grants = GrantFixture.create(client);
      grants.lifetime = Duration.ofDays(7);
      grants.maximum = admin ? Duration.ofHours(8) : Duration.ZERO;
      grants.idle = Duration.ofMinutes(30);
      grants.adminIdle = Duration.ofSeconds(-1);
      var now = Instant.now();
      var auth = OAuth2Authorization.withRegisteredClient(client)
        .principalName("fixture")
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .accessToken(
          new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "access", now, now.plusSeconds(60))
        )
        .build();
      grants.save(auth);
      if (admin) grants.elevate(auth.getId());
      assertThrows(org.springframework.web.server.ResponseStatusException.class, () ->
        grants.session("access")
      );
      assertNull(grants.findById(auth.getId()));
    }
  }
}
