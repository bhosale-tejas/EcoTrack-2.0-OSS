package org.ecotrack.identity;

import static org.ecotrack.identity.Accounts.*;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.*;

@Service
class Credentials {

  final Accounts store;
  final PasswordEncoder encoder;
  private final SecureRandom rng = new SecureRandom();

  @Value("${iam.minimum}")
  int minimum;

  @Value("${iam.verification}")
  Duration verification;

  @Value("${iam.reset}")
  Duration reset;

  @Value("${iam.mail-dir}")
  Path mail;

  @Value("${iam.blocklist:}")
  String blocklist;

  Credentials(Accounts store, PasswordEncoder encoder) {
    this.store = store;
    this.encoder = encoder;
  }

  int requiredMinimum(){return store.db.queryForObject("SELECT COALESCE((SELECT new_value FROM admin_policy ORDER BY revision DESC LIMIT 1),?)", Integer.class, minimum);}
  private static final Set<String> DENIED = loadDenied();

  private static Set<String> loadDenied() {
    try (
      var reader = new BufferedReader(
        new InputStreamReader(Credentials.class.getResourceAsStream("/denied.sha256"))
      )
    ) {
      return Set.copyOf(reader.lines().toList());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  String encode(String password) {
    check(
      password != null &&
        password.codePointCount(0, password.length()) >= requiredMinimum() &&
        password.length() <= 1024
    );
    var lower = java.text.Normalizer.normalize(password,java.text.Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).strip();
    check(lower.codePoints().distinct().limit(5).count()>=5);
    var compact=lower.replaceAll("[^a-z0-9]","").replace('0','o').replace('4','a').replace('3','e').replace('5','s');
    check(!compact.matches("(ecotrack|password|administrator|changeme|qwerty|welcome|letmein|admin)([0-9oesa]*|password[0-9oesa]*)"));
    check(!DENIED.contains(hash(lower)));
    check(
      !lower.matches("(password|qwerty|letmein|iloveyou|welcome|admin|1234567890|abc123)[\\W_0-9]*") &&
        !lower.matches("(?s)(.{1,8})\\1+") &&
        !lower.equals("correct horse battery staple")
    );
    check(
      !Set.of(
        "thisisapassword",
        "thisismypassword",
        "trustno1trustno1",
        "mysecretpassword",
        "passwordpassword",
        "qwertyuiopasdfghjkl",
        "123456789abcdef",
        "letmeinplease123",
        "changemechangeme",
        "administrator123",
        "iloveyouforever"
      ).contains(lower)
    );
    if (!blocklist.isBlank()) {
      try (var lines = Files.lines(Path.of(blocklist))) {
        check(lines.noneMatch(lower::equalsIgnoreCase));
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }
    return encoder.encode(password);
  }

  UUID issue(UUID account, String email, String kind) {
    var bytes = new byte[32];
    rng.nextBytes(bytes);
    String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    UUID id = UUID.randomUUID();
    store.db.update(
      "INSERT INTO challenge VALUES(?,?,?,?,?,?,NULL)",
      bin(id),
      account == null ? null : bin(account),
      email,
      kind,
      hash(secret),
      Timestamp.from(Instant.now().plus(kind.equals("RESET") ? reset : verification))
    );
    TransactionSynchronizationManager.registerSynchronization(
      new TransactionSynchronization() {
        public void afterCommit() {
          try {
            Path file;
            if (mail.getFileSystem().supportedFileAttributeViews().contains("posix")) {
              Files.createDirectories(
                mail,
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
              );
              file = Files.createFile(
                mail.resolve(id + ".txt"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
              );
            } else {
              // The Windows launcher provisions an owner-only NTFS directory before startup.
              if (!Files.isDirectory(mail, LinkOption.NOFOLLOW_LINKS) ||
                  !Files.getFileStore(mail).supportsFileAttributeView("acl")) {
                throw new IOException("Private local directory required");
              }
              file = Files.createFile(mail.resolve(id + ".txt"));
            }
            Files.writeString(file, email + "\n" + kind + "\n" + secret + "\n");
          } catch (IOException ex) {
            throw new UncheckedIOException(ex);
          }
        }
      }
    );
    return id;
  }

  record Challenge(UUID account, String email) {}

  Challenge consume(String token, String kind) {
    var key = hash(token);
    int changed = store.db.update(
      "UPDATE challenge SET used_at=? WHERE digest=? AND purpose=? AND used_at IS NULL AND expires>?",
      Timestamp.from(Instant.now()),
      key,
      kind,
      Timestamp.from(Instant.now())
    );
    check(changed == 1);
    return store.db.queryForObject(
      "SELECT account_id,email FROM challenge WHERE digest=?",
      (r, i) -> new Challenge(r.getBytes(1) == null ? null : uuid(r.getBytes(1)), r.getString(2)),
      key
    );
  }
}
