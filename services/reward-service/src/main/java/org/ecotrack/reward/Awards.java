package org.ecotrack.reward;

import static org.ecotrack.reward.Store.*;

import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class Awards {

  static final String CIVIC = "Complaint.VerifiedClosed.v1",
    CARBON = "Carbon.AssessmentEligible.v1",
    COMMUNITY = "Campaign.ParticipationVerified.v1";

  @com.fasterxml.jackson.annotation.JsonIgnoreProperties({"workerId"})
  record Data(
    UUID citizenId,
    UUID complaintId,
    UUID resolutionId,
    UUID assessmentId,
    Integer policyVersion,
    UUID campaignId,
    UUID participantId
  ) {}

  record Event(
    UUID eventId,
    String type,
    UUID aggregateId,
    String correlationId,
    Instant occurredAt,
    long sequence,
    Data data
  ) {}

  private final Book book;
  private final Access access;

  Awards(Book book, Access access) {
    this.book = book;
    this.access = access;
  }

  static String source(Event e) {
    var d = Objects.requireNonNull(e.data);
    Objects.requireNonNull(d.citizenId);
    Objects.requireNonNull(e.eventId);
    Objects.requireNonNull(e.aggregateId);
    if (
      e.sequence <= 0 ||
      e.occurredAt == null ||
      e.occurredAt.isAfter(Instant.now().plusSeconds(60)) ||
      e.correlationId == null ||
      e.correlationId.isBlank()
    ) throw new IllegalArgumentException();
    if (
      CIVIC.equals(e.type) &&
      e.aggregateId.equals(d.complaintId) &&
      d.resolutionId != null
    ) return "CIVIC/" + d.complaintId;
    if (
      CARBON.equals(e.type) &&
      e.aggregateId.equals(d.assessmentId) &&
      Integer.valueOf(1).equals(d.policyVersion)
    ) return "CARBON/" + d.assessmentId;
    if (
      COMMUNITY.equals(e.type) &&
      e.aggregateId.equals(d.campaignId) &&
      d.participantId != null
    ) return "COMMUNITY/" + d.campaignId + "/" + d.citizenId;
    throw new IllegalArgumentException();
  }

  @Transactional
  public void accept(Event e) {
    String key = source(e);
    var db = book.storage().db;
    book.storage().lock();
    if (
      !db
        .queryForList(
          "SELECT event_id FROM inbox WHERE event_id=?",
          bin(e.eventId)
        )
        .isEmpty()
    ) return;
    String outcome;
    if (
      !db
        .queryForList("SELECT id FROM ledger WHERE source_key=?", key)
        .isEmpty()
    ) outcome = "DUPLICATE";
    else if (!access.authorized(e.data.citizenId)) outcome = "INELIGIBLE";
    else {
      var w = book.wallet(e.data.citizenId);
      if (book.byId(w).held()) outcome = "HELD";
      else {
        var p = book.policy();
        boolean civic = CIVIC.equals(e.type);
        int points =
          civic || COMMUNITY.equals(e.type)
            ? Math.min(
                civic ? p.closurePoints() : p.campaignPoints(),
                book.available(w, p)
              )
            : 0;
        int xp = civic
          ? p.closureXp()
          : CARBON.equals(e.type)
            ? p.carbonXp()
            : p.campaignXp();
        var award = book.post(
          w,
          p,
          key,
          key.split("/")[0],
          points,
          xp,
          null,
          e.type
        );
        if (civic && points > 0) db.update(
          "INSERT INTO coupon(id,wallet_id,award_id,expires) VALUES(?,?,?,?)",
          bin(UUID.randomUUID()),
          bin(w),
          bin(award),
          ts(Instant.now().plus(Duration.ofDays(7)))
        );
        book.reconcile(w);
        outcome = "ACCEPTED";
      }
    }
    db.update(
      "INSERT INTO inbox(event_id,source_key,outcome) VALUES(?,?,?)",
      bin(e.eventId),
      key,
      outcome
    );
  }
}
