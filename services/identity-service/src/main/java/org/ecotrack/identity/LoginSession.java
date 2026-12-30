package org.ecotrack.identity;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

// No ambient IdP login after the one-time redirect. Every new BFF login requires credentials.
@Component
@Order(-101)
class LoginSession extends OncePerRequestFilter {

  protected void doFilterInternal(
    HttpServletRequest request,
    HttpServletResponse response,
    FilterChain chain
  ) throws ServletException, IOException {
    chain.doFilter(request, response);
    if (
      request.getRequestURI().equals("/oauth2/authorize") &&
      response.getHeader("Location") != null &&
      response.getHeader("Location").contains("code=")
    ) {
      var session = request.getSession(false);
      if (session != null) session.invalidate();
    }
  }
}
