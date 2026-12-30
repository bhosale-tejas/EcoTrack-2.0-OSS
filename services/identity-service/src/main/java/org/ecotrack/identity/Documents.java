package org.ecotrack.identity;

import static org.ecotrack.identity.Accounts.check;

import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.ecotrack.media.Guard;

final class Documents {

  static byte[] render(byte[] data, String mime, int page) {
    if (!"application/pdf".equals(mime)) {
      check(page == 1);
      return Guard.preview(data, mime, true);
    }
    Guard.inspect(data, true);
    check(mime.equals(inspect(data)));
    try (var doc = Loader.loadPDF(data)) {
      check(page >= 1 && page <= doc.getNumberOfPages());
      var box = doc.getPage(page - 1).getCropBox();
      check(
        box.getWidth() > 0 &&
          box.getHeight() > 0 &&
          box.getWidth() <= 2000 &&
          box.getHeight() <= 2000
      );
      var renderer = new org.apache.pdfbox.rendering.PDFRenderer(doc);
      renderer.setSubsamplingAllowed(true);
      return Guard.png(renderer.renderImage(page - 1));
    } catch (java.io.IOException invalid) {
      throw new IllegalArgumentException();
    }
  }

  static String inspect(byte[] bytes) {
    check(bytes.length > 8);
    try {
      if (
        new String(
          bytes,
          0,
          5,
          java.nio.charset.StandardCharsets.US_ASCII
        ).equals("%PDF-")
      ) {
        try (var doc = Loader.loadPDF(bytes)) {
          check(
            doc.getNumberOfPages() > 0 &&
              doc.getNumberOfPages() <= 25 &&
              doc.getDocumentCatalog().getAcroForm() == null &&
              !doc.isEncrypted() &&
              doc.getDocumentCatalog().getOpenAction() == null
          );
          return "application/pdf";
        }
      }
      try (
        var stream = new javax.imageio.stream.MemoryCacheImageInputStream(
          new ByteArrayInputStream(bytes)
        )
      ) {
        var reader = ImageIO.getImageReaders(stream).next();
        try {
          var type = reader.getFormatName();
          check(type.equalsIgnoreCase("jpeg") || type.equalsIgnoreCase("png"));
          reader.setInput(stream);
          check(
            reader.getWidth(0) <= 8192 &&
              reader.getHeight(0) <= 8192 &&
              (long) reader.getWidth(0) * reader.getHeight(0) <= 16000000
          );
          check(reader.read(0) != null);
          return "image/" + type.toLowerCase(java.util.Locale.ROOT);
        } finally {
          reader.dispose();
        }
      }
    } catch (Exception invalid) {
      throw new IllegalArgumentException();
    }
  }
}
