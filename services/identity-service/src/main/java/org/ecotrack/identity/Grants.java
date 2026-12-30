package org.ecotrack.identity;

import static org.ecotrack.identity.Accounts.*;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.*;

@Component
class Grants implements OAuth2AuthorizationService {

  private static final String REV = "ecotrack.revision";
  final JdbcTemplate db;
  final JdbcOAuth2AuthorizationService delegate;
  private final TransactionTemplate tx;

  @Value("${iam.admin-idle:15m}")
  Duration adminIdle = Duration.ofMinutes(15);

  @Value("${iam.normal-idle:30m}")
  Duration idle = Duration.ofMinutes(30);

  @Value("${iam.maximum:8h}")
  Duration maximum = Duration.ofHours(8);

  @Value("${iam.refresh}")
  Duration lifetime = Duration.ofDays(7);

  Grants(
    JdbcTemplate db,
    RegisteredClientRepository clients,
    TransactionTemplate tx
  ) {
    this.db = db;
    this.delegate = new JdbcOAuth2AuthorizationService(db, clients);
    this.tx = tx;
  }

  // A lookup rehydrates only the exact credential supplied by the caller.
  private static String ref(String value) {
    return "sha256:" + hash(value);
  }

  private static String transform(String value, String presented) {
    if (presented != null) return ref(presented).equals(value)
      ? presented
      : value;
    return value.startsWith("sha256:") ? value : ref(value);
  }

  private static OAuth2Authorization map(
    OAuth2Authorization a,
    String presented,
    int revision
  ) {
    var builder = OAuth2Authorization.from(a).attribute(REV, revision);
    for (var type : List.of(
      OAuth2AuthorizationCode.class,
      OAuth2AccessToken.class,
      OAuth2RefreshToken.class,
      OidcIdToken.class
    )) {
      var item = a.getToken(type);
      if (item == null) continue;
      var token = item.getToken();
      String value = transform(token.getTokenValue(), presented);
      var start = token.getIssuedAt();
      var end = token.getExpiresAt();
      OAuth2Token mapped = switch (token) {
        case OAuth2AuthorizationCode code -> new OAuth2AuthorizationCode(
          value,
          start,
          end
        );
        case OAuth2AccessToken access -> new OAuth2AccessToken(
          access.getTokenType(),
          value,
          start,
          end,
          access.getScopes()
        );
        case OAuth2RefreshToken refresh -> new OAuth2RefreshToken(
          value,
          start,
          end
        );
        case OidcIdToken oidc -> new OidcIdToken(
          value,
          start,
          end,
          oidc.getClaims()
        );
        default -> throw deny();
      };
      builder.token(mapped, m -> m.putAll(item.getMetadata()));
    }
    return builder.build();
  }

  public void save(OAuth2Authorization a) {
    tx.executeWithoutResult(t -> {
      var now = Instant.now();
      String id = a.getId();
      Integer revision = a.getAttribute(REV);
      if (revision == null) {
        var expiry = now.plus(lifetime);
        if (
          AuthorizationGrantType.CLIENT_CREDENTIALS.equals(
            a.getAuthorizationGrantType()
          )
        ) expiry = a.getAccessToken().getToken().getExpiresAt();
        db.update(
          "INSERT INTO grant_family(id,subject_hash,started,deadline,touched,revision) VALUES(?,?,?,?,?,1)",
          id,
          hash(a.getPrincipalName()),
          Timestamp.from(now),
          Timestamp.from(expiry),
          Timestamp.from(now)
        );
        revision = 0;
      } else if (
        db.update(
          "UPDATE grant_family SET revision=revision+1 WHERE id=? AND revision=? AND revoked=false AND deadline>?",
          id,
          revision,
          Timestamp.from(now)
        ) != 1
      ) throw deny();
      if (a.getRefreshToken() != null && a.getRefreshToken().isInvalidated()) {
        retire(id);
        return;
      }
      var previous = db.queryForList(
        "SELECT refresh_token_value FROM oauth2_authorization WHERE id=? AND refresh_token_value IS NOT NULL",
        String.class,
        id
      );
      var masked = map(a, null, revision + 1);
      if (
        !previous.isEmpty() &&
        masked.getRefreshToken() != null &&
        !previous
          .getFirst()
          .equals(masked.getRefreshToken().getToken().getTokenValue())
      ) db.update(
        "INSERT INTO retired_refresh VALUES(?,?)",
        previous.getFirst().substring(7),
        id
      );
      delegate.save(masked);
    });
  }

  private void retire(String id) {
    db.update(
      "UPDATE grant_family SET revoked=true,selected=NULL,verified_at=NULL WHERE id=?",
      id
    );
    db.update("DELETE FROM oauth2_authorization WHERE id=?", id);
  }

  public void remove(OAuth2Authorization a) {
    tx.executeWithoutResult(t -> retire(a.getId()));
  }

