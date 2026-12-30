package org.ecotrack.identity;

import org.ecotrack.media.Guard;

import static org.ecotrack.identity.Accounts.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.http.*;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/identity")
@Transactional
class Identity {
  private final org.ecotrack.media.Vault vault;

  @Value("${iam.seller-limit}")
  long sellerLimit;

  @Value("${iam.image-limit}")
  long imageLimit;

  static final UUID PUBLIC = new UUID(0, 0);
  static final Set<String> RIGHTS = Set.of(
    "analytics.civic", "analytics.finance", "analytics.activity", "analytics.export",
    "analytics.configure", "analytics.directory", "analytics.identity", "finance.configure",
    "worker.invite",
    "seller.review",
    "admin.grant",
    "account.restrict",
    "permission.write",
    "civic.read",
    "civic.assign",
    "civic.review",
    "civic.policy",
    "market.moderate",
    "finance.reconcile",
    "finance.refund",
    "finance.settle",
    "notification.manage",
    "notification.broadcast",
    "community.publish",
    "community.moderate",
    "reward.manage",
    "carbon.manage",
    "ai.manage"
  );
  private final Accounts store;
  private final Credentials passwords;
  private final Grants grants;
  private final HttpServletRequest request;

  Identity(Accounts store, Credentials passwords, Grants grants, HttpServletRequest request, org.ecotrack.media.Vault vault) {
    this.vault = vault;
    this.store = store;
    this.passwords = passwords;
    this.grants = grants;
    this.request = request;
  }

  @Bean
  ApplicationRunner provision(@Value("${BOOTSTRAP_ACCOUNT_ID:}") String bootstrap, TransactionTemplate tx) {
    return args -> {
      if (!bootstrap.isBlank()) tx.executeWithoutResult(status -> {
        UUID account = UUID.fromString(bootstrap);
        check(
          store.db.queryForObject(
            "SELECT COUNT(*) FROM account WHERE id=? AND verified IS NOT NULL",
            Integer.class,
            bin(account)
          ) == 1
        );
        if (
          store.db.queryForObject(
            "SELECT COUNT(*) FROM role_grant WHERE role_name='ADMIN'",
            Integer.class
          ) == 0
        ) {
          UUID grant = store.grant(PUBLIC, account, "ADMIN", "Local operator bootstrap");
          assign(grant, RIGHTS);
        } else if (
          (Boolean.getBoolean("iam.upgradeCivic") ||
            Boolean.getBoolean("iam.upgradeMarket") ||
            Boolean.getBoolean("iam.upgradeAnalytics") ||
            Boolean.getBoolean("iam.upgradeNotification") ||
            Boolean.getBoolean("iam.upgradeCommunity") ||
            Boolean.getBoolean("iam.upgradeReward") ||
            Boolean.getBoolean("iam.upgradeCarbon") ||
            Boolean.getBoolean("iam.upgradeAI") ||
            Boolean.getBoolean("iam.upgradeFinance")) &&
          store.permissions(account, "ADMIN").contains("permission.write")
        ) {
          UUID grant = uuid(
            store.db.queryForObject(
              "SELECT id FROM role_grant WHERE account_id=? AND role_name='ADMIN'",
              byte[].class,
              bin(account)
            )
          );
          var rights = new java.util.HashSet<>(store.permissions(account, "ADMIN"));
          RIGHTS.stream()
            .filter(
              x ->
                (Boolean.getBoolean("iam.upgradeCivic") && x.startsWith("civic.")) ||
                (Boolean.getBoolean("iam.upgradeMarket") && x.equals("market.moderate")) ||
                (Boolean.getBoolean("iam.upgradeAnalytics") && (x.startsWith("analytics.") || x.equals("finance.configure"))) ||
                (Boolean.getBoolean("iam.upgradeNotification") && x.startsWith("notification.")) ||
                (Boolean.getBoolean("iam.upgradeCommunity") && x.startsWith("community.")) ||
                (Boolean.getBoolean("iam.upgradeReward") && x.equals("reward.manage")) ||
                (Boolean.getBoolean("iam.upgradeCarbon") && x.equals("carbon.manage")) ||
                (Boolean.getBoolean("iam.upgradeAI") && x.equals("ai.manage")) ||
                (Boolean.getBoolean("iam.upgradeFinance") && x.startsWith("finance."))
            )
            .forEach(rights::add);
          assign(grant, rights);
          store.audit(PUBLIC, "permissions.bootstrap", account, "Local operator upgrade");
        }
      });
    };
  }

