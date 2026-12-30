package org.ecotrack.reward;

import static org.ecotrack.reward.Awards.*;
import static org.ecotrack.reward.Store.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class RewardsTest {

  @Test
  void civicWorkerAttributionDoesNotChangeRecipient(@Autowired tools.jackson.databind.json.JsonMapper mapper) {
    var data = mapper.readValue("{\"citizenId\":\"" + user + "\",\"workerId\":\"" + UUID.randomUUID() + "\"}", Data.class);
    assertEquals(user, data.citizenId());
  }

  @Autowired
  Book book;

  final UUID user = UUID.randomUUID();

  Event event(String type, UUID aggregate, Data data) {
    return new Event(
      UUID.randomUUID(),
      type,
      aggregate,
      "test",
      Instant.now(),
      1,
      data
    );
  }

  Awards fixture() {
    var access = mock(Access.class);
    when(access.authorized(user)).thenReturn(true);
    return new Awards(book, access);
  }

  @Test
  void duplicateReclosureAndCap() {
    var awards = fixture();
    UUID complaint = UUID.randomUUID();
    var one = event(
      CIVIC,
      complaint,
      new Data(user, complaint, UUID.randomUUID(), null, null, null, null)
    );
    awards.accept(one);
    awards.accept(one);
    awards.accept(
      event(
        CIVIC,
        complaint,
        new Data(user, complaint, UUID.randomUUID(), null, null, null, null)
      )
    );
    var w = book.wallet(user);
    assertEquals(50, book.byId(w).xp());
    assertEquals(10, book.byId(w).balance());
    for (int i = 0; i < 5; i++) {
      var id = UUID.randomUUID();
      awards.accept(
        event(
          CIVIC,
          id,
          new Data(user, id, UUID.randomUUID(), null, null, null, null)
        )
      );
    }
    book.reconcile(w);
    assertEquals(50, book.byId(w).balance());
    assertEquals(300, book.byId(w).xp());
    var campaign = UUID.randomUUID();
    awards.accept(
      event(
        COMMUNITY,
        campaign,
        new Data(user, null, null, null, null, campaign, UUID.randomUUID())
      )
    );
    book.reconcile(w);
    assertEquals(50, book.byId(w).balance());
    assertEquals(325, book.byId(w).xp());
  }

  @Test
  void participationIsCappedAndCarbonOnlyGrantsXp() {
    var awards = fixture();
    var id = UUID.randomUUID();
    awards.accept(
      event(CARBON, id, new Data(user, null, null, id, 1, null, null))
    );
    var campaign = UUID.randomUUID();
    var participation = event(
      COMMUNITY,
      campaign,
      new Data(user, null, null, null, null, campaign, UUID.randomUUID())
    );
    awards.accept(participation);
    awards.accept(participation);
    awards.accept(event(COMMUNITY, campaign, participation.data()));
    var w = book.byId(book.wallet(user));
    assertEquals(35, w.xp());
    assertEquals(5, w.balance());
    assertThrows(IllegalArgumentException.class, () ->
      source(event(CARBON, id, new Data(user, null, null, id, 2, null, null)))
    );
  }

  @Test
  void pointsExpireOnceWithoutXp() {
    var w = book.wallet(user);
    var award = book.post(
      w,
      book.policy(),
      "fixture",
      "CIVIC",
      10,
      50,
      null,
      "fixture"
    );
    // Shift the disposable test clock for this credit.
    book
      .storage()
      .db.update(
        "UPDATE ledger SET expires=? WHERE id=?",
        ts(Instant.now().minusSeconds(1)),
        bin(award)
      );
    book.sweep();
    book.sweep();
    book.reconcile(w);
    assertEquals(0, book.byId(w).balance());
    assertEquals(50, book.byId(w).xp());
  }

  @Test
  void staleReservationRestoresOnlyUnexpiredLots() {
    var w = book.wallet(user);
    var p = book.policy();
    var first = book.post(w, p, "first", "CIVIC", 10, 50, null, "fixture");
    book.post(w, p, "second", "CIVIC", 10, 50, null, "fixture");
    var debit = book.debit(w, 15, "reserve", "REDEEM", user, "test");
    var db = book.storage().db;
    db.update(
      "UPDATE ledger SET expires=? WHERE id=?",
      ts(Instant.now().minusSeconds(2)),
      bin(first)
    );
    db.update("UPDATE reward_item SET stock=stock-1,funding=funding-1");
    db.update(
      "INSERT INTO redemption(id,wallet_id,reward_item_id,ledger_id,quantity,state,expires) VALUES(?,?,?,?,1,'PENDING',?)",
      bin(UUID.randomUUID()),
      bin(w),
      bin(new UUID(0, 1)),
      bin(debit),
      ts(Instant.now().minusSeconds(1))
    );
    book.sweep();
    book.sweep();
    book.reconcile(w);
    assertEquals(10, book.byId(w).balance());
    assertEquals(100, book.byId(w).xp());
    assertEquals(
      100,
      db.queryForObject("SELECT stock FROM reward_item", Integer.class)
    );
  }

  @Test
  void consecutiveUtcDays() {
    var now = LocalDate.of(2026, 1, 2);
    assertEquals(
      2,
      Views.streak(Set.of(now, now.minusDays(1), now.minusDays(3)), now)
    );
    assertEquals(0, Views.streak(Set.of(now.minusDays(2)), now));
  }
}
