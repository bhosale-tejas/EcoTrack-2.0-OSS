package org.ecotrack.media;

import java.io.*;
import java.nio.file.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.*;

public final class Vault {

  private final JdbcTemplate db;
  private final TransactionTemplate independent;
  private final Disk local;
  private final ObjectsPort active;
  private final String backend, expireSql;
  private final int days;
  private static final System.Logger log = System.getLogger(
    Vault.class.getName()
  );

  public Vault(
    JdbcTemplate db,
    TransactionTemplate tx,
    String service,
    String root,
    String expireSql
  ) {
    this(db, tx, new Disk(Path.of(root)), service, expireSql, System.getenv());
  }

  Vault(
    JdbcTemplate db,
    TransactionTemplate tx,
    Disk disk,
    String service,
    String expireSql,
    Map<String, String> env
  ) {
    this.db = db;
    this.local = disk;
    this.expireSql = expireSql;
    independent = new TransactionTemplate(tx.getTransactionManager());
    independent.setPropagationBehavior(
      TransactionTemplate.PROPAGATION_REQUIRES_NEW
    );
    days = Integer.parseInt(env.getOrDefault("MEDIA_UNATTACHED_DAYS", "0"));
    if (days < 0) throw new IllegalArgumentException();
    var mode = env.getOrDefault("MEDIA_STORE", "local");
    if (mode.equals("s3")) {
      var origin = env.get("MEDIA_S3_ENDPOINT");
      var bucket = env.get("MEDIA_S3_BUCKET");
      active = new S3(
        origin,
        bucket,
        service,
        env.get("MEDIA_S3_REGION"),
        env.get("MEDIA_S3_ACCESS_KEY"),
        env.get("MEDIA_S3_SECRET_KEY")
      );
      backend =
        "s3:" + S3.hash(S3.bytes(origin + "/" + bucket + "/" + service));
    } else if (mode.equals("local")) {
      active = disk;
      backend = "local";
    } else throw new IllegalArgumentException("Unknown media store");
  }

  private ObjectsPort resolve(String kind) {
    if (kind.equals("local")) return local;
    if (kind.equals(backend)) return active;
    throw Guard.unavailable();
  }

  public String save(UUID id, byte[] content) {
    if (
      !TransactionSynchronizationManager.isActualTransactionActive()
    ) throw new IllegalStateException();
    if (
      content.length == 0 || content.length > ObjectsPort.MAX
    ) throw new IllegalArgumentException();
    var key = UUID.randomUUID() + ".private";
    independent.executeWithoutResult(t ->
      db.update(
        "INSERT INTO media_journal(object_key,media_id,backend,checksum,phase,recorded) VALUES(?,?,?,?,'STAGED',?)",
        key,
        id.toString(),
        backend,
        S3.hash(content),
        Timestamp.from(Instant.now())
      )
    );
    if (
      db.update(
        "UPDATE media_journal SET phase='LINKED' WHERE object_key=? AND phase='STAGED'",
        key
      ) != 1
    ) throw Guard.unavailable();
    try {
      active.put(key, content);
      if (!Arrays.equals(content, active.get(key))) throw new IOException();
      return key;
    } catch (IOException error) {
      throw Guard.unavailable();
    }
  }

  public byte[] load(UUID id, String key) {
    try {
      if (
        key.startsWith("preview-") || key.startsWith("image-")
      ) return local.get(key);
      var rows = db.query(
        "SELECT backend,checksum FROM media_journal WHERE object_key=? AND media_id=? AND phase='LINKED'",
        (r, i) -> List.of(r.getString(1), r.getString(2)),
        key,
        id.toString()
      );
      if (rows.isEmpty()) throw Guard.unavailable();
      var row = rows.getFirst();
      var data = resolve(row.getFirst()).get(key);
      if (!S3.hash(data).equals(row.getLast())) throw Guard.unavailable();
      return data;
    } catch (IOException failure) {
      throw Guard.unavailable();
    }
  }

  @Scheduled(initialDelay = 60000, fixedDelay = 3600000)
  public void sweep() {
    Instant now = Instant.now();
    var keys = db.queryForList(
      """
      SELECT object_key FROM media_journal WHERE phase='REMOVING' OR (phase='STAGED' AND recorded<?)
      OR (phase='LINKED' AND ? > 0 AND recorded<?) ORDER BY recorded LIMIT 50
      """,
      String.class,
      Timestamp.from(now.minusSeconds(86400)),
      days,
      Timestamp.from(now.minus(Duration.ofDays(days)))
    );
    for (String key : keys)
      try {
        String kind = independent.execute(t -> {
          var rows = db.query(
            "SELECT phase,media_id,backend FROM media_journal WHERE object_key=? FOR UPDATE",
            (r, i) -> List.of(r.getString(1), r.getString(2), r.getString(3)),
            key
          );
          var row = rows.getFirst();
          if (row.getFirst().equals("DELETED")) return null;
          if (row.getFirst().equals("LINKED")) {
            var id = UUID.fromString(row.get(1));
            var bytes = java.nio.ByteBuffer.allocate(16)
              .putLong(id.getMostSignificantBits())
              .putLong(id.getLeastSignificantBits())
              .array();
            if (days == 0 || db.update(expireSql, bytes, key) != 1) {
              db.update(
                "UPDATE media_journal SET recorded=? WHERE object_key=?",
                Timestamp.from(now),
                key
              );
              return null;
            }
          }
          db.update(
            "UPDATE media_journal SET phase='REMOVING' WHERE object_key=?",
            key
          );
          return row.get(2);
        });
        if (kind == null) continue;
        resolve(kind).delete(key);
        db.update(
          "UPDATE media_journal SET phase='DELETED',removed=? WHERE object_key=?",
          Timestamp.from(Instant.now()),
          key
        );
      } catch (IOException | RuntimeException failure) {
        log.log(
          System.Logger.Level.WARNING,
          "Media cleanup pending for " + S3.hash(S3.bytes(key)).substring(0, 16)
        );
      }
  }
}