  private void assign(UUID grant, Set<String> rights) {
    check(RIGHTS.containsAll(rights));
    store.db.update("DELETE FROM permission_grant WHERE role_grant_id=?", bin(grant));
    for (String permission : rights)
      store.db.update(
        "INSERT INTO permission_grant VALUES(?,?,?)",
        bin(UUID.randomUUID()),
        bin(grant),
        permission
      );
  }

  record Actor(Account account, String session, String role, List<String> roles, List<String> permissions) {
    UUID id() {
      return account.id();
    }

    void require(String right) {
      if (!role.equals("ADMIN") || !permissions.contains(right)) throw deny();
    }
  }

  Actor actor(BearerTokenAuthentication auth) {
    var a = store.find(auth.getName(), true).filter(store::allowed).orElseThrow(Accounts::deny);
    var session = grants.session(auth.getToken().getTokenValue());
    var roles = store.roles(a.id());
    var role = grants.role(session, roles);
    return new Actor(a, session, role, roles, store.permissions(a.id(), role));
  }

  private Map<String, ?> once(UUID actor, Object body, Supplier<Map<String, ?>> work) {
    String key = request.getHeader("Idempotency-Key");
    check(key != null && key.matches("[a-zA-Z0-9_-]{12,100}"));
    String operation = request.getMethod() + request.getRequestURI();
    String fingerprint = hash(store.json.writeValueAsString(body));
    var prior = store.db.query(
      "SELECT request_hash,result_json FROM request_key WHERE actor=? AND operation=? AND key_hash=? FOR UPDATE",
      (r, i) -> new String[] { r.getString(1), r.getString(2) },
      bin(actor),
      operation,
      hash(key)
    );
    if (!prior.isEmpty()) {
      if (!prior.getFirst()[0].equals(fingerprint)) throw new ResponseStatusException(HttpStatus.CONFLICT);
      return store.json.readValue(prior.getFirst()[1], Map.class);
    }
    UUID id = UUID.randomUUID();
    store.db.update(
      "INSERT INTO request_key(id,actor,operation,key_hash,request_hash) VALUES(?,?,?,?,?)",
      bin(id),
      bin(actor),
      operation,
      hash(key),
      fingerprint
    );
    var result = work.get();
    store.db.update(
      "UPDATE request_key SET result_json=? WHERE id=?",
      store.json.writeValueAsString(result),
      bin(id)
    );
    return result;
  }

  record Registration(@Email @NotBlank @Size(max = 191) String email, @NotNull String password) {
    @Override public String toString() { return "[redacted]"; }
  }

  record Token(@NotBlank String token) {
    @Override public String toString() { return "[redacted]"; }
  }

  record Redeem(@NotBlank String token, @NotNull String password) {
    @Override public String toString() { return "[redacted]"; }
  }

  record EmailInput(@Email @NotBlank @Size(max = 191) String email) {
    @Override public String toString() { return "[redacted]"; }
  }

  private UUID create(String email, String encoded, boolean verified) {
    var id = UUID.randomUUID();
    store.db.update(
      "INSERT INTO account(id,email,password_hash,display_name,verified) VALUES(?,?,?,?,?)",
      bin(id),
      email,
      encoded,
      email.split("@")[0],
      verified ? Timestamp.from(Instant.now()) : null
    );
    store.audit(id, "account.create", id, null);
    return id;
  }

  @PostMapping("/registrations")
  Map<String, ?> register(@Valid @RequestBody Registration form) {
    var email = email(form.email);
    var encoded = passwords.encode(form.password);
    return once(PUBLIC, email, () -> {
      if (store.find(email, true).isEmpty()) {
        UUID id = create(email, encoded, false);
        passwords.issue(id, email, "VERIFY");
      }
      return Map.of("accepted", true);
    });
  }

