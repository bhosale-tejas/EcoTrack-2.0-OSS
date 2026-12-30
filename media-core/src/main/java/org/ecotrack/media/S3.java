package org.ecotrack.media;

import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;

// Path-style SigV4, fixed operator-supplied HTTPS origin, no redirects or public ACLs.
final class S3 implements ObjectsPort {

  private final URI origin;
  private final String prefix, region, access, secret;
  private final HttpClient http = HttpClient.newBuilder()
    .followRedirects(HttpClient.Redirect.NEVER)
    .connectTimeout(Duration.ofSeconds(3))
    .build();

  S3(
    String url,
    String bucket,
    String service,
    String region,
    String access,
    String secret
  ) {
    origin = URI.create(url);
    if (
      !"https".equals(origin.getScheme()) ||
      origin.getHost() == null ||
      origin.getUserInfo() != null ||
      !origin.getRawPath().isEmpty() ||
      origin.getRawQuery() != null ||
      origin.getRawFragment() != null ||
      !bucket.matches("[a-z0-9][a-z0-9.-]{2,62}") ||
      !service.matches("[a-z]+") ||
      !region.matches("[a-z0-9-]+") ||
      !access.matches("[A-Za-z0-9_-]+") ||
      secret.isBlank()
    ) throw new IllegalArgumentException(
      "Invalid object storage configuration"
    );
    prefix = "/" + bucket + "/" + service + "/";
    this.region = region;
    this.access = access;
    this.secret = secret;
  }

  static byte[] bytes(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  static String hash(byte[] data) {
    try {
      return HexFormat.of().formatHex(
        MessageDigest.getInstance("SHA-256").digest(data)
      );
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException();
    }
  }

  private byte[] sign(byte[] key, String data) throws GeneralSecurityException {
    var mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(key, "HmacSHA256"));
    return mac.doFinal(bytes(data));
  }

  HttpRequest request(
    String method,
    String key,
    byte[] data,
    Instant now
  ) throws IOException {
    try {
      String path = prefix + ObjectsPort.checked(key);
      String stamp = DateTimeFormatter.ofPattern(
        "yyyyMMdd'T'HHmmss'Z'",
        Locale.ROOT
      )
        .withZone(ZoneOffset.UTC)
        .format(now);
      String day = stamp.substring(0, 8),
        scope = day + "/" + region + "/s3/aws4_request",
        digest = hash(data);
      String names = "host;x-amz-content-sha256;x-amz-date";
      String canonical =
        method +
        "\n" +
        path +
        "\n\nhost:" +
        origin.getRawAuthority() +
        "\nx-amz-content-sha256:" +
        digest +
        "\nx-amz-date:" +
        stamp +
        "\n\n" +
        names +
        "\n" +
        digest;
      byte[] signing = sign(
        sign(sign(sign(bytes("AWS4" + secret), day), region), "s3"),
        "aws4_request"
      );
      String signature = HexFormat.of().formatHex(
        sign(
          signing,
          "AWS4-HMAC-SHA256\n" +
            stamp +
            "\n" +
            scope +
            "\n" +
            hash(bytes(canonical))
        )
      );
      return HttpRequest.newBuilder(origin.resolve(path))
        .timeout(Duration.ofSeconds(10))
        .header("x-amz-date", stamp)
        .header("x-amz-content-sha256", digest)
        .header(
          "Authorization",
          "AWS4-HMAC-SHA256 Credential=" +
            access +
            "/" +
            scope +
            ", SignedHeaders=" +
            names +
            ", Signature=" +
            signature
        )
        .method(method, HttpRequest.BodyPublishers.ofByteArray(data))
        .build();
    } catch (GeneralSecurityException e) {
      throw new IOException();
    }
  }

  private byte[] execute(
    String method,
    String key,
    byte[] data
  ) throws IOException {
    try {
      var response = http.send(
        request(method, key, data, Instant.now()),
        HttpResponse.BodyHandlers.ofInputStream()
      );
      try (var stream = response.body()) {
        int code = response.statusCode();
        if (method.equals("DELETE") && code == 404) return null;
        if (
          code != 200 && !(method.equals("DELETE") && code == 204)
        ) throw new IOException();
        if (!method.equals("GET")) return null;
        // HttpClient request timeout stops at headers for streaming responses.
        try (
          var timer =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor()
        ) {
          var deadline = timer.schedule(
            () -> {
              try {
                stream.close();
              } catch (IOException ignored) {}
            },
            10,
            java.util.concurrent.TimeUnit.SECONDS
          );
          try {
            return ObjectsPort.bounded(stream);
          } finally {
            deadline.cancel(false);
          }
        }
      }
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IOException();
    }
  }

  public void put(String key, byte[] data) throws IOException {
    execute("PUT", key, data);
  }

  public byte[] get(String key) throws IOException {
    return execute("GET", key, new byte[0]);
  }

  public void delete(String key) throws IOException {
    execute("DELETE", key, new byte[0]);
  }
}