  public OAuth2Authorization findById(String id) {
    var now = Instant.now();
    if (
      db.queryForObject(
        """
        SELECT COUNT(*) FROM grant_family f JOIN oauth2_authorization a ON a.id=f.id
        WHERE f.id=? AND f.revoked=false AND f.deadline>? AND
        (a.authorization_grant_type='client_credentials' OR
        (f.started>? AND f.touched>CASE WHEN f.selected='ADMIN' THEN ? ELSE ? END))
        """,
        Integer.class,
        id,
        Timestamp.from(now),
        Timestamp.from(now.minus(maximum)),
        Timestamp.from(now.minus(adminIdle)),
        Timestamp.from(now.minus(idle))
      ) != 1
    ) return null;
    return delegate.findById(id);
  }

  public OAuth2Authorization findByToken(String value, OAuth2TokenType type) {
    if (value == null || value.startsWith("sha256:")) return null;
    if (type == null || OAuth2TokenType.REFRESH_TOKEN.equals(type)) {
      var old = db.queryForList(
        "SELECT family FROM retired_refresh WHERE digest=?",
        String.class,
        hash(value)
      );
      if (!old.isEmpty()) {
        tx.executeWithoutResult(t -> retire(old.getFirst()));
        return null;
      }
    }
    var stored = delegate.findByToken(ref(value), type);
    if (stored == null) return null;
    var a = findById(stored.getId());
    if (a == null || a.getToken(ref(value)) == null) return null;
    if (
      OAuth2TokenType.ACCESS_TOKEN.equals(type) &&
      a.getAccessToken().isInvalidated()
    ) return null;
    return map(a, value, a.getAttribute(REV));
  }

  String session(String token) {
    var grant = findByToken(token, OAuth2TokenType.ACCESS_TOKEN);
    if (grant == null || !grant.getAccessToken().isActive()) throw deny();
    var id = grant.getId();
    var now = Instant.now();
    if (
      db.update(
        """
        UPDATE grant_family SET touched=? WHERE id=? AND revision=? AND revoked=false AND started>? AND deadline>?
        AND touched>CASE WHEN selected='ADMIN' THEN ? ELSE ? END
        """,
        Timestamp.from(now),
        id,
        (Integer) grant.getAttribute(REV),
        Timestamp.from(now.minus(maximum)),
        Timestamp.from(now),
        Timestamp.from(now.minus(adminIdle)),
        Timestamp.from(now.minus(idle))
      ) != 1
    ) {
      throw deny();
    }
    return id;
  }

  String role(String id, List<String> granted) {
    var rows = db.queryForList(
      "SELECT COALESCE(selected,?) FROM grant_family WHERE id=? AND revoked=false AND (selected IS NULL OR selected<>'ADMIN' OR verified_at IS NOT NULL)",
      String.class,
      granted
        .stream()
        .filter(r -> !r.equals("ADMIN"))
        .findFirst()
        .orElseThrow(Accounts::deny),
      id
    );
    if (rows.isEmpty() || !granted.contains(rows.getFirst())) throw deny();
    return rows.getFirst();
  }

  void select(String id, String role) {
    if ("ADMIN".equals(role)) throw deny();
    switchTo(id, role, null);
  }

  void elevate(String id) {
    switchTo(id, "ADMIN", Timestamp.from(Instant.now()));
  }

  private void switchTo(String id, String role, Timestamp verified) {
    if (
      db.update(
        "UPDATE grant_family SET selected=?,verified_at=? WHERE id=? AND revoked=false",
        role,
        verified,
        id
      ) != 1
    ) throw deny();
  }

  void revoke(String email) {
    tx.executeWithoutResult(t ->
      db
        .queryForList(
          "SELECT id FROM grant_family WHERE subject_hash=? AND revoked=false ORDER BY id FOR UPDATE",
          String.class,
          hash(email)
        )
        .forEach(this::retire)
    );
  }

  @org.springframework.scheduling.annotation.Scheduled(
    fixedDelay = 3600000,
    initialDelay = 60000
  )
  void purge() {
    var now = Timestamp.from(Instant.now());
    tx.executeWithoutResult(t -> {
      for (String id : db.queryForList(
        "SELECT id FROM grant_family WHERE deadline<? LIMIT 250 FOR UPDATE",
        String.class,
        now
      )) {
        retire(id);
        db.update("DELETE FROM grant_family WHERE id=?", id);
      }
      db.update("DELETE FROM auth_budget WHERE expires<?", now);
      db.update(
        "DELETE FROM login_delay WHERE retry_at<?",
        Timestamp.from(Instant.now().minusSeconds(900))
      );
      db.update("DELETE FROM challenge WHERE expires<?", now);
      db.update(
        "DELETE FROM mfa_factor WHERE confirmed=false AND enrolled<?",
        Timestamp.from(Instant.now().minusSeconds(600))
      );
    });
  }
}
