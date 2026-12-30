package org.ecotrack.identity;

import static org.ecotrack.identity.Accounts.*;

import java.nio.ByteBuffer;
import java.security.*;
import java.time.Instant;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.apache.commons.codec.binary.Base32;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
class AdminFactor {

  private final Identity identity;
  private final Accounts accounts;
  private final Grants grants;
  private final Credentials credentials;
  private final IssuerKeys keys;
  private final Budgets limits;
  private final SecureRandom random = new SecureRandom();

  AdminFactor(
    Identity identity,
    Accounts accounts,
    Grants grants,
    Credentials credentials,
    IssuerKeys keys,
    Budgets limits
  ) {
    this.identity = identity;
    this.accounts = accounts;
    this.grants = grants;
    this.credentials = credentials;
    this.keys = keys;
    this.limits = limits;
  }

  record Proof(String action, String password, String code) {
    @Override
    public String toString() {
      return "Admin factor [redacted]";
    }
  }

  static String otp(byte[] secret, long step) throws GeneralSecurityException {
    var mac = Mac.getInstance("HmacSHA1");
    mac.init(new SecretKeySpec(secret, "HmacSHA1"));
    byte[] data = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
    int number =
      ByteBuffer.wrap(data, data[data.length - 1] & 15, 4).getInt() &
      0x7fffffff;
    return String.format(Locale.ROOT, "%06d", number % 1000000);
  }

  private byte[] crypt(
    byte[] data,
    UUID owner,
    boolean seal
  ) throws GeneralSecurityException {
    var c = Cipher.getInstance("AES/GCM/NoPadding");
    if (seal) c.init(Cipher.ENCRYPT_MODE, keys.factorKey);
    else c.init(
      Cipher.DECRYPT_MODE,
      keys.factorKey,
      new GCMParameterSpec(128, data, 0, 12)
    );
    c.updateAAD(bin(owner));
    if (!seal) return c.doFinal(data, 12, data.length - 12);
    var encrypted = c.doFinal(data);
    return ByteBuffer.allocate(12 + encrypted.length)
      .put(c.getIV())
      .put(encrypted)
      .array();
  }

  @PostMapping("/api/v1/identity/session/admin-factor")
  @Transactional(rollbackFor = Exception.class)
  Map<String, ?> factor(
    BearerTokenAuthentication auth,
    @RequestBody Proof proof
  ) throws GeneralSecurityException {
    var u = identity.actor(auth);
    if (!u.roles().contains("ADMIN")) throw deny();
    if (
      !limits.allow("factor:" + u.id(), 6, 300)
    ) throw new org.springframework.web.server.ResponseStatusException(
      org.springframework.http.HttpStatus.TOO_MANY_REQUESTS
    );
    return process(u, proof, Instant.now());
  }

  Map<String, ?> process(
    Identity.Actor u,
    Proof proof,
    Instant now
  ) throws GeneralSecurityException {
    var db = accounts.db;
    var owner = bin(u.id());
    var rows = db.query(
      "SELECT * FROM mfa_factor WHERE account_id=? FOR UPDATE",
      (r, i) -> {
        var m = new HashMap<String, Object>();
        m.put("confirmed", r.getBoolean("confirmed"));
        m.put("enrolled", r.getTimestamp("enrolled"));
        m.put("pending_session", r.getString("pending_session"));
        m.put("encrypted_factor", r.getString("encrypted_factor"));
        return m;
      },
      owner
    );
    var current = rows.isEmpty() ? null : rows.getFirst();
    boolean confirmed =
      current != null && Boolean.TRUE.equals(current.get("confirmed"));
    if ("enroll".equals(proof.action) || "recover".equals(proof.action)) {
      if (
        proof.password == null ||
        proof.password.length() > 1024 ||
        !credentials.encoder.matches(proof.password, u.account().hash())
      ) throw deny();
      if ("recover".equals(proof.action)) {
        if (
          !confirmed ||
          proof.code == null ||
          proof.code.length() != 32 ||
          db.update(
            "DELETE FROM recovery_code WHERE account_id=? AND digest=?",
            owner,
            hash(proof.code)
          ) != 1
        ) throw deny();
        db.update("DELETE FROM mfa_factor WHERE account_id=?", owner);
        grants.revoke(u.account().email());
        accounts.audit(u.id(), "mfa.recovered", u.id(), null);
        return Map.of("status", "RELOGIN");
      }
      if (confirmed) throw deny();
      var secret = new byte[20];
      random.nextBytes(secret);
      db.update("DELETE FROM mfa_factor WHERE account_id=?", owner);
      db.update(
        "INSERT INTO mfa_factor VALUES(?,?,false,-1,?,?)",
        owner,
        Base64.getEncoder().encodeToString(crypt(secret, u.id(), true)),
        java.sql.Timestamp.from(now),
        hash(u.session())
      );
      accounts.audit(u.id(), "mfa.started", u.id(), null);
      return Map.of(
        "status",
        "PENDING",
        "secret",
        new Base32().encodeToString(secret)
      );
    }
    if (
      !"verify".equals(proof.action) ||
      current == null ||
      proof.code == null ||
      !proof.code.matches("[0-9]{6}")
    ) throw deny();
    if (
      !confirmed &&
      (!hash(u.session()).equals(current.get("pending_session")) ||
        !now.isBefore(
          ((java.sql.Timestamp) current.get("enrolled"))
            .toInstant()
            .plusSeconds(600)
        ))
    ) throw deny();
    var secret = crypt(
      Base64.getDecoder().decode((String) current.get("encrypted_factor")),
      u.id(),
      false
    );
    long step = now.getEpochSecond() / 30;
    long matched = -1;
    for (long i = step - 1; i <= step + 1; i++) if (
      MessageDigest.isEqual(
        otp(secret, i).getBytes(java.nio.charset.StandardCharsets.US_ASCII),
        proof.code.getBytes(java.nio.charset.StandardCharsets.US_ASCII)
      )
    ) matched = i;
    if (
      matched < 0 ||
      db.update(
        "UPDATE mfa_factor SET confirmed=true,last_step=?,pending_session=NULL WHERE account_id=? AND last_step<?",
        matched,
        owner,
        matched
      ) != 1
    ) throw deny();
    var codes = new ArrayList<String>();
    if (!confirmed) for (int i = 0; i < 8; i++) {
      byte[] bytes = new byte[16];
      random.nextBytes(bytes);
      String code = HexFormat.of().formatHex(bytes);
      db.update("INSERT INTO recovery_code VALUES(?,?)", owner, hash(code));
      codes.add(code);
    }
    grants.elevate(u.session());
    accounts.audit(
      u.id(),
      confirmed ? "mfa.verified" : "mfa.confirmed",
      u.id(),
      null
    );
    return Map.of("status", "ADMIN", "recoveryCodes", codes);
  }
}
