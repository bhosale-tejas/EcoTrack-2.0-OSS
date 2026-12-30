package org.ecotrack.identity;

import java.util.Map;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DefaultOAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.core.OAuth2AuthenticatedPrincipal;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.resource.introspection.BadOpaqueTokenException;
import org.springframework.security.oauth2.server.resource.introspection.OpaqueTokenIntrospector;

// Only inside the issuer. Never cache grants, roles or restriction decisions.
record LocalIntrospector(Grants grants, RegisteredClientRepository clients)
  implements OpaqueTokenIntrospector {

  @Override
  public OAuth2AuthenticatedPrincipal introspect(String value) {
    var grant = grants.findByToken(value, OAuth2TokenType.ACCESS_TOKEN);
    if (grant == null || grant.getAccessToken() == null || !grant.getAccessToken().isActive()) {
      throw new BadOpaqueTokenException("Inactive access token");
    }
    var client = clients.findById(grant.getRegisteredClientId());
    var token = grant.getAccessToken().getToken();
    var scopes = token.getScopes();
    if (client == null || scopes.isEmpty() || !client.getScopes().containsAll(scopes)
        || !grant.getAuthorizedScopes().containsAll(scopes)) {
      throw new BadOpaqueTokenException("Invalid access scope");
    }
    String name = grant.getPrincipalName();
    return new DefaultOAuth2AuthenticatedPrincipal(
      name,
      Map.of("active", true, "sub", name, "client_id", client.getClientId(),
        "iat", token.getIssuedAt(), "exp", token.getExpiresAt(), "scope", scopes),
      scopes.stream().<GrantedAuthority>map(s -> new SimpleGrantedAuthority("SCOPE_" + s)).toList()
    );
  }
}
