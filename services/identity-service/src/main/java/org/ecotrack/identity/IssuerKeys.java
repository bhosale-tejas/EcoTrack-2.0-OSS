package org.ecotrack.identity;

import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
final class IssuerKeys {

  final JWKSet keys;
  final RSAKey active;
  final javax.crypto.SecretKey factorKey;

  IssuerKeys(
    @Value("${IAM_KEY_DIR:./target/issuer-private}") Path root
  ) throws Exception {
    boolean posix = root
      .getFileSystem()
      .supportedFileAttributeViews()
      .contains("posix");
    if (posix) Files.createDirectories(
      root,
      PosixFilePermissions.asFileAttribute(
        PosixFilePermissions.fromString("rwx------")
      )
    );
    if (
      !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) ||
      !root.toAbsolutePath().normalize().equals(root.toRealPath())
    ) throw new IllegalStateException("Private issuer directory required");
    if (
      posix &&
      Files.getPosixFilePermissions(root)
        .stream()
        .anyMatch(p -> !p.name().startsWith("OWNER_"))
    ) throw new IllegalStateException("Issuer directory permissions");
    var signing = root.resolve("issuer.jwks");
    var factors = root.resolve("factor.aes");
    if (Files.notExists(signing) && Files.notExists(factors)) {
      var key = new RSAKeyGenerator(3072)
        .keyID(UUID.randomUUID().toString())
        .generate();
      var kg = javax.crypto.KeyGenerator.getInstance("AES");
      kg.init(256);
      Files.write(
        factors,
        kg.generateKey().getEncoded(),
        StandardOpenOption.CREATE_NEW
      );
      Files.writeString(
        signing,
        new JWKSet(key).toString(false),
        StandardOpenOption.CREATE_NEW
      );
    }
    for (Path p : List.of(signing, factors))
      if (
        !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)
      ) throw new IllegalStateException("Incomplete issuer keys");
    try {
      keys = JWKSet.parse(Files.readString(signing));
      var seen = new HashSet<String>();
      for (var k : keys.getKeys())
        if (
          !(k instanceof RSAKey rsa) ||
          rsa.size() < 2048 ||
          k.getKeyID() == null ||
          k.getKeyID().isBlank() ||
          !seen.add(k.getKeyID())
        ) throw new IllegalArgumentException();
      var privateKeys = keys.getKeys().stream().filter(JWK::isPrivate).toList();
      if (privateKeys.size() != 1) throw new IllegalArgumentException();
      active = (RSAKey) privateKeys.getFirst();
      var sig = java.security.Signature.getInstance("SHA256withRSA");
      sig.initSign(active.toPrivateKey());
      byte[] proof = sig.sign();
      sig.initVerify(active.toPublicKey());
      if (!sig.verify(proof)) throw new IllegalArgumentException();
      byte[] material = Files.readAllBytes(factors);
      if (material.length != 32) throw new IllegalArgumentException();
      factorKey = new javax.crypto.spec.SecretKeySpec(material, "AES");
    } catch (Exception invalid) {
      throw new IllegalStateException("Invalid issuer keys");
    }
  }
}
