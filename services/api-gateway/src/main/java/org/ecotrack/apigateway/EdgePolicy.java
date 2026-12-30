package org.ecotrack.apigateway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.server.*;
import reactor.core.publisher.Mono;

@Component
@Order(-105)
class EdgePolicy implements WebFilter {

  private final ReactiveStringRedisTemplate redis;
  private final int cap;
  private final String origin;
  static final RedisScript<Long> WINDOW = RedisScript.of(
    """
    local count=redis.call('INCR',KEYS[1])
    if count==1 then redis.call('EXPIRE',KEYS[1],60) end
    return count
    """,
    Long.class
  );

  EdgePolicy(
    ReactiveStringRedisTemplate redis,
    Environment env,
    @Value("${iam.ui}") String origin,
    @Value("${EDGE_REQUESTS_PER_MINUTE:6000}") int cap
  ) {
    if (
      !env.matchesProfiles("test", "local") ||
      !Arrays.stream(env.getActiveProfiles()).allMatch(
        Set.of("local", "test")::contains
      ) ||
      cap <= 0
    ) throw new IllegalStateException("Gateway release locked");
    this.redis = redis;
    this.origin = origin;
    this.cap = cap;
  }

  Mono<Long> count(String peer) {
    try {
      var id = HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(
          peer.getBytes(StandardCharsets.UTF_8)
        )
      );
      return redis
        .execute(WINDOW, List.of("ecotrack:edge:" + id))
        .single()
        .timeout(Duration.ofSeconds(2));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException();
    }
  }

  public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
    var request = exchange.getRequest();
    var path = request.getPath().value();
    var response = exchange.getResponse();
    var headers = response.getHeaders();
    headers.set("Referrer-Policy", "no-referrer");
    headers.set(
      "Permissions-Policy",
      "camera=(self), geolocation=(self), microphone=()"
    );
    headers.set(
      "Content-Security-Policy",
      "default-src 'none'; frame-ancestors 'none'; base-uri 'none'"
    );
    if (
      !path.startsWith("/api/") &&
      !path.startsWith("/oauth2/") &&
      !path.startsWith("/login/")
    ) return chain.filter(exchange);
    headers.setCacheControl("no-store");
    var from = request.getHeaders().getOrEmpty("Origin");
    if (!from.isEmpty() && !from.equals(List.of(origin))) return reject(
      exchange,
      HttpStatus.FORBIDDEN
    );
    if (
      request.getHeaders().getContentLength() > 11L * 1024 * 1024
    ) return reject(exchange, HttpStatus.PAYLOAD_TOO_LARGE);
    var peer = request.getRemoteAddress();
    return count(peer == null ? "unknown" : peer.getHostString())
      .onErrorReturn(-1L)
      .flatMap(n -> {
        if (n < 1) return reject(exchange, HttpStatus.SERVICE_UNAVAILABLE);
        if (n > cap) {
          headers.set("Retry-After", "60");
          return reject(exchange, HttpStatus.TOO_MANY_REQUESTS);
        }
        return chain.filter(exchange);
      });
  }

  private Mono<Void> reject(ServerWebExchange exchange, HttpStatus status) {
    var response = exchange.getResponse();
    response.setStatusCode(status);
    response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
    var id = UUID.randomUUID().toString();
    response.getHeaders().set("X-Correlation-ID", id);
    var body =
      "{\"code\":\"EDGE_" +
      status.value() +
      "\",\"message\":\"Request unavailable\",\"correlationId\":\"" +
      id +
      "\"}";
    return response.writeWith(
      Mono.just(
        response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8))
      )
    );
  }
}
