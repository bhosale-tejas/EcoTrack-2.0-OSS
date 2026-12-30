package org.ecotrack.apigateway;

import org.springframework.context.annotation.*;
import org.springframework.session.data.redis.config.annotation.web.server.EnableRedisWebSession;
import org.springframework.web.server.session.*;

@Configuration
@Profile("!test")
@EnableRedisWebSession(redisNamespace = "ecotrack:bff")
class Sessions {

  @Bean
  WebSessionIdResolver webSessionIdResolver() {
    var cookies = new CookieWebSessionIdResolver();
    cookies.setCookieName("ECO_SESSION");
    cookies.addCookieInitializer(b -> b.secure(true).httpOnly(true).sameSite("Lax").path("/"));
    return cookies;
  }
}
