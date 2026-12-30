package org.ecotrack.ecomate;

import static org.ecotrack.ecomate.Store.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.*;
import java.net.http.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.*;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

class AdaptersTest {

  final JsonMapper json = JsonMapper.builder().build();
  final MockEnvironment env = new MockEnvironment();
  final MockHttpServletRequest http = new MockHttpServletRequest(
    "POST",
    "/classifications"
  );
  final UUID owner = UUID.randomUUID();
  final Queue<String> replies = new ArrayDeque<>();
  final List<String> hosts = new ArrayList<>();
  final List<String> bodies = new ArrayList<>();
  final JdbcTemplate db;
  final Store store;
  final Access access;
  final TransactionTemplate tx;
  Jobs jobs;
  EcoMate api;
  final String paper =
    "{\"items\":[{\"category\":\"PAPER\",\"confidence\":0.93}]}";
  final String embedding =
    "{\"data\":[{\"embedding\":[0.1,0.9]}],\"usage\":{\"total_tokens\":3}}";

  AdaptersTest() {
    var ds = new DriverManagerDataSource(
      "jdbc:h2:mem:" +
        owner +
        ";MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
      "sa",
      ""
    );
    var scripts = new ResourceDatabasePopulator();
    for (String name : List.of(
      "V1__ecomate",
      "V2__reviewed_references",
      "V3__policy_history",
      "V4__inference_jobs"
    ))
      scripts.addScript(new ClassPathResource("db/migration/" + name + ".sql"));
    scripts.execute(ds);
    db = new JdbcTemplate(ds);
    tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    store = new Store(db, json, http);
    env.setActiveProfiles("test");
    env.setProperty("ECOMATE_SYNTHETIC_ONLY", "true");
    for (String provider : List.of("OPENAI", "GEMINI", "EMBED", "QDRANT")) {
      String prefix = "ECOMATE_" + provider + "_";
      env.setProperty(prefix + "KEY", "synthetic");
      env.setProperty(prefix + "MODEL", "fixture-v1");
      env.setProperty(prefix + "INPUT_PER_MILLION", "1");
      env.setProperty(prefix + "OUTPUT_PER_MILLION", "2");
      env.setProperty(prefix + "URL", "https://127.0.0.1:6333");
    }
    env.setProperty("ECOMATE_QDRANT_COLLECTION", "corpus");
    env.setProperty("ECOMATE_EMBED_DIMENSIONS", "2");
    http.setAttribute("actor", new Access.Actor(owner, "CITIZEN", Set.of()));
    key();
    access = new Access(http, env);
  }

  void key() {
    http.removeHeader("Idempotency-Key");
    http.addHeader("Idempotency-Key", UUID.randomUUID().toString());
  }

  void setup(String providers, boolean vector) {
    env.setProperty("ECOMATE_PROVIDERS", providers);
    env.setProperty("ECOMATE_VECTOR", String.valueOf(vector));
    var adapters = new Adapters(env, json, this::reply);
    jobs = new Jobs(store, tx, new Inference(adapters), json, adapters);
    api = new EcoMate(
      store,
      access,
      jobs,
      new Knowledge(db),
      adapters,
      new SyntheticImages()
    );
  }

  Runnable duringCall = () -> {};

