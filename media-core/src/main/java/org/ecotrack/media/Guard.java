package org.ecotrack.media;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.time.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.*;
import org.springframework.http.*;
import org.springframework.web.server.ResponseStatusException;

public final class Guard {

  private static final Map<UUID, Integer> requests = new HashMap<>();
  private static long minute;

  public static synchronized void limit(UUID user) {
    long current = Instant.now().getEpochSecond() / 60;
    if (current != minute) {
      minute = current;
      requests.clear();
    }
    if (
      requests.size() >= 10000 || requests.merge(user, 1, Integer::sum) > 30
    ) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
  }

  private static final java.util.concurrent.Semaphore slots =
    new java.util.concurrent.Semaphore(4);

  public static void inspect(byte[] data, boolean privateView) {
    scan(
      data,
      privateView,
      System.getenv().getOrDefault("MEDIA_SCAN", "local"),
      Integer.parseInt(System.getenv().getOrDefault("MEDIA_CLAMD_PORT", "3310"))
    );
  }

  static void scan(byte[] data, boolean required, String mode, int port) {
    if (
      data.length == 0 || data.length > ObjectsPort.MAX
    ) throw new IllegalArgumentException();
    if (
      mode.equals("local") &&
      !required &&
      !"s3".equals(System.getenv("MEDIA_STORE"))
    ) return;
    if (!mode.equals("clamd") || !slots.tryAcquire()) throw unavailable();
    try (var socket = new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1", port), 1500);
      socket.setSoTimeout(5000);
      try (
        var timer =
          java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
      ) {
        var alarm = timer.schedule(
          () -> {
            try {
              socket.close();
            } catch (IOException ignored) {}
          },
          8,
          java.util.concurrent.TimeUnit.SECONDS
        );
        try {
          var out = new DataOutputStream(socket.getOutputStream());
          out.writeBytes("zINSTREAM\0");
          for (int offset = 0; offset < data.length; offset += 32768) {
            int size = Math.min(32768, data.length - offset);
            out.writeInt(size);
            out.write(data, offset, size);
          }
          out.writeInt(0);
          out.flush();
          var input = socket.getInputStream();
          var reply = new StringBuilder();
          for (int i = 0; i < 512; i++) {
            int b = input.read();
            if (b < 0) break;
            if (b == 0) {
              if (reply.toString().equals("stream: OK")) return;
              if (
                reply.toString().endsWith(" FOUND")
              ) throw new ResponseStatusException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE
              );
              break;
            }
            reply.append((char) b);
          }
          throw unavailable();
        } finally {
          alarm.cancel(false);
        }
      }
    } catch (IOException failure) {
      throw unavailable();
    } finally {
      slots.release();
    }
  }

  public static ResponseStatusException unavailable() {
    return new ResponseStatusException(
      HttpStatus.SERVICE_UNAVAILABLE,
      "Media unavailable"
    );
  }

  public static byte[] png(BufferedImage source) {
    int w = source.getWidth(),
      h = source.getHeight();
    double scale = Math.min(1, 1600d / Math.max(w, h));
    var clean = new BufferedImage(
      Math.max(1, (int) (w * scale)),
      Math.max(1, (int) (h * scale)),
      BufferedImage.TYPE_INT_ARGB
    );
    var g = clean.createGraphics();
    try {
      g.drawImage(source, 0, 0, clean.getWidth(), clean.getHeight(), null);
    } finally {
      g.dispose();
    }
    var out = new ByteArrayOutputStream();
    try (var stream = new MemoryCacheImageOutputStream(out)) {
      if (!ImageIO.write(clean, "png", stream)) throw new IOException();
    } catch (IOException e) {
      throw new IllegalArgumentException();
    }
    return out.toByteArray();
  }

  public static byte[] preview(byte[] data, String mime, boolean privateView) {
    inspect(data, privateView);
    try (
      var in = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))
    ) {
      var readers = ImageIO.getImageReaders(in);
      if (!readers.hasNext()) throw new IllegalArgumentException();
      var reader = readers.next();
      try {
        if (
          !Set.of("image/png", "image/jpeg").contains(mime) ||
          !mime.equalsIgnoreCase("image/" + reader.getFormatName())
        ) throw new IllegalArgumentException();
        reader.setInput(in, true, true);
        int w = reader.getWidth(0),
          h = reader.getHeight(0);
        if (
          w > 8192 || h > 8192 || (long) w * h > 16000000
        ) throw new IllegalArgumentException();
        return png(reader.read(0));
      } finally {
        reader.dispose();
      }
    } catch (IOException invalid) {
      throw new IllegalArgumentException();
    }
  }

  public static ResponseEntity<byte[]> view(byte[] png) {
    return ResponseEntity.ok()
      .contentType(MediaType.IMAGE_PNG)
      .cacheControl(CacheControl.noStore())
      .header("X-Content-Type-Options", "nosniff")
      .header("Content-Security-Policy", "default-src 'none'")
      .body(png);
  }
}
