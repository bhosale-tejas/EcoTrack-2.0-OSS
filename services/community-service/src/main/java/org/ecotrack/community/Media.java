package org.ecotrack.community;

import static org.ecotrack.community.Space.*;
import static org.ecotrack.community.Store.*;

import java.io.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.ecotrack.media.Guard;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/community/files")
@Transactional
class Media {

  private final org.ecotrack.media.Vault vault;

  private final Space s;

  Media(Space s, org.ecotrack.media.Vault vault) {
    this.vault = vault;
    this.s = s;
  }

  static void attach(
    JdbcTemplate db,
    UUID owner,
    List<UUID> ids,
    UUID post,
    UUID person
  ) {
    check(
      ids != null &&
        ids.size() <= 4 &&
        (person == null || !ids.isEmpty()) &&
        new HashSet<>(ids).size() == ids.size()
    );
    for (var id : ids) {
      check(id != null);
      visible(
        db.update(
          "UPDATE media SET post_id=?,participant_id=? WHERE id=? AND author=? AND post_id IS NULL AND participant_id IS NULL",
          key(post),
          key(person),
          bin(id),
          bin(owner)
        ) == 1
      );
    }
  }

  static byte[] sanitize(MultipartFile file) {
    check(!file.isEmpty() && file.getSize() <= 5242880);
    try (var stream = new MemoryCacheImageInputStream(file.getInputStream())) {
      var readers = ImageIO.getImageReaders(stream);
      check(readers.hasNext());
      var reader = readers.next();
      try {
        var type = reader.getFormatName().toLowerCase(Locale.ROOT);
        check(
          Set.of("png", "jpeg").contains(type) &&
            ("image/" + type).equals(file.getContentType())
        );
        reader.setInput(stream, true, true);
        int w = reader.getWidth(0),
          h = reader.getHeight(0);
        check(w <= 4096 && h <= 4096 && (long) w * h <= 4000000);
        var out = new ByteArrayOutputStream();
        check(
          ImageIO.write(reader.read(0), "png", out) && out.size() <= 5242880
        );
        return out.toByteArray();
      } finally {
        reader.dispose();
      }
    } catch (IOException e) {
      throw new IllegalArgumentException();
    }
  }

  @PostMapping
  @ResponseStatus(HttpStatus.ACCEPTED)
  Map<String, ?> upload(@RequestParam MultipartFile file) {
    var actor = s.citizen();
    Guard.limit(actor);
    try {
      Guard.inspect(file.getBytes(), false);
    } catch (IOException ex) {
      throw Guard.unavailable();
    }
    var data = sanitize(file);
    return s.write(digest(data), () -> {
      var id = UUID.randomUUID();
      s.db.update(
        "INSERT INTO media(id,author,object_key) VALUES(?,?,?)",
        bin(id),
        bin(actor),
        vault.save(id, data)
      );
      s.audit(id, "media.upload", "Sanitized PNG");
      return Map.of("fileId", id);
    });
  }

  @GetMapping("/{id}")
  ResponseEntity<byte[]> download(@PathVariable UUID id) {
    var actor = s.citizen();
    var row = s.row(
      "SELECT author,post_id,participant_id,object_key FROM media WHERE id=?",
      bin(id)
    );
    var post = ref(row, "post_id");
    visible(row.get("participant_id") == null);
    if (post == null) visible(actor.equals(ref(row, "author")));
    else s.view(post);
    var key = (String) row.get("object_key");
    var bytes =
      key == null
        ? s.db.queryForObject(
            "SELECT content FROM media WHERE id=?",
            byte[].class,
            bin(id)
          )
        : vault.load(id, key);
    return Guard.view(Guard.preview(bytes, "image/png", false));
  }
}
