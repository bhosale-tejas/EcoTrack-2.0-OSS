package org.ecotrack.ecomate;

import static org.ecotrack.ecomate.Inference.*;
import static org.ecotrack.ecomate.Store.*;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Component
class Jobs {

  record Plan(
    UUID thread,
    UUID prompt,
    Request request,
    BiFunction<Result, Map<String, Set<UUID>>, Map<String, ?>> finish
  ) {}

  private final Store store;
  private final JdbcTemplate db;
  private final TransactionTemplate tx;
  private final Inference model;
  private final JsonMapper json;
  private final Adapters adapters;

  Jobs(
    Store store,
    TransactionTemplate tx,
    Inference model,
    JsonMapper json,
    Adapters adapters
  ) {
    this.store = store;
    db = store.db;
    this.tx = tx;
    this.model = model;
    this.json = json;
    this.adapters = adapters;
  }

  @Scheduled(fixedDelay = 60000)
  void reconcile() {
    db.update(
      "UPDATE inference_job SET status='UNCERTAIN',active_thread=NULL WHERE status='RESERVED' AND expires<=CURRENT_TIMESTAMP"
    );
  }

  Map<String, ?> run(Access.Actor actor, Object body, Supplier<Plan> prepare) {
    var pending = new AtomicReference<Plan>();
    var ticket = tx.execute(t ->
      store.once(actor, body, () -> {
        var plan = prepare.get();
        adapters.validate(plan.request());
        EcoMate.reserve(db, actor.id());
        var id = UUID.randomUUID();
        db.update(
          "INSERT INTO inference_job(id,owner_ref,active_thread,prompt_id,status,expires) VALUES(?,?,?,?,'RESERVED',?)",
          bin(id),
          bin(actor.id()),
          plan.thread() == null ? null : bin(plan.thread()),
          bin(plan.prompt()),
          ts(Instant.now().plusSeconds(180))
        );
        pending.set(plan);
        return Map.of("job", id.toString());
      })
    );
    if (!ticket.containsKey("job")) return ticket; // Completed receipt from before V4.
    var id = UUID.fromString((String) ticket.get("job"));
    var plan = pending.get();
    if (plan == null) {
      var rows = db.queryForList(
        "SELECT response FROM inference_job WHERE id=? AND owner_ref=? AND status='DONE'",
        String.class,
        bin(id),
        bin(actor.id())
      );
      state(!rows.isEmpty());
      return json.readValue(rows.getFirst(), Map.class);
    }
    try {
      var usage = new Usage(db, id, plan.prompt());
      var result = model.run(plan.request(), usage);
      var candidates =
        plan.thread() == null
          ? Map.<String, Set<UUID>>of()
          : adapters.candidates(result, plan.request().locale(), usage);
      return tx.execute(t -> {
        store.lock();
        state(
          db.update(
            "UPDATE inference_job SET status='DONE',active_thread=NULL WHERE id=? AND status='RESERVED' AND expires>CURRENT_TIMESTAMP",
            bin(id)
          ) == 1
        );
        var response = plan.finish().apply(result, candidates);
        db.update(
          "UPDATE inference_job SET response=? WHERE id=?",
          json.writeValueAsString(response),
          bin(id)
        );
        if (response.get("messageId") instanceof UUID msg) db.update(
          "UPDATE provider_call SET message_id=? WHERE job_id=?",
          bin(msg),
          bin(id)
        );
        return response;
      });
    } catch (RuntimeException failure) {
      db.update(
        "UPDATE inference_job SET status='UNCERTAIN',active_thread=NULL WHERE id=? AND status='RESERVED'",
        bin(id)
      );
      throw failure;
    }
  }
}