  @PostMapping("/verifications")
  Map<String, ?> verify(@Valid @RequestBody Token form) {
    return once(PUBLIC, form, () -> {
      var c = passwords.consume(form.token, "VERIFY");
      store.db.update(
        "UPDATE account SET verified=? WHERE id=?",
        Timestamp.from(Instant.now()),
        bin(c.account())
      );
      store.grant(c.account(), c.account(), "CITIZEN", "Email verified");
      return Map.of("verified", true);
    });
  }

  @PostMapping("/password-resets")
  Map<String, ?> reset(@Valid @RequestBody EmailInput form) {
    return once(PUBLIC, form, () -> {
      store
        .find(form.email, true)
        .filter(Account::verified)
        .ifPresent(a -> passwords.issue(a.id(), a.email(), "RESET"));
      return Map.of("accepted", true);
    });
  }

  @PostMapping("/password-resets/confirm")
  Map<String, ?> change(@Valid @RequestBody Redeem form) {
    return once(PUBLIC, form.token, () -> {
      var c = passwords.consume(form.token, "RESET");
      store.db.update(
        "UPDATE account SET password_hash=?,version=version+1 WHERE id=?",
        passwords.encode(form.password),
        bin(c.account())
      );
      store.db.update(
        "UPDATE challenge SET used_at=? WHERE account_id=? AND purpose='RESET' AND used_at IS NULL",
        Timestamp.from(Instant.now()),
        bin(c.account())
      );
      grants.revoke(c.email());
      store.audit(c.account(), "password.reset", c.account(), null);
      return Map.of("changed", true);
    });
  }

  record Profile(
    UUID accountId,
    String email,
    String displayName,
    List<String> roles,
    String activeRole,
    List<String> permissions,
    List<String> addresses
  ) {}

  @GetMapping("/accounts/me")
  Profile me(BearerTokenAuthentication auth) {
    var u = actor(auth);
    return new Profile(
      u.id(),
      u.account.email(),
      u.account.name(),
      u.roles,
      u.role,
      u.permissions,
      store.db.queryForList(
        "SELECT address_data FROM address WHERE account_id=?",
        String.class,
        bin(u.id())
      )
    );
  }

  record Role(@NotBlank String role) {}

  @PutMapping("/session/role")
  Map<String, ?> role(BearerTokenAuthentication auth, @Valid @RequestBody Role form) {
    var u = actor(auth);
    if (!u.roles.contains(form.role)) throw deny();
    return once(u.id(), List.of(u.session, form), () -> {
      grants.select(u.session, form.role);
      store.audit(u.id(), "switch." + form.role, u.id(), null);
      return Map.of("activeRole", form.role);
    });
  }

  record Edit(@NotBlank @Size(max = 191) String displayName, @Size(max = 500) String address) {}

  record Address(@NotBlank @Size(max = 500) String address) {}

  private UUID address(UUID owner, String address) {
    var id = UUID.randomUUID();
    store.db.update("INSERT INTO address VALUES(?,?,?)", bin(id), bin(owner), address);
    store.audit(owner, "address.add", id, null);
    return id;
  }

  @PatchMapping("/accounts/{id}")
  Map<String, ?> edit(
    BearerTokenAuthentication auth,
    @PathVariable UUID id,
    @Valid @RequestBody Edit form
  ) {
    var u = actor(auth);
    if (!u.id().equals(id)) throw deny();
    return once(id, form, () -> {
      store.db.update(
        "UPDATE account SET display_name=?,version=version+1 WHERE id=?",
        form.displayName,
        bin(id)
      );
      if (form.address != null && !form.address.isBlank()) address(id, form.address);
      store.audit(id, "profile.edit", id, null);
      return Map.of("profileId", id);
    });
  }

  @PostMapping("/accounts/me/addresses")
  Map<String, ?> add(BearerTokenAuthentication auth, @Valid @RequestBody Address form) {
    var u = actor(auth);
    return once(u.id(), form, () -> Map.of("addressId", address(u.id(), form.address)));
  }

  record Invitation(
    @Email @NotBlank @Size(max = 191) String email,
    @Pattern(regexp = "WORKER") @NotNull String role,
    @NotBlank @Size(max = 191) String reason
  ) {}

