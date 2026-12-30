package org.ecotrack.apigateway;

import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebExceptionHandler;
import reactor.core.publisher.Mono;

/** Do not replace a failed session read with an anonymous or cached identity. */
@Component
@Order(-2)
final class SessionUnavailable implements WebExceptionHandler {
  @Override
  public Mono<Void> handle(ServerWebExchange exchange, Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof RedisConnectionFailureException ||
          cause instanceof RedisConnectionException ||
          cause instanceof RedisCommandTimeoutException) {
        var response = exchange.getResponse();
        if (!response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE)) break;
        response.getHeaders().setCacheControl("no-store");
        String id = exchange.getRequest().getHeaders().getFirst("X-Correlation-ID");
        if (id == null || !id.matches("(?i)[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
          id = UUID.randomUUID().toString();
        }
        response.getHeaders().set("X-Correlation-ID", id);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        var body = """
            {"code":"SESSION_UNAVAILABLE","message":"Session service unavailable","correlationId":"%s"}
            """.formatted(id).getBytes(StandardCharsets.UTF_8);
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)));
      }
    }
    return Mono.error(failure);
  }
}
