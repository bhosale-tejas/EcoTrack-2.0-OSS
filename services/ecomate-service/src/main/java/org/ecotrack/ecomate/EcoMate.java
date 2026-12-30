package org.ecotrack.ecomate;

import static org.ecotrack.ecomate.Inference.*;
import static org.ecotrack.ecomate.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/ecomate")
@Transactional
class EcoMate {

  private final Store store;
  private final JdbcTemplate db;
  private final Access access;
  private final Jobs jobs;
  private final SyntheticImages images;
  private final Adapters adapters;
  private final Retrieval retrieval;

  EcoMate(
    Store store,
    Access access,
    Jobs jobs,
    Retrieval retrieval,
    Adapters adapters,
    SyntheticImages images
  ) {
    this.store = store;
    this.db = store.db;
    this.access = access;
    this.jobs = jobs;
    this.adapters = adapters;
    this.images = images;
    this.retrieval = retrieval;
  }

  Access.Actor citizen() {
    var actor = access.actor();
    actor.require("CITIZEN");
    return actor;
  }

  record Conversation(String locale) {}

  record Message(String text) {}

  record Classification(
    List<UUID> imageIds,
    String description,
    String locale
  ) {}

  record Rating(int rating) {}

  static Map<String, Object> page(List<?> rows, int cursor, int limit) {
    check(cursor >= 0 && limit >= 1 && limit <= 100);
    var result = new HashMap<String, Object>();
    result.put("items", rows.stream().skip(cursor).limit(limit).toList());
    result.put(
      "nextCursor",
      (long) cursor + limit < rows.size()
        ? String.valueOf(cursor + limit)
        : null
    );
    return result;
  }

  UUID conversation(UUID owner, String locale) {
    check(locale != null && languages.contains(locale));
    var id = UUID.randomUUID();
    db.update(
      "INSERT INTO conversation(id,owner_ref,locale) VALUES(?,?,?)",
      bin(id),
      bin(owner),
      locale
    );
    return id;
  }

  String owned(UUID id) {
    var list = db.queryForList(
      "SELECT locale FROM conversation WHERE id=? AND owner_ref=?",
      String.class,
      bin(id),
      bin(citizen().id())
    );
    visible(!list.isEmpty());
    return list.getFirst();
  }

  @PostMapping("/conversations")
  Map<String, ?> create(@RequestBody Conversation body) {
    var actor = citizen();
    return store.once(actor, body, () ->
      Map.of("conversationId", conversation(actor.id(), body.locale))
    );
  }

  @GetMapping("/conversations")
  Map<String, ?> conversations(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    return page(
      db.query(
        "SELECT * FROM conversation WHERE owner_ref=? ORDER BY created_at DESC",
        (r, n) ->
          Map.of(
            "conversationId",
            uuid(r.getBytes("id")),
            "locale",
            r.getString("locale")
          ),
        bin(citizen().id())
      ),
      cursor,
      limit
    );
  }