  @PostMapping("/invitations")
  Map<String, ?> invite(BearerTokenAuthentication auth, @Valid @RequestBody Invitation form) {
    var u = actor(auth);
    u.require("worker.invite");
    return once(u.id(), form, () -> {
      UUID id = passwords.issue(null, email(form.email), "WORKER");
      store.audit(u.id(), "worker.invite", id, form.reason, "ABSENT", "PENDING");
      return Map.of("invitationId", id);
    });
  }

  @PostMapping("/invitations/accept")
  Map<String, ?> accept(@Valid @RequestBody Redeem form) {
    return once(PUBLIC, form.token, () -> {
      var c = passwords.consume(form.token, "WORKER");
      var existing = store.find(c.email(), true);
      UUID id;
      if (existing.isPresent()) {
        var a = existing.get();
        if (!store.allowed(a) || !passwords.encoder.matches(form.password, a.hash())) throw deny();
        id = a.id();
      } else id = create(c.email(), passwords.encode(form.password), true);
      store.grant(id, id, "WORKER", "Authorized invitation");
      return Map.of("accountId", id);
    });
  }

  record Admin(@NotNull UUID accountId, @NotBlank @Size(max = 191) String reason) {}

  @PostMapping("/administrators")
  Map<String, ?> admin(BearerTokenAuthentication auth, @Valid @RequestBody Admin form) {
    var u = actor(auth);
    u.require("admin.grant");
    check(
      store.db.queryForObject(
        "SELECT COUNT(*) FROM account WHERE id=? AND verified IS NOT NULL",
        Integer.class,
        bin(form.accountId)
      ) == 1
    );
    return once(u.id(), form, () ->
      Map.of("grantId", store.grant(u.id(), form.accountId, "ADMIN", form.reason))
    );
  }

  record Permissions(@NotNull Set<String> permissions, @NotBlank @Size(max = 191) String reason) {}

  @PutMapping("/accounts/{id}/permissions")
  Map<String, ?> permissions(
    BearerTokenAuthentication auth,
    @PathVariable UUID id,
    @Valid @RequestBody Permissions form
  ) {
    var u = actor(auth);
    u.require("permission.write");
    if (id.equals(u.id()) || !u.permissions.containsAll(form.permissions)) throw deny();
    return once(u.id(), form, () -> {
      var grants = store.db.queryForList(
        "SELECT id FROM role_grant WHERE account_id=? AND role_name='ADMIN' FOR UPDATE",
        byte[].class,
        bin(id)
      );
      check(grants.size() == 1);
      var prior = new java.util.TreeSet<>(store.permissions(id, "ADMIN"));
      assign(uuid(grants.getFirst()), form.permissions);
      this.grants.revoke(store.db.queryForObject("SELECT email FROM account WHERE id=?",String.class,bin(id)));
      store.audit(u.id(), "permissions.set", id, form.reason,
        prior.toString(), new java.util.TreeSet<>(form.permissions).toString());
      return Map.of("accountId", id);
    });
  }

  record Limit(@NotBlank @Size(max = 191) String reason, @Future @NotNull Instant expires) {}

  @PostMapping("/accounts/{id}/restrictions")
  Map<String, ?> restrict(
    BearerTokenAuthentication auth,
    @PathVariable UUID id,
    @Valid @RequestBody Limit form
  ) {
    var u = actor(auth);
    u.require("account.restrict");
    if (id.equals(u.id())) throw deny();
    return once(u.id(), form, () -> {
      var target = store.db.queryForList(
        "SELECT email FROM account WHERE id=? FOR UPDATE",
        String.class,
        bin(id)
      );
      check(target.size() == 1);
      var prior = store.db.queryForObject(
        "SELECT COUNT(*) FROM account_limit WHERE account_id=? AND expires>CURRENT_TIMESTAMP",
        Integer.class, bin(id));
      UUID ref = UUID.randomUUID();
      store.db.update(
        "INSERT INTO account_limit VALUES(?,?,?,?)",
        bin(ref),
        bin(id),
        form.reason,
        Timestamp.from(form.expires)
      );
      store.audit(u.id(), "account.restrict", id, form.reason,
        prior > 0 ? "RESTRICTED" : "UNRESTRICTED", "RESTRICTED");
      store.event(id, "Identity.Restricted.v1", Map.of("accountId", id, "restrictionId", ref));
      grants.revoke(target.getFirst());
      return Map.of("restrictionId", ref);
    });
  }

