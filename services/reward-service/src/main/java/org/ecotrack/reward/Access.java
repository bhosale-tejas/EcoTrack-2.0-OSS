package org.ecotrack.reward;

import jakarta.servlet.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;

@Component
class Access implements HandlerInterceptor, WebMvcConfigurer {

  record Actor(UUID id, String role, Set<String> permissions) {
    void require(String right) {
      if (
        !role.equals(right) &&
        !(
          role.equals("ADMIN") &&
          right.equals("reward.manage") &&
          permissions.contains(right)
        )
      ) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
  }

  private final RestClient client;
  private final HttpServletRequest request;

  Access(HttpServletRequest request, Environment env) {
    if (
      env.matchesProfiles("prod", "production") ||
      !env.matchesProfiles("local", "test")
    ) throw new IllegalStateException("Local Reward only");
    this.request = request;
    var f = new SimpleClientHttpRequestFactory();
    f.setConnectTimeout(2000);
    f.setReadTimeout(4000);
    client = RestClient.builder()
      .requestFactory(f)
      .baseUrl("http://localhost:8081")
      .requestInterceptor((q, b, n) -> {
        q.getHeaders().set("X-Correlation-ID", Store.correlation());
        return n.execute(q, b);
      })
      .build();
  }

  public void addInterceptors(InterceptorRegistry registry) {
    registry.addInterceptor(this).addPathPatterns("/api/v1/reward/**");
  }

  public boolean preHandle(
    HttpServletRequest req,
    HttpServletResponse res,
    Object handler
  ) {
    res.setHeader("Cache-Control", "no-store");
    String token = req.getHeader("Authorization");
    if (
      token == null || !token.startsWith("Bearer ")
    ) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    try {
      var actor = client
        .get()
        .uri("/api/internal/actor")
        .header("Authorization", token)
        .retrieve()
        .body(Actor.class);
      if (
        actor == null ||
        actor.id() == null ||
        actor.permissions() == null ||
        actor.role() == null
      ) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
      req.setAttribute("actor", actor);
      return true;
    } catch (HttpClientErrorException e) {
      throw new ResponseStatusException(
        e.getStatusCode().value() == 401
          ? HttpStatus.UNAUTHORIZED
          : HttpStatus.FORBIDDEN
      );
    } catch (RestClientException e) {
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }
  }

  Actor actor() {
    return Objects.requireNonNull((Actor) request.getAttribute("actor"));
  }

  @Value("${REWARD_SECRET:}")
  private String secret;

  private String machine;
  private volatile Instant expiry = Instant.EPOCH;

  private synchronized String credential() {
    if (expiry.isBefore(Instant.now())) {
      var response = client
        .post()
        .uri("/oauth2/token")
        .headers(h -> h.setBasicAuth("reward-reader", secret))
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .body("grant_type=client_credentials&scope=identity.reward")
        .retrieve()
        .body(Map.class);
      machine = (String) Objects.requireNonNull(response.get("access_token"));
      expiry = Instant.now().plusSeconds(300);
    }
    return machine;
  }

  boolean authorized(UUID recipient) {
    try {
      return Boolean.TRUE.equals(
        client
          .get()
          .uri("/api/internal/recipients/{id}", recipient)
          .headers(h -> h.setBearerAuth(credential()))
          .retrieve()
          .body(Boolean.class)
      );
    } catch (RestClientException e) {
      expiry = Instant.EPOCH;
      throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }
  }
}
