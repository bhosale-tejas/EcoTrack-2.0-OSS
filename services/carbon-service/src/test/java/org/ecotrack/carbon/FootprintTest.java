package org.ecotrack.carbon;

import static org.ecotrack.carbon.Footprint.*;
import static org.junit.jupiter.api.Assertions.*;

import java.math.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class FootprintTest {

  Line line(String category, String q, String rate) {
    var f = new Factor(
      UUID.randomUUID(),
      category,
      "IN",
      "km",
      new BigDecimal(rate),
      1,
      LocalDate.of(2000, 1, 1),
      "synthetic",
      "fixture"
    );
    var amount = new BigDecimal(q);
    return new Line(
      UUID.randomUUID(),
      "2025-02",
      f,
      amount,
      calculate(amount, "km", f)
    );
  }

  @Test
  void roundsOncePerLine() {
    assertEquals(
      "0.000000001",
      line("transport", "0.5", "0.000000001").co2e().toPlainString()
    );
    assertEquals(
      "0.000000000",
      line("transport", "0.4", "0.000000001").co2e().toPlainString()
    );
    assertEquals(
      "2.469135780",
      line("transport", "1.23456789", "2").co2e().toPlainString()
    );
  }

  @Test
  void rejectsIncompatibleOrOutOfRange() {
    var f = line("transport", "1", "1").factor();
    assertThrows(ResponseStatusException.class, () ->
      calculate(BigDecimal.ONE, "kWh", f)
    );
    for (var value : List.of("-1", "1e-10", "1000000000001"))
      assertThrows(ResponseStatusException.class, () ->
        number(new BigDecimal(value))
      );
    assertThrows(ResponseStatusException.class, () ->
      line("transport", "100000000", "100000000")
    );
    assertThrows(IllegalArgumentException.class, () -> month("2025-13"));
  }

  @Test
  void historicalChangeUsesComparableBasket() {
    var old = line("transport", "10", "0.15");
    var current = line("transport", "8", "0.4");
    assertEquals(
      "4.000000000",
      baseline(List.of(old), List.of(current)).toPlainString()
    );
    assertEquals("1.500000000", total(List.of(old)).toPlainString());
    assertThrows(ResponseStatusException.class, () ->
      baseline(List.of(old), List.of(line("food", "8", "0.4")))
    );
  }

  @Test
  void eligibilityRequiresFullClosedPositiveMonth() {
    var lines = tips
      .keySet()
      .stream()
      .map(k -> line(k, "1", "1"))
      .toList();
    var start = month("2025-02");
    assertTrue(candidate(start, lines, start.plusMonths(1)));
    assertFalse(candidate(start, lines, start.plusDays(27)));
    assertFalse(candidate(start, lines.subList(1, 6), start.plusMonths(1)));
    assertFalse(
      candidate(
        start,
        tips
          .keySet()
          .stream()
          .map(k -> line(k, "0", "1"))
          .toList(),
        start.plusMonths(1)
      )
    );
  }

  @Test
  void inconsistencyFailsClosed() {
    var l = line("transport", "10", "0.1");
    assertThrows(ResponseStatusException.class, () ->
      total(
        List.of(
          new Line(
            l.entryId(),
            l.period(),
            l.factor(),
            l.quantity(),
            BigDecimal.ZERO
          )
        )
      )
    );
  }
}