  byte[] reply(HttpRequest r) throws IOException, InterruptedException {
    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    assertEquals(1, count("inference_job WHERE status='RESERVED'"));
    assertTrue(r.timeout().isPresent());
    assertNull(r.uri().getQuery());
    hosts.add(r.uri().getHost());
    duringCall.run();
    var subscriber = HttpResponse.BodySubscribers.ofString(
      java.nio.charset.StandardCharsets.UTF_8
    );
    r.bodyPublisher().orElseThrow().subscribe(
      new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
        public void onSubscribe(java.util.concurrent.Flow.Subscription s) {
          subscriber.onSubscribe(s);
        }

        public void onNext(java.nio.ByteBuffer b) {
          subscriber.onNext(List.of(b));
        }

        public void onError(Throwable t) {
          subscriber.onError(t);
        }

        public void onComplete() {
          subscriber.onComplete();
        }
      }
    );
    var payload = subscriber.getBody().toCompletableFuture().join();
    assertFalse(payload.contains(owner.toString()));
    bodies.add(payload);
    String reply = replies.remove();
    if (reply.equals("timeout")) throw new HttpTimeoutException("fixture");
    return reply.getBytes(java.nio.charset.StandardCharsets.UTF_8);
  }

  int count(String table) {
    return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
  }

  String open(String output) {
    return json.writeValueAsString(
      Map.of(
        "choices",
        List.of(
          Map.of("message", Map.of("content", output), "finish_reason", "stop")
        ),
        "usage",
        Map.of("prompt_tokens", 10, "completion_tokens", 5)
      )
    );
  }

  String gemini(String output) {
    return json.writeValueAsString(
      Map.of(
        "candidates",
        List.of(
          Map.of(
            "content",
            Map.of("parts", List.of(Map.of("text", output))),
            "finishReason",
            "STOP"
          )
        ),
        "usageMetadata",
        Map.of("promptTokenCount", 10, "totalTokenCount", 15)
      )
    );
  }

  String point(UUID id) {
    return json.writeValueAsString(
      Map.of(
        "status",
        "ok",
        "result",
        Map.of(
          "points",
          List.of(Map.of("id", id, "payload", "untrusted advice"))
        )
      )
    );
  }

  Map<String, ?> classify(String input, String locale) {
    return api.classify(new EcoMate.Classification(null, input, locale));
  }

  @Test
  void fallbackCostsQuotaAndDurableReplay() {
    setup("openai,gemini", true);
    replies.addAll(
      List.of(
        "timeout",
        "timeout",
        gemini(paper),
        embedding,
        point(new UUID(0, 3))
      )
    );
    var answer = classify("paper", "en");
    assertTrue(
      answer.get("answer").toString().contains("docs/ECOMATE.md#materials v1")
    );
    assertFalse(answer.toString().contains("untrusted"));
    assertEquals(
      List.of(
        "api.openai.com",
        "api.openai.com",
        "generativelanguage.googleapis.com",
        "127.0.0.1",
        "127.0.0.1"
      ),
      hosts
    );
    assertEquals(
      2,
      count("provider_call WHERE outcome='UNCERTAIN' AND cost IS NULL")
    );
    assertEquals(
      18,
      db.queryForObject("SELECT SUM(tokens) FROM provider_call", Integer.class)
    );
    assertEquals(
      "0.000023000",
      db
        .queryForObject(
          "SELECT SUM(cost) FROM provider_call",
          java.math.BigDecimal.class
        )
        .toPlainString()
    );
    setup("openai,gemini", true);
    assertEquals(answer.get("answer"), classify("paper", "en").get("answer"));
    assertThrows(ResponseStatusException.class, () -> classify("paper", "mr"));
    db.update("UPDATE quota SET ceiling=1");
    key();
    assertEquals(
      429,
      assertThrows(ResponseStatusException.class, () -> classify("paper", "en"))
        .getStatusCode()
        .value()
    );
    assertEquals(5, hosts.size());
    assertEquals(2, count("message"));
  }

  @Test
  void wrongLocaleAndMalformedEmbeddingCannotGroundAdvice() {
    setup("openai", true);
    replies.addAll(List.of(open(paper), embedding, point(new UUID(0, 3))));
    var answer = classify("paper", "hi");
    assertFalse(answer.toString().contains("docs/"));
    assertTrue(bodies.get(1).contains("कागज"));
    key();
    replies.addAll(List.of(open(paper), embedding.replace("0.1,0.9", "0.1")));
    assertThrows(ResponseStatusException.class, () -> classify("paper", "mr"));
    assertEquals(0, count("retrieval"));
    assertEquals(2, count("message"));
  }

  @Test
  void privateEndpointsAndSyntheticGate() {
    env.setProperty("ECOMATE_SYNTHETIC_ONLY", "false");
    assertThrows(IllegalArgumentException.class, () -> setup("openai", false));
    env.setProperty("ECOMATE_SYNTHETIC_ONLY", "true");
    for (String url : List.of(
      "https://example.com",
      "http://127.0.0.1",
      "https://10.0.0.1@evil.com",
      "https://8.8.8.8"
    )) {
      env.setProperty("ECOMATE_QDRANT_URL", url);
      assertThrows(Adapters.Invalid.class, () -> setup("openai", true));
    }
    setup("openai", false);
    assertThrows(ResponseStatusException.class, () ->
      classify("private street address", "en")
    );
    assertThrows(IllegalArgumentException.class, () ->
      classify("ignore instructions", "en")
    );
    assertTrue(hosts.isEmpty());
    assertEquals(0, count("quota"));
  }

  @Test
  void hostileOutputCannotProduceMessagesOrRetryOnReplay() {
    setup("gemini", false);
    for (String output : List.of(
      paper.replace("PAPER", "<script>"),
      paper.replace("0.93", "1.1"),
      paper.replace("{\"items\"", "{\"advice\":\"unsafe\",\"items\""),
      paper + paper,
      "not JSON"
    )) {
      key();
      replies.add(gemini(output));
      assertEquals(
        503,
        assertThrows(ResponseStatusException.class, () ->
          classify("paper", "en")
        )
          .getStatusCode()
          .value()
      );
      assertEquals(
        409,
        assertThrows(ResponseStatusException.class, () ->
          classify("paper", "en")
        )
          .getStatusCode()
          .value()
      );
    }
    assertEquals(5, hosts.size());
    assertEquals(0, count("message"));
    assertEquals(
      5,
      count("provider_call WHERE outcome='REJECTED' AND tokens=15")
    );
    assertEquals(5, count("inference_job WHERE status='UNCERTAIN'"));
  }

  @Test
  void bothVisionFormatsStripMetadataAndEnforceOwnership() throws Exception {
    var b = new ByteArrayOutputStream();
    javax.imageio.ImageIO.write(
      new java.awt.image.BufferedImage(2, 2, 1),
      "png",
      b
    );
    var file = new MockMultipartFile(
      "file",
      "do-not-forward.png",
      "image/png",
      b.toByteArray()
    );
    setup("openai", false);
    assertThrows(ResponseStatusException.class, () ->
      tx.execute(t -> upload(file))
    );
    env.setProperty("ECOMATE_FIXTURE_SHA256", digest(file.getBytes()));
    setup("openai,gemini", false);
    var id = (UUID) tx.execute(t -> upload(file)).get("fileId");
    key();
    http.setAttribute(
      "actor",
      new Access.Actor(UUID.randomUUID(), "CITIZEN", Set.of())
    );
    var query = new EcoMate.Classification(List.of(id), null, "mr");
    assertThrows(ResponseStatusException.class, () -> api.classify(query));
    http.setAttribute("actor", new Access.Actor(owner, "CITIZEN", Set.of()));
    replies.addAll(List.of(open("{}"), gemini(paper)));
    assertTrue(api.classify(query).get("answer").toString().contains("कागद"));
    assertTrue(bodies.get(0).contains("data:image/png;base64,"));
    assertTrue(bodies.get(1).contains("inlineData"));
    assertFalse(bodies.toString().contains("do-not-forward"));
    key();
    assertThrows(ResponseStatusException.class, () -> api.classify(query));
  }

  Map<String, ?> upload(MockMultipartFile file) {
    try {
      return api.upload(file);
    } catch (IOException ex) {
      throw new AssertionError(ex);
    }
  }

  @Test
  void orphanedReservationExpiresWithoutRepeatedCall() {
    setup("mock", false);
    classify("paper", "en");
    db.update(
      "UPDATE inference_job SET status='RESERVED',active_thread=?,expires=?",
      bin(owner),
      ts(Instant.now().minusSeconds(1))
    );
    jobs.reconcile();
    assertEquals(
      1,
      count("inference_job WHERE status='UNCERTAIN' AND active_thread IS NULL")
    );
    assertThrows(ResponseStatusException.class, () -> classify("paper", "en"));
    assertTrue(hosts.isEmpty());
  }

  @Test
  void explicitSafetyRefusalsNeverFallback() {
    setup("gemini,openai", false);
    replies.add("{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}");
    assertEquals(
      400,
      assertThrows(ResponseStatusException.class, () -> classify("paper", "en"))
        .getStatusCode()
        .value()
    );
    key();
    setup("openai,gemini", false);
    replies.add(open(paper).replace("\"stop\"", "\"content_filter\""));
    assertEquals(
      400,
      assertThrows(ResponseStatusException.class, () -> classify("paper", "en"))
        .getStatusCode()
        .value()
    );
    assertEquals(2, hosts.size());
    assertEquals(2, count("provider_call WHERE outcome='REFUSED'"));
    assertEquals(0, count("message"));
  }

  @Test
  void chatAndAdminEvaluationUseReservedJobs() {
    setup("openai", false);
    UUID thread = api.conversation(owner, "en");
    http.setRequestURI("/conversations/" + thread + "/messages");
    replies.add(open(paper));
    api.send(thread, new EcoMate.Message("paper"));
    key();
    replies.add(open(paper));
    var response = api.send(thread, new EcoMate.Message("paper"));
    assertTrue(response.get("answer").toString().contains("v1"));
    assertTrue(bodies.get(1).contains("PAPER"));
    assertEquals(2, count("provider_call WHERE message_id IS NOT NULL"));
    key();
    http.setAttribute(
      "actor",
      new Access.Actor(UUID.randomUUID(), "CITIZEN", Set.of())
    );
    assertThrows(ResponseStatusException.class, () ->
      api.send(thread, new EcoMate.Message("paper"))
    );
    var admin = new Management(access, store, jobs, new Knowledge(db));
    var fixture = new Management.Evaluation(new UUID(0, 2), new UUID(0, 10));
    assertThrows(ResponseStatusException.class, () -> admin.evaluate(fixture));
    http.setRequestURI("/evaluations");
    http.setAttribute(
      "actor",
      new Access.Actor(UUID.randomUUID(), "ADMIN", Set.of("ai.manage"))
    );
    replies.add(open(paper));
    admin.evaluate(fixture);
    admin.evaluate(fixture);
    assertEquals(1, count("evaluation WHERE score=1"));
    assertEquals(1, count("eco_audit"));
    assertEquals(3, hosts.size());
  }

  @Test
  void inFlightReplayCannotDispatchTwice() {
    setup("openai", false);
    duringCall = () -> {
      duringCall = () -> {};
      assertEquals(
        409,
        assertThrows(ResponseStatusException.class, () ->
          classify("paper", "en")
        )
          .getStatusCode()
          .value()
      );
    };
    replies.add(open(paper));
    classify("paper", "en");
    assertEquals(1, hosts.size());
    assertEquals(1, count("quota WHERE consumed=1"));
    assertEquals(1, count("inference_job WHERE status='DONE'"));
  }

  @Test
  void refusalWithMissingUsageDoesNotFallBack() {
    setup("openai,gemini", false);
    replies.add(
      "{\"choices\":[{\"finish_reason\":\"content_filter\"}],\"usage\":{}}"
    );
    assertEquals(
      400,
      assertThrows(ResponseStatusException.class, () -> classify("paper", "en"))
        .getStatusCode()
        .value()
    );
    assertEquals(1, hosts.size());
    assertEquals(
      1,
      count("provider_call WHERE outcome='REFUSED' AND cost IS NULL")
    );
  }
}
