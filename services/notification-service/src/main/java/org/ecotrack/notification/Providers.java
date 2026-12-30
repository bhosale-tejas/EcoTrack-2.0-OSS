package org.ecotrack.notification;

import static org.ecotrack.notification.Store.*;

import java.net.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import org.eclipse.angus.mail.smtp.*;
import org.springframework.core.env.Environment;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

@Component
class Providers {

  enum Result {
    ACCEPTED,
    TRANSIENT,
    EXPIRED,
    REJECTED,
    UNMAPPED,
    UNKNOWN,
    DISABLED,
  }

  private static final Pattern ADDRESS = Pattern.compile(
    "[a-zA-Z0-9_+.-]+@[a-zA-Z0-9.-]+[.][a-zA-Z]{2,}"
  );
  private final Map<UUID, String> directory = new HashMap<>();
  private final JavaMailSenderImpl mail = new JavaMailSenderImpl();
  private final MockPush subscriptions;
  private final String contact, from;
  private final HttpClient http = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(4))
    .followRedirects(HttpClient.Redirect.NEVER)
    .proxy(HttpClient.Builder.NO_PROXY)
    .build();

  Providers(Environment env, MockPush subscriptions) {
    this.subscriptions = subscriptions;
    contact = env.getProperty("NOTIFICATION_VAPID_CONTACT", "");
    from = env.getProperty("NOTIFICATION_SMTP_FROM", "");
    if (
      subscriptions.web &&
      (!ADDRESS.matcher(contact).matches() ||
        subscriptions.publicKey.isBlank() ||
        env.getProperty("NOTIFICATION_KEY", "").length() != 64)
    ) throw new IllegalStateException("Missing Web Push configuration");
    if (env.getProperty("NOTIFICATION_SMTP_ENABLED", Boolean.class, false)) {
      try {
        mail.setHost(env.getRequiredProperty("NOTIFICATION_SMTP_HOST"));
        mail.setPort(
          env.getProperty("NOTIFICATION_SMTP_PORT", Integer.class, 587)
        );
        mail.setUsername(env.getRequiredProperty("NOTIFICATION_SMTP_USER"));
        mail.setPassword(env.getRequiredProperty("NOTIFICATION_SMTP_PASSWORD"));
        if (
          !ADDRESS.matcher(from).matches() ||
          mail.getHost().isBlank() ||
          mail.getUsername().isBlank() ||
          mail.getPassword().isBlank()
        ) throw new IllegalArgumentException();
        mail.setDefaultEncoding("UTF-8");
        var properties = mail.getJavaMailProperties();
        for (String flag : List.of(
          "auth",
          "starttls.enable",
          "starttls.required",
          "ssl.checkserveridentity"
        ))
          properties.setProperty("mail.smtp." + flag, "true");
        for (String timeout : List.of(
          "connectiontimeout",
          "timeout",
          "writetimeout"
        ))
          properties.setProperty("mail.smtp." + timeout, "5000");
        for (String entry : env
          .getRequiredProperty("NOTIFICATION_SMTP_RECIPIENTS")
          .split(",")) {
          var pair = entry.split("=", 2);
          if (
            !ADDRESS.matcher(pair[1]).matches() ||
            directory.put(UUID.fromString(pair[0]), pair[1]) != null
          ) throw new IllegalArgumentException();
        }
      } catch (RuntimeException invalid) {
        throw new IllegalStateException("Invalid SMTP configuration");
      }
    }
  }

  static boolean valid(URI uri) {
    if (
      !"https".equals(uri.getScheme()) ||
      uri.getRawQuery() != null ||
      uri.getRawFragment() != null ||
      uri.getRawAuthority() == null
    ) return false;
    return switch (uri.getRawAuthority()) {
      case "fcm.googleapis.com" -> uri
        .getRawPath()
        .matches("/(fcm/send|wp)/[A-Za-z0-9_:-]{16,1800}");
      case "updates.push.services.mozilla.com" -> uri
        .getRawPath()
        .matches("/wpush/v[12]/[A-Za-z0-9_=-]{16,1800}");
      default -> false;
    };
  }

  HttpRequest request(URI uri) {
    if (!valid(uri)) throw new IllegalArgumentException();
    String token = subscriptions.vapid.assertion(
      "https://" + uri.getHost(),
      contact
    );
    if (token == null) throw new IllegalStateException();
    return HttpRequest.newBuilder(uri)
      .timeout(Duration.ofSeconds(8))
      .header(
        "Authorization",
        "vapid t=" + token + ", k=" + subscriptions.publicKey
      )
      .header("TTL", "300")
      .POST(HttpRequest.BodyPublishers.noBody())
      .build();
  }

  static Result status(int code) {
    if (code == 201 || code == 202) return Result.ACCEPTED;
    if (code == 404 || code == 410) return Result.EXPIRED;
    if (code == 408 || code == 429 || code >= 500) return Result.TRANSIENT;
    return Result.REJECTED;
  }

  Result push(byte[] user, String encrypted) {
    try {
      var req = request(subscriptions.destination(user, encrypted));
      var response = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
      try (var stream = response.body()) {
        return status(response.statusCode());
      }
    } catch (InterruptedException stop) {
      Thread.currentThread().interrupt();
      return Result.UNKNOWN;
    } catch (java.io.IOException failure) {
      return Result.TRANSIENT;
    } catch (Exception invalid) {
      return Result.REJECTED;
    }
  }

  static Result smtpError(Throwable error) {
    for (int i = 0; i < 10 && error != null; i++, error = error.getCause()) {
      int code =
        error instanceof SMTPSendFailedException send
          ? send.getReturnCode()
          : error instanceof SMTPAddressFailedException address
            ? address.getReturnCode()
            : 0;
      if (
        code >= 500 ||
        error instanceof org.springframework.mail.MailAuthenticationException ||
        error instanceof javax.net.ssl.SSLException
      ) return Result.REJECTED;
      if (
        code >= 400 ||
        error instanceof java.net.ConnectException ||
        error instanceof java.net.UnknownHostException
      ) return Result.TRANSIENT;
    }
    return Result.UNKNOWN;
  }

  Result email(UUID user, String text) {
    String address = directory.get(user);
    if (address == null) return Result.UNMAPPED;
    var message = new SimpleMailMessage();
    message.setFrom(from);
    message.setTo(address);
    message.setSubject("EcoTrack notification");
    message.setText(text);
    try {
      send(message);
      return Result.ACCEPTED;
    } catch (org.springframework.mail.MailSendException e) {
      return smtpError(
        e.getFailedMessages().values().stream().findFirst().orElse(e)
      );
    } catch (RuntimeException e) {
      return smtpError(e);
    }
  }

  void send(SimpleMailMessage message) {
    mail.send(message);
  }
}