  @ResponseStatus(HttpStatus.ACCEPTED)
  @PostMapping("/files")
  Map<String, ?> upload(
    BearerTokenAuthentication auth,
    @RequestParam MultipartFile file,
    @RequestParam(defaultValue = "seller") String purpose
  ) throws IOException {
    var u = actor(auth);
    if (!u.role.equals("CITIZEN")) throw deny();
    check(purpose.equals("seller") || purpose.equals("image"));
    if (
      file.getSize() > (purpose.equals("seller") ? sellerLimit : imageLimit)
    ) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
    Guard.limit(u.id());
    byte[] bytes = file.getBytes();
    Guard.inspect(bytes,false);
    String mime = Documents.inspect(bytes);
    check(mime.equals(file.getContentType()));
    if (purpose.equals("image")) check(mime.startsWith("image/"));
    return once(u.id(), purpose + digest(bytes), () -> {
      UUID id = UUID.randomUUID();
      store.db.update(
        "INSERT INTO quarantine(id,owner_id,mime,object_key) VALUES(?,?,?,?)",
        bin(id),
        bin(u.id()),
        mime,
        vault.save(id,bytes)
      );
      store.audit(u.id(), "document.quarantine", id, null);
      return Map.of("fileId", id);
    });
  }

  record Seller(@NotNull UUID documentId) {}

  @PostMapping("/seller-applications")
  Map<String, ?> apply(BearerTokenAuthentication auth, @Valid @RequestBody Seller form) {
    var u = actor(auth);
    if (!u.role.equals("CITIZEN") || u.roles.contains("SELLER")) throw deny();
    return once(u.id(), form, () -> {
      if (
        store.db.queryForObject(
          "SELECT COUNT(*) FROM quarantine WHERE id=? AND owner_id=?",
          Integer.class,
          bin(form.documentId),
          bin(u.id())
        ) != 1
      ) throw deny();
      var id = UUID.randomUUID();
      store.db.update(
        "INSERT INTO seller_request(id,account_id,document_id,state,pending_account) VALUES(?,?,?,'PENDING',?)",
        bin(id),
        bin(u.id()),
        bin(form.documentId),
        bin(u.id())
      );
      store.audit(u.id(), "seller.apply", id, null);
      return Map.of("applicationId", id);
    });
  }

  @GetMapping(value="/seller-applications/{id}/document",produces="image/png")
  ResponseEntity<byte[]> document(BearerTokenAuthentication auth,@PathVariable UUID id,
      @RequestParam(defaultValue="1") int page) {
    var reviewer=actor(auth);
    reviewer.require("seller.review");
    var rows=store.db.query("""
      SELECT q.id,q.mime,q.object_key,q.content FROM seller_request s JOIN quarantine q
      ON q.id=s.document_id AND q.owner_id=s.account_id
      WHERE s.id=? AND s.state='PENDING' AND s.account_id<>?
      """,(r,i)->{
        var key=r.getString(3);
        byte[] data=key==null?r.getBytes(4):vault.load(uuid(r.getBytes(1)),key);
        return Documents.render(data,r.getString(2),page);
      },bin(id),bin(reviewer.id()));
    if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    store.audit(reviewer.id(),"document.view",id,null);
    return Guard.view(rows.getFirst());
  }

  record Pending(UUID applicationId, String email, UUID documentId) {}

  @GetMapping("/seller-applications")
  List<Pending> pending(
    BearerTokenAuthentication auth,
    @RequestParam(required = false) UUID cursor,
    @RequestParam(defaultValue = "20") int limit
  ) {
    check(limit >= 1 && limit <= 100);
    actor(auth).require("seller.review");
    return store.db.query(
      "SELECT s.id,a.email,s.document_id FROM seller_request s JOIN account a ON s.account_id=a.id WHERE state='PENDING' AND s.id>? ORDER BY s.id LIMIT ?",
      (r, i) -> new Pending(uuid(r.getBytes(1)), r.getString(2), uuid(r.getBytes(3))),
      bin(cursor == null ? PUBLIC : cursor),
      limit
    );
  }

