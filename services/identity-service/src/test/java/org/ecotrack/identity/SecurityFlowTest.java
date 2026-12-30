package org.ecotrack.identity;

import static org.ecotrack.identity.Accounts.*;
import static org.junit.jupiter.api.Assertions.*;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SecurityFlowTest {

  @Value("${local.server.port}")
  int port;

  @Value("${BFF_SECRET}")
  String clientSecret;

  @Autowired
  Accounts accounts;

  @Autowired
  Credentials credentials;

  @Autowired
  Grants grants;

  @Autowired
  RegisteredClientRepository clients;

  @Autowired
  TransactionTemplate tx;

  @Autowired
  Budgets budgets;

  final HttpClient http = HttpClient.newHttpClient();
  String cookie = "";

  String url(String path) {
    return "http://localhost:" + port + path;
  }

  String encode(String data) {
    return URLEncoder.encode(data, StandardCharsets.UTF_8);
  }

  HttpResponse<String> send(
    String path,
    String body,
    String token
  ) throws Exception {
    var b = HttpRequest.newBuilder(URI.create(url(path))).timeout(
      Duration.ofSeconds(15)
    );
    if (body != null) b.POST(HttpRequest.BodyPublishers.ofString(body)).header(
      "Content-Type",
      token != null ? "application/json" : "application/x-www-form-urlencoded"
    );
    if (token != null) b.header("Authorization", "Bearer " + token);
    else if (path.startsWith("/oauth2/token")) b.header(
      "Authorization",
      "Basic " +
        Base64.getEncoder().encodeToString(("eco:" + clientSecret).getBytes())
    );
    else {
      b.header("Accept", "text/html");
      if (!cookie.isEmpty()) b.header("Cookie", cookie);
    }
    var res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    for (var h : res.headers().allValues("set-cookie"))
      if (h.startsWith("IAM=")) cookie = h.split(";")[0];
    return res;
  }

  String match(String value, String regex) {
    var m = Pattern.compile(regex).matcher(value);
    assertTrue(m.find());
    return m.group(1);
  }

  @Test
  void flow() throws Exception {
    var user = UUID.randomUUID();
    var email = user + "@example.test";
    String password = "orchard river bronze violet";
    accounts.db.update(
      "INSERT INTO account(id,email,password_hash,display_name,verified) VALUES(?,?,?,?,CURRENT_TIMESTAMP)",
      bin(user),
      email,
      credentials.encode(password),
      "Synthetic"
    );
    for (String role : List.of("ADMIN", "CITIZEN"))
      accounts.db.update(
        "INSERT INTO role_grant VALUES(?,?,?,?)",
        bin(UUID.randomUUID()),
        bin(user),
        role,
        bin(user)
      );
    String verifier = UUID.randomUUID().toString() + UUID.randomUUID();
    String challenge = Base64.getUrlEncoder()
      .withoutPadding()
      .encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(
          verifier.getBytes()
        )
      );
    String callback = encode("http://localhost:5173/login/oauth2/code/eco");
    var initial = send(
      "/oauth2/authorize?response_type=code&client_id=eco&scope=openid%20identity&state=random12345&redirect_uri=" +
        callback +
        "&code_challenge_method=S256&code_challenge=" +
        challenge,
      null,
      null
    );
    assertEquals(302, initial.statusCode());
    var form = send("/login", null, null);
    assertEquals("default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'self' http://localhost:5173",
      form.headers().firstValue("Content-Security-Policy").orElseThrow());
    String csrf = match(
      form.body(),
      "name=\"_csrf\"[^>]*value=\"([^\"]+)"
    );
    var login = send(
      "/login",
      "username=" +
        encode(email) +
        "&password=" +
        encode(password) +
        "&_csrf=" +
        encode(csrf),
      null
    );
    String location = login.headers().firstValue("location").orElseThrow();
    assertTrue(location.startsWith(url("/oauth2/authorize")));
    var auth = send(location.substring(url("").length()), null, null);
    String code = match(
      auth.headers().firstValue("location").orElseThrow(),
      "[?&]code=([^&]+)"
    );
    String exchange =
      "grant_type=authorization_code&code=" +
      code +
      "&redirect_uri=" +
      callback +
      "&code_verifier=" +
      verifier;
    var tokens = send("/oauth2/token", exchange, null);
    assertEquals(200, tokens.statusCode());
    var json = accounts.json.readTree(tokens.body());
    String access = json.get("access_token").asString(),
      refresh = json.get("refresh_token").asString();
    var restart = new Grants(accounts.db, clients, tx);
    var grant = restart.findByToken(access, OAuth2TokenType.ACCESS_TOKEN);
    assertNotNull(grant);
    assertNotEquals(
      access,
      accounts.db.queryForObject(
        "SELECT access_token_value FROM oauth2_authorization WHERE id=?",
        String.class,
        grant.getId()
      )
    );
    assertEquals(
      "CITIZEN",
      restart.role(grant.getId(), List.of("ADMIN", "CITIZEN"))
    );
    var bypass=http.send(HttpRequest.newBuilder(URI.create(url("/api/v1/identity/session/role")))
      .header("Authorization","Bearer "+access).header("Content-Type","application/json")
      .header("Idempotency-Key",UUID.randomUUID().toString())
      .PUT(HttpRequest.BodyPublishers.ofString("{\"role\":\"ADMIN\"}")).build(),HttpResponse.BodyHandlers.discarding());
    assertEquals(403,bypass.statusCode());
    String route = "/api/v1/identity/session/admin-factor";
    var enroll = send(
      route,
      "{\"action\":\"enroll\",\"password\":\"" + password + "\"}",
      access
    );
    assertEquals(200, enroll.statusCode());
    var secret = accounts.json.readTree(enroll.body()).get("secret").asString();
    var otp = AdminFactor.otp(
      new org.apache.commons.codec.binary.Base32().decode(secret),
      Instant.now().getEpochSecond() / 30
    );
    String verify = "{\"action\":\"verify\",\"code\":\"" + otp + "\"}";
    var elevated = send(route, verify, access);
    assertEquals(200, elevated.statusCode());
    assertEquals(403, send(route, verify, access).statusCode());
    assertEquals(
      "ADMIN",
      restart.role(grant.getId(), List.of("ADMIN", "CITIZEN"))
    );
    String recovery = accounts.json
      .readTree(elevated.body())
      .get("recoveryCodes")
      .get(0)
      .asString();
    var rotation = send(
      "/oauth2/token",
      "grant_type=refresh_token&refresh_token=" + encode(refresh),
      null
    );
    assertEquals(200, rotation.statusCode());
    String next = accounts.json
      .readTree(rotation.body())
      .get("access_token")
      .asString();
    assertNull(restart.findByToken(access, OAuth2TokenType.ACCESS_TOKEN));
    assertEquals(
      200,
      send(
        route,
        "{\"action\":\"recover\",\"code\":\"" +
          recovery +
          "\",\"password\":\"" +
          password +
          "\"}",
        next
      ).statusCode()
    );
    assertNull(restart.findByToken(next, OAuth2TokenType.ACCESS_TOKEN));
    assertEquals(
      0,
      accounts.db.queryForObject(
        "SELECT COUNT(*) FROM recovery_code WHERE account_id=?",
        Integer.class,
        bin(user)
      )
    );
  }

  @Test
  void concurrentBudgetAndRotation() throws Exception {
    var other = new Grants(accounts.db, clients, tx);
    var client = clients.findById("eco");
    var now = Instant.now();
    String initial = UUID.randomUUID().toString();
    var auth = OAuth2Authorization.withRegisteredClient(client)
      .principalName("test@example.invalid")
      .authorizationGrantType(
        org.springframework.security.oauth2.core.AuthorizationGrantType.AUTHORIZATION_CODE
      )
      .refreshToken(
        new org.springframework.security.oauth2.core.OAuth2RefreshToken(
          initial,
          now,
          now.plusSeconds(300)
        )
      )
      .build();
    grants.save(auth);
    var first = grants.findByToken(initial, OAuth2TokenType.REFRESH_TOKEN);
    var second = other.findByToken(initial, OAuth2TokenType.REFRESH_TOKEN);
    try (var workers = Executors.newFixedThreadPool(4)) {
      List<Callable<Boolean>> changes = new ArrayList<>();
      for (var node : List.of(grants, other))
        changes.add(() -> {
          try {
            node.save(
              OAuth2Authorization.from(node == grants ? first : second)
                .refreshToken(
                  new org.springframework.security.oauth2.core.OAuth2RefreshToken(
                    UUID.randomUUID().toString(),
                    now,
                    now.plusSeconds(300)
                  )
                )
                .build()
            );
            return true;
          } catch (
            org.springframework.web.server.ResponseStatusException denied
          ) {
            return false;
          }
        });
      int wins = 0;
      for (var result : workers.invokeAll(changes)) if (result.get()) wins++;
      assertEquals(1, wins);
      assertNull(other.findByToken(initial, OAuth2TokenType.REFRESH_TOKEN));
      assertNull(grants.findById(auth.getId()));
      List<Callable<Boolean>> requests = new ArrayList<>();
      for (int i = 0; i < 12; i++) requests.add(() ->
        budgets.allow(initial, 4, 86400)
      );
      wins = 0;
      for (var r : workers.invokeAll(requests)) if (r.get()) wins++;
      assertEquals(4, wins);
    }
  }
}
