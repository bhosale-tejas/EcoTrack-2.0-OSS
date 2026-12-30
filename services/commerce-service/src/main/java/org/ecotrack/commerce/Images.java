package org.ecotrack.commerce;

import static org.ecotrack.commerce.Store.*;

import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.ecotrack.media.Guard;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/commerce/files")
@Transactional
class Images {

  private final org.ecotrack.media.Vault vault;

  private final Access access;
  private final Store store;

  Images(Access access, Store store, org.ecotrack.media.Vault vault) {
    this.vault = vault;
    this.access = access;
    this.store = store;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.ACCEPTED)
  Map<String, ?> add(@RequestParam MultipartFile file) throws IOException {
    var a = access.actor();
    a.require("SELLER");
    Guard.limit(a.id());
    check(file.getSize() <= 5242880);
    var bytes = file.getBytes();
    Guard.inspect(bytes, false);
    var type = file.getContentType();
    check("image/png".equals(type) || "image/jpeg".equals(type));
    var sanitized = new ByteArrayOutputStream();
    try (
      var stream = new MemoryCacheImageInputStream(
        new ByteArrayInputStream(bytes)
      )
    ) {
      var readers = ImageIO.getImageReaders(stream);
      check(readers.hasNext());
      var reader = readers.next();
      try {
        check(type.equalsIgnoreCase("image/" + reader.getFormatName()));
        reader.setInput(stream, true, true);
        check(
          reader.getWidth(0) <= 8192 &&
            reader.getHeight(0) <= 8192 &&
            (long) reader.getWidth(0) * reader.getHeight(0) <= 6000000
        );
        var image = reader.read(0);
        int w = image.getWidth(),
          h = image.getHeight();
        double ratio = Math.min(1, 1024.0 / Math.max(w, h));
        var preview = new java.awt.image.BufferedImage(
          Math.max(1, (int) (w * ratio)),
          Math.max(1, (int) (h * ratio)),
          java.awt.image.BufferedImage.TYPE_INT_ARGB
        );
        var graphics = preview.createGraphics();
        try {
          graphics.drawImage(
            image,
            0,
            0,
            preview.getWidth(),
            preview.getHeight(),
            null
          );
        } finally {
          graphics.dispose();
        }
        check(ImageIO.write(preview, "png", sanitized));
      } finally {
        reader.dispose();
      }
    } catch (IOException e) {
      throw new IllegalArgumentException();
    }
    String hash = digest(bytes);
    return store.once(a, hash, () -> {
      var id = UUID.randomUUID();
      store.db.update(
        "INSERT INTO product_image(id,seller,object_key,digest) VALUES(?,?,?,?)",
        bin(id),
        bin(a.id()),
        vault.save(id, sanitized.toByteArray()),
        hash
      );
      store.audit(a.id(), "image.preview", id, null);
      return Map.of("fileId", id);
    });
  }

  @GetMapping(value = "/{id}", produces = "image/png")
  ResponseEntity<byte[]> preview(@PathVariable UUID id) throws IOException {
    var a = access.actor();
    boolean seller = a.role().equals("SELLER");
    if (!seller) a.require("CITIZEN");
    var rows = store.db.queryForList(
      "SELECT i.object_key FROM product_image i LEFT JOIN product p ON i.product_id=p.id WHERE i.id=? AND " +
        (seller ? "i.seller=?" : "p.archived=FALSE"),
      String.class,
      seller ? new Object[] { bin(id), bin(a.id()) } : new Object[] { bin(id) }
    );
    visible(!rows.isEmpty());
    return Guard.view(
      Guard.preview(vault.load(id, rows.getFirst()), "image/png", false)
    );
  }
}
