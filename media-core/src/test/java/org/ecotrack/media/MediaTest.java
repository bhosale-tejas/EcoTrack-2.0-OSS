package org.ecotrack.media;

import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class MediaTest {

  @TempDir
  Path root;

  @Test
  void scannerAndQuarantine() throws Exception {
    var data = "synthetic".getBytes();
    assertEquals(
      503,
      assertThrows(ResponseStatusException.class, () ->
        Guard.scan(data, true, "local", 0)
      )
        .getStatusCode()
        .value()
    );
    for (String reply : List.of(
      "stream: OK",
      "stream: fixture FOUND",
      "stream: ERROR",
      ""
    )) {
      try (
        var listener = new ServerSocket(
          0,
          1,
          InetAddress.getByName("127.0.0.1")
        );
        var exec = Executors.newVirtualThreadPerTaskExecutor()
      ) {
        listener.setSoTimeout(4000);
        var probe = exec.submit(() -> {
          try (var connection = listener.accept()) {
            var in = new DataInputStream(connection.getInputStream());
            assertEquals("zINSTREAM\0", new String(in.readNBytes(10)));
            assertArrayEquals(data, in.readNBytes(in.readInt()));
            assertEquals(0, in.readInt());
            if (!reply.isEmpty()) connection
              .getOutputStream()
              .write((reply + "\0").getBytes());
          }
          return true;
        });
        if (reply.endsWith(" OK")) Guard.scan(
          data,
          true,
          "clamd",
          listener.getLocalPort()
        );
        else assertEquals(
          reply.endsWith("FOUND") ? 415 : 503,
          assertThrows(ResponseStatusException.class, () ->
            Guard.scan(data, true, "clamd", listener.getLocalPort())
          )
            .getStatusCode()
            .value()
        );
        assertTrue(probe.get());
      }
    }
  }

  @Test
  void metadataAndBudget() throws Exception {
    var raw = new ByteArrayOutputStream();
    javax.imageio.ImageIO.write(
      new java.awt.image.BufferedImage(2, 2, 1),
      "png",
      raw
    );
    raw.write("private trailing metadata".getBytes());
    assertFalse(
      new String(
        Guard.preview(raw.toByteArray(), "image/png", false),
        java.nio.charset.StandardCharsets.ISO_8859_1
      ).contains("private")
    );
    assertThrows(IllegalArgumentException.class, () ->
      Guard.preview(raw.toByteArray(), "image/jpeg", false)
    );
    assertThrows(IllegalArgumentException.class, () ->
      Guard.preview("<svg/>".getBytes(), "image/png", false)
    );
    var id = UUID.randomUUID();
    for (int i = 0; i < 30; i++) Guard.limit(id);
    assertThrows(ResponseStatusException.class, () -> Guard.limit(id));
    Guard.limit(UUID.randomUUID());
  }

  @Test
  void privateStorageRecovery() throws Exception {
    var ds = new DriverManagerDataSource(
      "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
      "sa",
      ""
    );
    var db = new JdbcTemplate(ds);
    var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    db.execute(
      "CREATE TABLE media_journal(object_key VARCHAR(191) PRIMARY KEY,media_id VARCHAR(36),backend VARCHAR(80),checksum CHAR(64),phase VARCHAR(12),recorded TIMESTAMP,removed TIMESTAMP)"
    );
    db.execute(
      "CREATE TABLE fixture(id BINARY(16),object_key VARCHAR(191),attached BOOLEAN)"
    );
    var disk = new Disk(root.resolve("private"));
    var vault = new Vault(
      db,
      tx,
      disk,
      "community",
      "DELETE FROM fixture WHERE id=? AND object_key=? AND attached=false",
      Map.of("MEDIA_UNATTACHED_DAYS", "7")
    );
    byte[] content = { 1, 2, 3 };
    var id = UUID.randomUUID();
    String key = tx.execute(t -> vault.save(id, content));
    assertArrayEquals(content, vault.load(id, key));
    assertThrows(ResponseStatusException.class, () ->
      vault.load(UUID.randomUUID(), key)
    );
    assertThrows(IOException.class, () -> disk.get("../other"));
    var file = disk.safe(key);
    Files.write(file, new byte[] { 9 });
    assertThrows(ResponseStatusException.class, () -> vault.load(id, key));
    Files.write(file, content);
    assertArrayEquals(content, vault.load(id, key));
    var orphan = tx.execute(t -> {
      var k = vault.save(UUID.randomUUID(), content);
      t.setRollbackOnly();
      return k;
    });
    var binary = java.nio.ByteBuffer.allocate(16)
      .putLong(id.getMostSignificantBits())
      .putLong(id.getLeastSignificantBits())
      .array();
    db.update("INSERT INTO fixture VALUES(?,?,true)", binary, key);
    db.update("UPDATE media_journal SET recorded='2000-01-01'");
    vault.sweep();
    assertFalse(Files.exists(disk.safe(orphan)));
    assertTrue(Files.exists(file));
    db.update("UPDATE fixture SET attached=false");
    db.update("UPDATE media_journal SET recorded='2000-01-01'");
    vault.sweep();
    vault.sweep();
    assertFalse(Files.exists(file));
    assertEquals(
      2,
      db.queryForObject(
        "SELECT COUNT(*) FROM media_journal WHERE phase='DELETED'",
        Integer.class
      )
    );
  }

  @Test
  void signedRequest() throws Exception {
    var s3 = new S3(
      "https://objects.invalid",
      "bucket",
      "civic",
      "us-east-1",
      "fixture",
      "synthetic"
    );
    var key = UUID.randomUUID() + ".private";
    var req = s3.request("PUT", key, new byte[] { 1 }, Instant.EPOCH);
    assertEquals("/bucket/civic/" + key, req.uri().getPath());
    var auth = req.headers().firstValue("Authorization").orElseThrow();
    assertTrue(auth.contains("19700101/us-east-1/s3/aws4_request"));
    assertFalse(auth.contains("synthetic"));
    assertThrows(IOException.class, () ->
      s3.request("GET", "../private", new byte[0], Instant.EPOCH)
    );
    assertThrows(IllegalArgumentException.class, () ->
      new S3(
        "http://objects.invalid",
        "bucket",
        "civic",
        "us-east-1",
        "fixture",
        "synthetic"
      )
    );
  }
}
