package org.ecotrack.apigateway;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.server.WebFilter;

@Configuration
class FoundationRoute {
    @Bean
    RouteLocator probe(RouteLocatorBuilder routes,
                       @Value("${IDENTITY_URL:http://127.0.0.1:8081}") String identity) {
        return routes.routes()
            .route("foundation", r -> r.path("/api/foundation/ping").and().method("GET")
                .filters(f -> f.setPath("/foundation/ping")
                    .removeRequestHeader("Cookie").removeRequestHeader("Authorization"))
                .uri(identity))
            .build();
    }

    @Bean
    WebFilter correlation() {
        return (exchange, chain) -> {
            String id = UUID.randomUUID().toString();
            exchange.getResponse().getHeaders().set("X-Correlation-ID", id);
            return chain.filter(exchange.mutate().request(r -> r.headers(h ->
                h.set("X-Correlation-ID", id))).build());
        };
    }
}
