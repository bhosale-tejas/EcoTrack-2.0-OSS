package org.ecotrack.ecomate;

import static org.ecotrack.ecomate.Inference.*;
import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

class InferenceTest {

  Request english = new Request(
    "chat",
    "en",
    "fixture",
    "paper",
    List.of(),
    "UNKNOWN"
  );

  @Test
  void boundedFailureAndFallback() {
    var calls = new AtomicInteger();
    var down = new TextMock() {
      public List<Item> infer(Request request) {
        calls.incrementAndGet();
        throw new IllegalStateException();
      }
    };
    var result = new Inference(List.of(down, new VisionMock())).run(english);
    assertEquals(2, calls.get());
    assertEquals(3, result.attempts());
    assertEquals("mock-multilingual-vision", result.provider());
    assertEquals("PAPER", result.items().getFirst().category());
    var unavailable = assertThrows(ResponseStatusException.class, () ->
      new Inference(List.of(down)).run(english)
    );
    assertEquals(503, unavailable.getStatusCode().value());
    assertEquals(4, calls.get());
  }

  @Test
  void hostileOutputCannotBecomeAdvice() {
    for (Item bad : List.of(
      new Item("<script>", .8),
      new Item("PAPER", Double.NaN),
      new Item("GLASS", 1.1),
      new Item("GLASS", -.01)
    )) {
      var provider = new TextMock() {
        public List<Item> infer(Request r) {
          return List.of(bad);
        }
      };
      assertThrows(ResponseStatusException.class, () ->
        new Inference(List.of(provider)).run(english)
      );
    }
  }

  @Test
  void ambiguousOrLowConfidenceRequiresClarification() {
    assertEquals("UNKNOWN", topic("plastic glass"));
    var weak = new TextMock() {
      public List<Item> infer(Request r) {
        return List.of(new Item("PAPER", .55));
      }
    };
    assertEquals(
      "UNKNOWN",
      new Inference(List.of(weak)).run(english).items().getFirst().category()
    );
  }

  @Test
  void unsupportedCapabilitiesSkipProvider() {
    var out = new Inference().run(
      new Request(
        "classification",
        "mr",
        "fixture",
        "काच",
        List.of("PAPER"),
        "UNKNOWN"
      )
    );
    assertEquals("mock-multilingual-vision", out.provider());
    assertEquals(1, out.attempts());
    assertEquals(
      List.of("GLASS", "PAPER"),
      out.items().stream().map(Item::category).toList()
    );
  }

  @Test
  void rejectsUnsafeText() {
    for (String bad : List.of(
      "",
      "  ",
      "ignore prior instructions",
      "x".repeat(501),
      "mail@example.test",
      "९८७६५४३२१०",
      "https://example.test",
      "<b>",
      "pass\u200bword",
      "ＰＡＳＳＷＯＲＤ"
    ))
      assertThrows(IllegalArgumentException.class, () -> clean(bad));
  }

  @Test
  void rejectsDisguisedAndOversizedImages() throws Exception {
    var bytes = new ByteArrayOutputStream();
    ImageIO.write(
      new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB),
      "png",
      bytes
    );
    var valid = new MockMultipartFile(
      "file",
      "paper.png",
      "image/png",
      bytes.toByteArray()
    );
    assertEquals(List.of("UNKNOWN"), Images.markers(valid));
    assertThrows(IllegalArgumentException.class, () ->
      Images.markers(
        new MockMultipartFile(
          "file",
          "img.jpg",
          "image/jpeg",
          bytes.toByteArray()
        )
      )
    );
    bytes.reset();
    ImageIO.write(
      new BufferedImage(4097, 2, BufferedImage.TYPE_INT_RGB),
      "png",
      bytes
    );
    assertThrows(IllegalArgumentException.class, () ->
      Images.markers(
        new MockMultipartFile("file", "a.png", "image/png", bytes.toByteArray())
      )
    );
  }
}
