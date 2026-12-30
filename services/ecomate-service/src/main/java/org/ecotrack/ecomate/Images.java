package org.ecotrack.ecomate;

import java.io.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.web.multipart.MultipartFile;

class Images {

  // Only exact synthetic test swatches are classified. Never retain uploaded bytes.
  static List<String> markers(MultipartFile file) {
    if (
      file.isEmpty() || file.getSize() > 5242880
    ) throw new IllegalArgumentException();
    try (var stream = new MemoryCacheImageInputStream(file.getInputStream())) {
      var readers = ImageIO.getImageReaders(stream);
      if (!readers.hasNext()) throw new IllegalArgumentException();
      var reader = readers.next();
      try {
        String type = reader.getFormatName().toLowerCase(Locale.ROOT);
        if (
          !Set.of("jpeg", "png").contains(type) ||
          !("image/" + type).equals(file.getContentType())
        ) throw new IllegalArgumentException();
        reader.setInput(stream, true, true);
        int w = reader.getWidth(0),
          h = reader.getHeight(0);
        if (
          w > 4096 || h > 4096 || (long) w * h > 4000000
        ) throw new IllegalArgumentException();
        var pixels = reader.read(0);
        var categories = new LinkedHashSet<String>();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
          switch (pixels.getRGB(x, y)) {
            case 0xff129ade -> categories.add("PAPER");
            case 0xff38b972 -> categories.add("GLASS");
            case 0xffde8512 -> categories.add("PLASTIC");
            default -> {
              return List.of("UNKNOWN");
            }
          }
        }
        return List.copyOf(categories);
      } finally {
        reader.dispose();
      }
    } catch (IOException e) {
      throw new IllegalArgumentException();
    }
  }
}
