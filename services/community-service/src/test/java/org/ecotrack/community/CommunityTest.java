package org.ecotrack.community;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

class CommunityTest {

  @Test
  void separatePermissions() {
    var actor = new Access.Actor(
      UUID.randomUUID(),
      "ADMIN",
      Set.of("community.publish")
    );
    actor.require("community.publish");
    assertThrows(ResponseStatusException.class, () ->
      actor.require("community.moderate")
    );
    assertThrows(ResponseStatusException.class, () -> actor.require("CITIZEN"));
  }

  @Test
  void safeSources() {
    assertEquals("https://example.org/", Review.source("https://example.org/"));
    for (String s : List.of(
      "http://example.org",
      "https://name@example.org",
      "javascript:void(0)"
    ))
      assertThrows(ResponseStatusException.class, () -> Review.source(s));
  }

  @Test
  void stripsTrailingDataAndRejectsMimeMismatch() throws Exception {
    var out = new ByteArrayOutputStream();
    ImageIO.write(
      new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB),
      "png",
      out
    );
    int size = out.size();
    out.write(new byte[512]);
    var png = Media.sanitize(
      new MockMultipartFile("file", "test.png", "image/png", out.toByteArray())
    );
    assertEquals(size, png.length);
    assertThrows(ResponseStatusException.class, () ->
      Media.sanitize(
        new MockMultipartFile(
          "file",
          "test.jpg",
          "image/jpeg",
          out.toByteArray()
        )
      )
    );
  }

  @Test
  void proofRequired() {
    assertThrows(ResponseStatusException.class, () ->
      Media.attach(null, UUID.randomUUID(), List.of(), null, UUID.randomUUID())
    );
  }
}
