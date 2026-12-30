package org.ecotrack.apigateway;

import static org.springframework.http.HttpStatus.*;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.*;
import org.springframework.http.*;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.web.*;
import org.springframework.security.oauth2.client.web.server.*;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.*;
import org.springframework.security.web.server.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;

@Configuration
@RestController
class Bff {

  @Value("${iam.ui}")
  String ui;

  @Value("${iam.issuer}")
  String issuer;
  @Value("${carbon.port:8085}")
  int carbonPort;


  @Value("${BFF_SECRET}")
  String secret;

  @Value("${iam.normal-idle}")
  Duration normal;

  @Value("${iam.admin-idle}")
  Duration admin;

  @Value("${iam.maximum}")
  Duration maximum;

  @Bean
  ReactiveClientRegistrationRepository registrations() {
    return new InMemoryReactiveClientRegistrationRepository(
      ClientRegistration.withRegistrationId("eco")
        .clientId("eco")
        .clientSecret(secret)
        .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .scope("openid", "identity")
        .issuerUri(issuer)
        .authorizationUri(issuer + "/oauth2/authorize")
        .tokenUri(issuer + "/oauth2/token")
        .jwkSetUri(issuer + "/oauth2/jwks")
        .redirectUri(ui + "/login/oauth2/code/eco")
        .userNameAttributeName("sub")
        .build()
    );
  }

  @Bean
  ServerOAuth2AuthorizedClientRepository clients() {
    return new WebSessionServerOAuth2AuthorizedClientRepository();
  }

  @Bean
  ReactiveOAuth2AuthorizedClientManager manager(
    ReactiveClientRegistrationRepository registrations,
    ServerOAuth2AuthorizedClientRepository clients
  ) {
    var manager = new DefaultReactiveOAuth2AuthorizedClientManager(registrations, clients);
    manager.setAuthorizedClientProvider(
      ReactiveOAuth2AuthorizedClientProviderBuilder.builder().refreshToken().build()
    );
    return manager;
  }

