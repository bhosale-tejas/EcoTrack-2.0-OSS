package org.ecotrack.ecomate;

import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Only explicitly allowlisted synthetic fixtures. No persistent file store or metadata.
@Component
class SyntheticImages {

  private record Image(byte[] bytes, long expires) {}

  private final Map<UUID, Image> cache = new HashMap<>();

  @Scheduled(fixedDelay = 60000)
  synchronized void purge() {
    cache.values().removeIf(i -> i.expires() <= System.nanoTime());
  }

  synchronized void put(UUID id, byte[] raw, Adapters adapters) {
    Store.check(adapters.fixtures.contains(Store.digest(raw)));
    purge();
    Store.state(cache.size() < 24);
    try {
      var source = ImageIO.read(
        new MemoryCacheImageInputStream(new ByteArrayInputStream(raw))
      );
      double scale = Math.min(
        1d,
        512d / Math.max(source.getWidth(), source.getHeight())
      );
      var target = new java.awt.image.BufferedImage(
        Math.max(1, (int) (scale * source.getWidth())),
        Math.max(1, (int) (scale * source.getHeight())),
        java.awt.image.BufferedImage.TYPE_INT_RGB
      );
      var g = target.createGraphics();
      try {
        g.drawImage(source, 0, 0, target.getWidth(), target.getHeight(), null);
      } finally {
        g.dispose();
      }
      var bytes = new ByteArrayOutputStream();
      try (var stream = new MemoryCacheImageOutputStream(bytes)) {
        Store.state(ImageIO.write(target, "png", stream));
      }
      cache.put(
        id,
        new Image(bytes.toByteArray(), System.nanoTime() + 600_000_000_000L)
      );
    } catch (IOException e) {
      throw new IllegalArgumentException();
    }
  }

  synchronized byte[] read(UUID id) {
    purge();
    Store.visible(cache.containsKey(id));
    return cache.get(id).bytes();
  }

  synchronized void discard(UUID id) {
    cache.remove(id);
  }
}
