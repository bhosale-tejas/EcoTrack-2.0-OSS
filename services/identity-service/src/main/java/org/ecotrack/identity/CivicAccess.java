package org.ecotrack.identity;

import java.util.*;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@Transactional
@RequestMapping("/api/internal")
class CivicAccess {

  private final Accounts accounts;
  private final Identity identity;

  CivicAccess(Accounts accounts, Identity identity) {
    this.accounts = accounts;
    this.identity = identity;
  }

  @GetMapping("/actor")
  Map<String, ?> actor(BearerTokenAuthentication auth) {
    var a = identity.actor(auth);
    return Map.of("id", a.id(), "role", a.role(), "permissions", a.permissions());
  }

  @GetMapping("/address/{id}")
  Map<String, String> address(BearerTokenAuthentication auth, @PathVariable UUID id) {
    var a = identity.actor(auth);
    if (!a.role().equals("CITIZEN")) throw Accounts.deny();
    var rows = accounts.db.queryForList(
      "SELECT address_data FROM address WHERE id=? AND account_id=?",
      String.class,
      Accounts.bin(id),
      Accounts.bin(a.id())
    );
    if (rows.isEmpty()) throw Accounts.deny();
    return Map.of("address", rows.getFirst());
  }

  @GetMapping("/workers/{id}")
  boolean eligible(@PathVariable UUID id) {
    return (
      accounts.db.queryForObject(
        """
        SELECT COUNT(*) FROM account a JOIN role_grant g ON a.id=g.account_id
        WHERE a.id=? AND a.verified IS NOT NULL AND g.role_name='WORKER'
        AND NOT EXISTS(SELECT 1 FROM account_limit l WHERE l.account_id=a.id AND l.expires>CURRENT_TIMESTAMP(6))
        """,
        Integer.class,
        Accounts.bin(id)
      ) == 1
    );
  }

  @GetMapping("/recipients/{id}")
  boolean recipient(@PathVariable UUID id) {
    return (
      accounts.db.queryForObject(
        """
        SELECT COUNT(*) FROM account a JOIN role_grant g ON a.id=g.account_id
        WHERE a.id=? AND a.verified IS NOT NULL AND g.role_name='CITIZEN'
        AND NOT EXISTS(SELECT 1 FROM account_limit l WHERE l.account_id=a.id AND l.expires>CURRENT_TIMESTAMP(6))
        """,
        Integer.class,
        Accounts.bin(id)
      ) == 1
    );
  }
}
