package org.ecotrack.civic;

import static org.ecotrack.civic.Store.*;

import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.ecotrack.media.Guard;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@Service
class Evidence {

  private final org.ecotrack.media.Vault vault;

  private final Store store;

  Evidence(Store store, org.ecotrack.media.Vault vault) {
    this.vault = vault;
    this.store = store;
  }

  Map<String, ?> upload(Access.Actor a, MultipartFile file) throws IOException {
    if (
      file.getSize() > store.policy.imageBytes()
    ) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
    Guard.limit(a.id());
    var bytes = file.getBytes();
    Guard.inspect(bytes, false);
    var hash = digest(bytes);
    String type = file.getContentType();
    check("image/jpeg".equals(type) || "image/png".equals(type));
    try (
      var input = new MemoryCacheImageInputStream(
        new ByteArrayInputStream(bytes)
      )
    ) {
      var readers = ImageIO.getImageReaders(input);
      check(readers.hasNext());
      var reader = readers.next();
      try {
        check(type.equalsIgnoreCase("image/" + reader.getFormatName()));
        reader.setInput(input, true, true);
        check(
          reader.getWidth(0) <= 8192 &&
            reader.getHeight(0) <= 8192 &&
            (long) reader.getWidth(0) * reader.getHeight(0) <= 12000000L
        );
        check(reader.read(0) != null);
      } finally {
        reader.dispose();
      }
    } catch (IOException | IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
    return store.once(a, List.of(hash, type), () -> {
      UUID id = UUID.randomUUID();
      store.db.update(
        "INSERT INTO evidence(id,actor,kind,digest,media,object_key) VALUES(?,?,'QUARANTINED',?,?,?)",
        bin(id),
        bin(a.id()),
        hash,
        type,
        vault.save(id, bytes)
      );
      store.audit(a.id(), "upload", id, null);
      return Map.of("fileId", id);
    });
  }

  org.springframework.http.ResponseEntity<byte[]> preview(
    UUID complaint,
    UUID file,
    UUID actor
  ) {
    var rows = store.db.query(
      "SELECT object_key,media,digest FROM evidence WHERE id=? AND complaint_id=?",
      (r, i) -> {
        var bytes = vault.load(file, r.getString(1));
        if (!digest(bytes).equals(r.getString(3))) throw Guard.unavailable();
        return Guard.preview(bytes, r.getString(2), true);
      },
      bin(file),
      bin(complaint)
    );
    visible(!rows.isEmpty());
    store.audit(actor, "evidence.view", file, null);
    return Guard.view(rows.getFirst());
  }

  void attach(
    List<UUID> files,
    UUID actor,
    UUID complaint,
    UUID assignment,
    String kind
  ) {
    if (kind.equals("REPORT") && files == null) return;
    check(
      files != null &&
        files.size() <= 10 &&
        (kind.equals("REPORT") || !files.isEmpty())
    );
    for (UUID file : files) {
      check(file != null);
      var hashes = store.db.queryForList(
        "SELECT digest FROM evidence WHERE id=? AND actor=? AND complaint_id IS NULL",
        String.class,
        bin(file),
        bin(actor)
      );
      visible(!hashes.isEmpty());
      if (assignment != null) check(
        store.db.queryForObject(
          "SELECT COUNT(*) FROM evidence WHERE assignment_id=? AND digest=?",
          Integer.class,
          bin(assignment),
          hashes.getFirst()
        ) == 0
      );
      state(
        store.db.update(
          "UPDATE evidence SET complaint_id=?,assignment_id=?,kind=? WHERE id=? AND complaint_id IS NULL",
          bin(complaint),
          assignment == null ? null : bin(assignment),
          kind,
          bin(file)
        ) == 1
      );
    }
  }
}
