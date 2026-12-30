package org.ecotrack.identity;

import static org.ecotrack.identity.Accounts.*;
import static org.springframework.security.config.Customizer.withDefaults;

import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.http.*;
import org.springframework.security.authentication.event.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.settings.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.*;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.web.context.request.*;

@Configuration
class Security {

  private final Accounts accounts;
  private final Budgets budgets;

  @Value("${iam.threshold}")
  int threshold;

  Security(Accounts accounts,Budgets budgets, org.springframework.core.env.Environment env) {
    this.accounts = accounts;this.budgets=budgets;
    if (
      !env.matchesProfiles("test","local") || !Arrays.stream(env.getActiveProfiles()).allMatch(Set.of("test", "local")::contains)
    ) throw new IllegalStateException("Identity production activation is locked");
  }

  @Bean
  PasswordEncoder passwordEncoder() {
    return new Argon2PasswordEncoder(16, 32, 1, 19456, 2);
  }

  private String bucket(String name) {
    var attrs = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
    return hash(attrs.getRequest().getRemoteAddr() + "|" + email(name));
  }

  @Bean
  UserDetailsService users() {
    return name -> {
      if(!budgets.allow("login:"+email(name),20,300))throw new UsernameNotFoundException("Invalid credentials");
      var blocked = accounts.db.queryForObject(
        "SELECT COUNT(*) FROM login_delay WHERE bucket=? AND retry_at>?",
        Integer.class,
        bucket(name),
        Timestamp.from(Instant.now())
      );
      var a = accounts
        .find(name, false)
        .filter(accounts::allowed)
        .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));
      if (blocked > 0) throw new UsernameNotFoundException("Invalid credentials");
      return User.withUsername(a.email()).password(a.hash()).roles("USER").build();
    };
  }

  @EventListener
  @org.springframework.transaction.annotation.Transactional
  void failure(AuthenticationFailureBadCredentialsEvent event) {
    var auth = event.getAuthentication();
    if (!(auth.getDetails() instanceof WebAuthenticationDetails)) return;
    var key = bucket(auth.getName());
    accounts.db.update("INSERT INTO login_delay VALUES(?,0,?) ON DUPLICATE KEY UPDATE bucket=bucket",key,Timestamp.from(Instant.EPOCH));
    // Do not prolong a lock from repeated attempts during the active delay.
    if (
      accounts.db.queryForObject(
        "SELECT COUNT(*) FROM login_delay WHERE bucket=? AND retry_at>?",
        Integer.class,
        key,
        Timestamp.from(Instant.now())
      ) > 0
    ) return;
    var history = accounts.db.queryForList(
      "SELECT failures FROM login_delay WHERE bucket=? AND retry_at>?",
      Integer.class,
      key,
      Timestamp.from(Instant.now().minusSeconds(900))
    );
    int n = history.isEmpty() ? 1 : history.getFirst() + 1;
    var until = Timestamp.from(
      Instant.now().plusSeconds(n < threshold ? 0 : 1L << Math.min(6, n - threshold))
    );
    accounts.db.update(
      "INSERT INTO login_delay VALUES(?,?,?) ON DUPLICATE KEY UPDATE failures=?,retry_at=?",
      key,
      n,
      until,
      n,
      until
    );
  }

  @EventListener
  void success(AuthenticationSuccessEvent event) {
    if (event.getAuthentication().getDetails() instanceof WebAuthenticationDetails) accounts.db.update(
      "DELETE FROM login_delay WHERE bucket=?",
      bucket(event.getAuthentication().getName())
    );
  }

  @Bean
  RegisteredClientRepository clients(
    @Value("${BFF_SECRET}") String secret,
    @Value("${SERVICE_SECRET}") String service,
    @Value("${CIVIC_SECRET:}") String civic,
    @Value("${REWARD_SECRET:}") String reward,
    @Value("${iam.ui}") String ui,
    @Value("${iam.access}") Duration access,
    @Value("${iam.refresh}") Duration refresh
  ) {
    if (secret.isBlank() || service.isBlank() || secret.equals(service)) {
      throw new IllegalStateException("Independent BFF and service credentials are required");
    }
    var settings = TokenSettings.builder()
      .accessTokenFormat(OAuth2TokenFormat.REFERENCE)
      .accessTokenTimeToLive(access)
      .refreshTokenTimeToLive(refresh)
      .reuseRefreshTokens(false)
      .build();
    var bff = RegisteredClient.withId("eco")
      .clientId("eco")
      .clientSecret(passwordEncoder().encode(secret))
      .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
      .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
      .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
      .redirectUri(ui + "/login/oauth2/code/eco")
      .scope("openid")
      .scope("identity")
      .clientSettings(ClientSettings.builder().requireProofKey(true).build())
      .tokenSettings(settings)
      .build();
    var machine = RegisteredClient.withId("identity-reader")
      .clientId("identity-reader")
      .clientSecret(passwordEncoder().encode(service))
      .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
      .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
      .scope("identity.check")
      .tokenSettings(settings)
      .build();
    var clients = new java.util.ArrayList<>(java.util.List.of(bff, machine));
    if (!reward.isBlank()) {
      if (reward.equals(secret) || reward.equals(service) || reward.equals(civic))
        throw new IllegalStateException("Independent reward credential required");
      clients.add(RegisteredClient.withId("reward-reader")
        .clientId("reward-reader")
        .clientSecret(passwordEncoder().encode(reward))
        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
        .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
        .scope("identity.reward")
        .tokenSettings(settings)
        .build());
    }
    if (civic.isBlank()) return new InMemoryRegisteredClientRepository(clients);
    if (civic.equals(secret) || civic.equals(service)) throw new IllegalStateException(
      "Independent Civic credential required"
    );
    var worker = RegisteredClient.withId("civic-reader")
      .clientId("civic-reader")
      .clientSecret(passwordEncoder().encode(civic))
      .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
      .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
      .scope("identity.worker")
      .tokenSettings(settings)
      .build();
    clients.add(worker);
    return new InMemoryRegisteredClientRepository(clients);
  }

  @Bean
  JWKSource<SecurityContext> jwks(IssuerKeys keys) {
    return (selector, context) -> selector.select(keys.keys);
  }

  @Bean
  org.springframework.security.oauth2.jwt.JwtEncoder issuerEncoder(IssuerKeys keys){
    return new org.springframework.security.oauth2.jwt.NimbusJwtEncoder((selector,ctx)->selector.select(new JWKSet(keys.active)));
  }

  @Bean
  AuthorizationServerSettings settings(@Value("${iam.issuer}") String issuer) {
    return AuthorizationServerSettings.builder().issuer(issuer).build();
  }

  @Bean
  @Order(1)
  SecurityFilterChain oauth(HttpSecurity http) throws Exception {
    var server = new OAuth2AuthorizationServerConfigurer();
    http
      .securityMatcher(server.getEndpointsMatcher())
      .with(server, s -> s.oidc(withDefaults()))
      .authorizeHttpRequests(a -> a.anyRequest().authenticated())
      .exceptionHandling(e ->
        e.defaultAuthenticationEntryPointFor(
          new LoginUrlAuthenticationEntryPoint("/login"),
          new MediaTypeRequestMatcher(MediaType.TEXT_HTML)
        )
      );
    return http.build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain resources(
    HttpSecurity http,
    Grants grants,
    RegisteredClientRepository clients
  ) throws Exception {
    var introspector = new LocalIntrospector(grants, clients);
    return http
      .securityMatcher("/api/**")
      .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
      .csrf(c -> c.ignoringRequestMatchers("/api/**"))
      .authorizeHttpRequests(a ->
        a
          .requestMatchers(
            HttpMethod.POST,
            "/api/v1/identity/registrations",
            "/api/v1/identity/verifications",
            "/api/v1/identity/password-resets",
            "/api/v1/identity/password-resets/confirm",
            "/api/v1/identity/invitations/accept"
          )
          .permitAll()
          .requestMatchers("/api/internal/recipients/*")
          .hasAuthority("SCOPE_identity.reward")
          .requestMatchers("/api/internal/workers/*")
          .hasAuthority("SCOPE_identity.worker")
          .anyRequest()
          .hasAuthority("SCOPE_identity")
      )
      .oauth2ResourceServer(o -> o.opaqueToken(t -> t.introspector(introspector)))
      .build();
  }

  @Bean
  SecurityFilterChain login(HttpSecurity http, @Value("${iam.ui}") String ui) throws Exception {
    // Chromium applies form-action to redirects through the registered BFF callback.
    var origin = java.net.URI.create(ui);
    if (origin.getHost() == null || origin.getUserInfo() != null ||
        !ui.equals(origin.getScheme() + "://" + origin.getRawAuthority()) ||
        !("https".equals(origin.getScheme()) || "http://localhost:5173".equals(ui))) {
      throw new IllegalStateException("Invalid BFF origin");
    }
    return http
      .headers(h->h.contentSecurityPolicy(c->c.policyDirectives("default-src 'self'; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; form-action 'self' " + ui)))
      .authorizeHttpRequests(a ->
        a
          .requestMatchers(
            "/foundation/ping",
            "/actuator/health",
            "/actuator/health/**",
            "/login",
            "/error"
          )
          .permitAll()
          .requestMatchers("/actuator/**")
          .permitAll()
          .anyRequest()
          .denyAll()
      )
      .formLogin(withDefaults())
      .build();
  }
}