  record Decision(
    @NotNull @Pattern(regexp = "APPROVE|REJECT") String decision,
    @NotBlank @Size(max = 191) String reason
  ) {}

  @PostMapping("/seller-applications/{id}/decisions")
  Map<String, ?> decide(
    BearerTokenAuthentication auth,
    @PathVariable UUID id,
    @Valid @RequestBody Decision form
  ) {
    var u = actor(auth);
    u.require("seller.review");
    return once(u.id(), form, () -> {
      var rows = store.db.queryForList(
        "SELECT account_id FROM seller_request WHERE id=? AND state='PENDING' FOR UPDATE",
        byte[].class,
        bin(id)
      );
      if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT);
      UUID applicant = uuid(rows.getFirst());
      if (u.id().equals(applicant)) throw deny();
      store.db.update(
        "UPDATE seller_request SET state=?,reviewer=?,reason=?,version=version+1,pending_account=NULL WHERE id=?",
        form.decision,
        bin(u.id()),
        form.reason,
        bin(id)
      );
      if (form.decision.equals("APPROVE")) store.grant(u.id(), applicant, "SELLER", form.reason);
      store.audit(u.id(), "seller." + form.decision, id, form.reason, "PENDING", form.decision);
      return Map.of("applicationId", id);
    });
  }

  record AdminSettings(Integer minimumLength){}
  record AdminChange(int revision,AdminSettings settings,String reason){}
  static final UUID POLICY_ID=new UUID(0,1);
  @GetMapping("/configuration")
  Map<String,?> policy(BearerTokenAuthentication auth){
   actor(auth).require("analytics.identity");
   var history=store.db.query("SELECT * FROM admin_policy ORDER BY revision DESC",(r,n)->Map.of("revision",r.getInt("revision"),"before",r.getInt("old_value"),"after",r.getInt("new_value"),"reason",r.getString("reason"),"actor",uuid(r.getBytes("actor")),"changed",r.getTimestamp("changed").toInstant()));
   return Map.of("id",POLICY_ID,"revision",history.size(),"value",passwords.requiredMinimum(),"history",history);
  }
  @PutMapping("/configuration/{id}")
  Map<String,?> policyChange(BearerTokenAuthentication auth, @PathVariable UUID id,@RequestBody AdminChange c){
   var u=actor(auth);u.require("analytics.identity");
   return once(u.id(),c,()->{
    check(POLICY_ID.equals(id)&&c.settings!=null&&c.settings.minimumLength!=null&&c.reason!=null&&Set.of("POLICY_REVIEW","CORRECTION","LOCAL_TEST").contains(c.reason));
    int v=c.settings.minimumLength;
    check(v>=passwords.minimum&&v<=64);
    check(c.revision==1+store.db.queryForObject("SELECT COALESCE(MAX(revision),0) FROM admin_policy",Integer.class));
    store.db.update("INSERT INTO admin_policy(revision,old_value,new_value,actor,reason) VALUES(?,?,?,?,?)",c.revision,passwords.requiredMinimum(),v,bin(u.id()),c.reason);
    store.audit(u.id(),"policy.change",id,c.reason);
    return Map.of("revision",c.revision);
   });
  }

 @GetMapping("/directory")
 Map<String,?> directory(BearerTokenAuthentication auth,@RequestParam(defaultValue="") String role,@RequestParam(defaultValue="0") int cursor){
 actor(auth).require("analytics.directory");
 check(cursor>=0&&Set.of("","ADMIN","WORKER","SELLER","CITIZEN").contains(role));
 var items=store.db.query("SELECT DISTINCT a.id,a.verified FROM account a JOIN role_grant g ON a.id=g.account_id WHERE (?='' OR g.role_name=?) ORDER BY a.id LIMIT 26 OFFSET ?",(r,n)->{
 var id=uuid(r.getBytes(1));return Map.of("accountId",id,"roles",store.roles(id),"verified",r.getTimestamp(2)!=null,"allowed",r.getTimestamp(2)!=null&&store.db.queryForObject("SELECT COUNT(*) FROM account_limit WHERE account_id=? AND expires>CURRENT_TIMESTAMP",Integer.class,bin(id))==0);
 },role,role,cursor);
 return Map.of("items",items.stream().limit(25).toList(),"more",items.size()>25);
 }
}