  @GetMapping("/conversations/{id}/messages")
  Map<String, ?> history(
    @PathVariable UUID id,
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "50") int limit
  ) {
    owned(id);
    return page(
      db.query(
        "SELECT * FROM message WHERE conversation_id=? ORDER BY seq",
        (r, n) ->
          Map.of(
            "messageId",
            uuid(r.getBytes("id")),
            "text",
            r.getString("content"),
            "speaker",
            r.getString("speaker")
          ),
        bin(id)
      ),
      cursor,
      limit
    );
  }

  @GetMapping("/knowledge")
  Map<String, ?> knowledge(
    @RequestParam(defaultValue = "") String filter,
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    citizen();
    return page(
      retrieval
        .library()
        .stream()
        .filter(p ->
          p
            .text()
            .toLowerCase(Locale.ROOT)
            .contains(filter.toLowerCase(Locale.ROOT))
        )
        .toList(),
      cursor,
      limit
    );
  }

  static String today() {
    return LocalDate.now(ZoneOffset.UTC).toString();
  }

  static void reserve(JdbcTemplate db, UUID owner) {
    var period = today();
    int limit = db.queryForObject(
      "SELECT COALESCE(MAX(daily_limit),20) FROM eco_config WHERE revision=(SELECT MAX(revision) FROM eco_config)",
      Integer.class
    );
    if (
      db
        .queryForList(
          "SELECT consumed FROM quota WHERE owner_ref=? AND period=?",
          bin(owner),
          period
        )
        .isEmpty()
    ) db.update("INSERT INTO quota VALUES(?,?,?,0)", bin(owner), period, limit);
    if (
      db.update(
        "UPDATE quota SET consumed=consumed+1 WHERE owner_ref=? AND period=? AND consumed<ceiling",
        bin(owner),
        period
      ) != 1
    ) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
  }

  static void logCall(JdbcTemplate db, UUID msg, UUID prompt, Result result) {
    if (!result.provider().startsWith("mock-")) return;
    db.update(
      "INSERT INTO provider_call(message_id,prompt_revision_id,provider,model,tokens,cost,duration_ms,attempts) VALUES(?,?,?,?,?,0,?,?)",
      msg == null ? null : bin(msg),
      bin(prompt),
      result.provider(),
      "fixture-v1",
      result.tokens(),
      result.millis(),
      result.attempts()
    );
  }

  Jobs.Plan respond(
    UUID id,
    String locale,
    String text,
    List<String> markers,
    boolean chat,
    List<byte[]> files
  ) {
    String capability = chat ? "chat" : "classification";

    var prior = db.queryForList(
      "SELECT category FROM classification c JOIN message m ON m.id=c.message_id WHERE m.conversation_id=? ORDER BY seq DESC LIMIT 1",
      String.class,
      bin(id)
    );
    var prompt = db.queryForMap(
      "SELECT * FROM prompt_revision WHERE capability=? ORDER BY revision DESC LIMIT 1",
      capability
    );
    return new Jobs.Plan(
      id,
      uuid((byte[]) prompt.get("id")),
      new Request(
        capability,
        locale,
        (String) prompt.get("template"),
        text,
        markers,
        prior.isEmpty() ? "UNKNOWN" : prior.getFirst(),
        files
      ),
      (result, candidates) -> {
        UUID msg = UUID.randomUUID();
        db.update(
          "INSERT INTO message(id,conversation_id,speaker,content) VALUES(?,?,?,?)",
          bin(UUID.randomUUID()),
          bin(id),
          "user",
          text.isBlank() ? "[image]" : text
        );
        List<String> answer = new ArrayList<>();
        List<Map<String, Object>> items = new ArrayList<>();
        Map<UUID, Retrieval.Passage> sources = new LinkedHashMap<>();
        for (var item : result.items()) {
          String name = label(item.category(), locale);
          answer.add(name);
          items.add(
            Map.of(
              "category",
              item.category(),
              "confidence",
              item.confidence(),
              "label",
              name
            )
          );
          retrieval
            .find(item.category(), locale)
            .filter(
              p ->
                !adapters.vector ||
                candidates
                  .getOrDefault(item.category(), Set.of())
                  .contains(p.knowledgeId())
            )
            .ifPresent(p -> sources.put(p.knowledgeId(), p));
        }
        sources
          .values()
          .forEach(p ->
            answer.add(p.text() + " [" + p.source() + " v" + p.revision() + "]")
          );
        answer.add(Knowledge.notices.get(languages.indexOf(locale)));
        String output = String.join(" · ", answer);
        db.update(
          "INSERT INTO message(id,conversation_id,speaker,content) VALUES(?,?,?,?)",
          bin(msg),
          bin(id),
          "assistant",
          output
        );
        int pos = 0;
        for (var item : result.items())
          db.update(
            "INSERT INTO classification VALUES(?,?,?,?)",
            bin(msg),
            String.valueOf(++pos),
            item.category(),
            item.confidence()
          );
        for (var k : sources.keySet())
          db.update("INSERT INTO retrieval VALUES(?,?,1)", bin(msg), bin(k));
        logCall(db, msg, uuid((byte[]) prompt.get("id")), result);
        if (chat) return Map.of(
          "messageId",
          msg,
          "answer",
          output,
          "sources",
          sources.keySet()
        );
        return Map.of("items", items, "answer", output, "conversationId", id);
      }
    );
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @PostMapping("/conversations/{id}/messages")
  Map<String, ?> send(@PathVariable UUID id, @RequestBody Message body) {
    return jobs.run(citizen(), body, () ->
      respond(id, owned(id), clean(body.text), List.of(), true, List.of())
    );
  }

  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  @PostMapping("/classifications")
  Map<String, ?> classify(@RequestBody Classification body) {
    var actor = citizen();
    return jobs.run(actor, body, () -> {
      var ids = body.imageIds == null ? List.<UUID>of() : body.imageIds;
      check(
        ids.size() <= 3 &&
          (body.imageIds == null || !ids.isEmpty()) &&
          new HashSet<>(ids).size() == ids.size() &&
          (body.description != null || !ids.isEmpty())
      );
      var markers = new ArrayList<String>();
      var files = new ArrayList<byte[]>();
      for (var id : ids) {
        check(id != null);
        var rows = db.queryForList(
          "SELECT markers FROM upload_token WHERE id=? AND owner_ref=? AND expires>CURRENT_TIMESTAMP",
          String.class,
          bin(id),
          bin(actor.id())
        );
        visible(!rows.isEmpty());
        if (adapters.remote) files.add(images.read(id));
        markers.addAll(Arrays.asList(rows.getFirst().split(",")));
        db.update("DELETE FROM upload_token WHERE id=?", bin(id));
      }
      if (
        adapters.remote
      ) org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
        new org.springframework.transaction.support.TransactionSynchronization() {
          public void afterCommit() {
            ids.forEach(images::discard);
          }
        }
      );
      String locale = body.locale == null ? "en" : body.locale;
      return respond(
        conversation(actor.id(), locale),
        locale,
        body.description == null ? "" : clean(body.description),
        markers,
        false,
        files
      );
    });
  }

  @PostMapping("/files")
  @ResponseStatus(HttpStatus.ACCEPTED)
  Map<String, ?> upload(
    @RequestParam MultipartFile file
  ) throws java.io.IOException {
    var actor = access.actor();
    org.ecotrack.media.Guard.limit(actor.id());
    byte[] raw = file.getBytes();
    org.ecotrack.media.Guard.inspect(raw,false);
    return store.once(
      actor,
      List.of(digest(raw), String.valueOf(file.getContentType())),
      () -> {
        db.update("DELETE FROM upload_token WHERE expires<=CURRENT_TIMESTAMP");
        if (
          db.queryForObject(
            "SELECT COUNT(*) FROM upload_token WHERE owner_ref=?",
            Integer.class,
            bin(actor.id())
          ) >= 6
        ) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        UUID id = UUID.randomUUID();
        db.update(
          "INSERT INTO upload_token VALUES(?,?,?,?)",
          bin(id),
          bin(actor.id()),
          String.join(",", Images.markers(file)),
          ts(Instant.now().plusSeconds(600))
        );
        if (adapters.remote) images.put(id, raw, adapters);
        return Map.of("fileId", id);
      }
    );
  }

  @PostMapping("/messages/{id}/feedback")
  Map<String, ?> rate(@PathVariable UUID id, @RequestBody Rating body) {
    var actor = citizen();
    return store.once(actor, body, () -> {
      check(body.rating >= 1 && body.rating <= 5);
      visible(
        db.queryForObject(
          "SELECT COUNT(*) FROM message m JOIN conversation c ON c.id=m.conversation_id WHERE m.id=? AND speaker='assistant' AND c.owner_ref=?",
          Integer.class,
          bin(id),
          bin(actor.id())
        ) == 1
      );
      var ref = UUID.randomUUID();
      db.update(
        "INSERT INTO feedback VALUES(?,?,?)",
        bin(ref),
        bin(id),
        body.rating
      );
      return Map.of("feedbackId", ref);
    });
  }

  @GetMapping("/usage")
  Map<String, ?> usage(
    @RequestParam(defaultValue = "0") int cursor,
    @RequestParam(defaultValue = "25") int limit
  ) {
    return page(
      db.query(
        "SELECT * FROM quota WHERE owner_ref=? ORDER BY period DESC",
        (r, n) ->
          Map.of(
            "period",
            r.getString("period"),
            "count",
            r.getInt("consumed"),
            "ceiling",
            r.getInt("ceiling")
          ),
        bin(access.actor().id())
      ),
      cursor,
      limit
    );
  }
}