  @Bean
  SecurityWebFilterChain chain(
    ServerHttpSecurity http,
    ReactiveClientRegistrationRepository registrations,
    ServerOAuth2AuthorizedClientRepository clients
  ) {
    var resolver = new DefaultServerOAuth2AuthorizationRequestResolver(registrations);
    resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
    String webhook = "/api/v1/commerce/webhooks/razorpay";
    var hook = org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers.pathMatchers(
      HttpMethod.POST,
      webhook
    );
    return http
      .csrf(c ->
        c.requireCsrfProtectionMatcher(
          new org.springframework.security.web.server.util.matcher.AndServerWebExchangeMatcher(
            org.springframework.security.web.server.csrf.CsrfWebFilter.DEFAULT_CSRF_MATCHER,
            new org.springframework.security.web.server.util.matcher.NegatedServerWebExchangeMatcher(hook)
          )
        )
      )
      .authorizeExchange(a ->
        a
          .pathMatchers("/api/foundation/ping", "/api/csrf", "/actuator/**", "/oauth2/**", "/login/**")
          .permitAll()
          .pathMatchers(
            HttpMethod.POST,
            webhook,
            "/api/v1/identity/registrations",
            "/api/v1/identity/verifications",
            "/api/v1/identity/password-resets",
            "/api/v1/identity/password-resets/confirm",
            "/api/v1/identity/invitations/accept"
          )
          .permitAll()
          .pathMatchers("/api/v1/identity/**", "/api/v1/civic/**", "/api/v1/commerce/**", "/api/v1/ecomate/**", "/api/v1/carbon/**", "/api/v1/reward/**", "/api/v1/community/**", "/api/v1/notification/**", "/api/v1/admin-analytics/**")
          .authenticated()
          .pathMatchers("/api/**").denyAll()
          .anyExchange()
          .permitAll()
      )
      .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusServerEntryPoint(UNAUTHORIZED)))
      .requestCache(c -> c.disable())
      .logout(l -> l.disable())
      .oauth2Login(o ->
        o
          .authorizationRequestResolver(resolver)
          .authorizedClientRepository(clients)
          .authenticationSuccessHandler(new RedirectServerAuthenticationSuccessHandler(ui + "/profile"))
      )
      .build();
  }

  @GetMapping("/api/csrf")
  Mono<Map<String, String>> csrf(ServerWebExchange exchange) {
    Mono<CsrfToken> token = exchange.getAttribute(CsrfToken.class.getName());
    return token.map(t -> Map.of("token", t.getToken(), "header", t.getHeaderName()));
  }

  private Mono<OAuth2AuthorizedClient> current(
    ServerWebExchange e,
    ReactiveOAuth2AuthorizedClientManager manager
  ) {
    return e
      .getPrincipal()
      .cast(org.springframework.security.core.Authentication.class)
      .flatMap(p ->
        manager.authorize(
          OAuth2AuthorizeRequest.withClientRegistrationId("eco")
            .principal(p)
            .attribute(ServerWebExchange.class.getName(), e)
            .build()
        )
      );
  }

  @DeleteMapping("/api/v1/identity/sessions/current")
  Mono<Map<String, Boolean>> logout(ServerWebExchange e) {
    return e
      .getPrincipal()
      .cast(org.springframework.security.core.Authentication.class)
      .flatMap(p -> clients().<OAuth2AuthorizedClient>loadAuthorizedClient("eco", p, e))
      .flatMap(c ->
        WebClient.create()
          .post()
          .uri(issuer + "/oauth2/revoke")
          .headers(h -> h.setBasicAuth("eco", secret))
          .body(
            BodyInserters.fromFormData(
              "token",
              c.getRefreshToken() != null
                ? c.getRefreshToken().getTokenValue()
                : c.getAccessToken().getTokenValue()
            )
          )
          .retrieve()
          .toBodilessEntity().timeout(Duration.ofSeconds(4))
      )
      .onErrorResume(error -> e.getSession().flatMap(WebSession::invalidate).then(Mono.error(new ResponseStatusException(SERVICE_UNAVAILABLE))))
      .then(e.getSession().flatMap(WebSession::invalidate))
      .thenReturn(Map.of("revoked", true));
  }

  @Bean
  RouteLocator identityRoutes(RouteLocatorBuilder routes, ReactiveOAuth2AuthorizedClientManager manager) {
    org.springframework.cloud.gateway.filter.GatewayFilter relay = (e, next) ->
      e.getSession().flatMap(session -> {
        Instant now = Instant.now();
        Instant started = session.getAttribute("loginTime");
        if (started != null && now.isAfter(started.plus(maximum))) {
          e.getResponse().setStatusCode(UNAUTHORIZED);
          return session.invalidate();
        }
        return current(e, manager)
          .map(c -> c.getAccessToken().getTokenValue())
          .defaultIfEmpty("")
          .flatMap(token -> {
            if (token.isEmpty()) return next.filter(e);
            if (started == null) session.getAttributes().put("loginTime", now);
            session.setMaxIdleTime(normal);
            var forwarded = e
              .mutate()
              .request(q -> q.headers(h -> h.setBearerAuth(token)))
              .build();
            return next.filter(forwarded).then(
              Mono.defer(() -> {
                if (e.getResponse().getStatusCode() == UNAUTHORIZED) return session.invalidate();
                return Mono.empty();
              })
            );
          });
      });
    var builder = routes.routes();
    builder.route("payment-webhook", r ->
      r
        .path("/api/v1/commerce/webhooks/razorpay")
        .and()
        .method("POST")
        .filters(f -> f.removeRequestHeader("Cookie").removeRequestHeader("Authorization"))
        .uri("http://127.0.0.1:8083")
    );
    for (String domain : List.of("identity", "civic", "commerce", "ecomate", "carbon", "reward", "community", "notification", "admin-analytics"))
      builder.route(domain, r ->
        r
          .path("/api/v1/" + domain + "/**")
          .and()
          .method(
            domain.equals("commerce") || domain.equals("community") || domain.equals("notification")
              ? new String[] { "GET", "POST", "PATCH", "PUT", "DELETE" }
              : new String[] { "GET", "POST", "PATCH", "PUT" }
          )
          .filters(f -> f.removeRequestHeader("Cookie").removeRequestHeader("Authorization").filter(relay))
          .uri(
            domain.equals("identity")
              ? issuer
              : domain.equals("commerce")
                ? "http://127.0.0.1:8083"
                : domain.equals("admin-analytics") ? "http://127.0.0.1:8089"
                : domain.equals("notification") ? "http://127.0.0.1:8088"
                : domain.equals("community") ? "http://127.0.0.1:8087"
                : domain.equals("reward") ? "http://127.0.0.1:8086"
                : domain.equals("carbon") ? "http://127.0.0.1:" + carbonPort
                : domain.equals("ecomate") ? "http://127.0.0.1:8084" : "http://127.0.0.1:8082"
          )
      );
    return builder.build();
  }
}
