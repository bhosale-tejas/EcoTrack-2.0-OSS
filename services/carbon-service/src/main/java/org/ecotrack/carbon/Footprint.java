package org.ecotrack.carbon;

import static org.ecotrack.carbon.Store.*;

import java.math.*;
import java.time.*;
import java.util.*;

final class Footprint {

  static final Map<String, String> tips = Map.of(
    "transport",
    "Try combining trips or replacing a short drive with a walk.",
    "electricity",
    "Compare appliance use and switch off unused loads.",
    "cooking",
    "Use lids and batch cooking to reduce LPG use.",
    "food",
    "Plan portions to avoid surplus meals. Do not skip meals.",
    "shopping",
    "Consider repairing or borrowing before buying.",
    "waste",
    "Try reusable containers to reduce discarded packaging."
  );

  record Factor(
    UUID factorId,
    String activity,
    String region,
    String unit,
    BigDecimal coefficient,
    int revision,
    LocalDate effective,
    String source,
    String methodology
  ) {}

  record Line(
    UUID entryId,
    String period,
    Factor factor,
    BigDecimal quantity,
    BigDecimal co2e
  ) {}

  record Assessment(
    UUID assessmentId,
    String period,
    BigDecimal co2e,
    List<Line> entries,
    BigDecimal baseline,
    BigDecimal change
  ) {}

  static LocalDate month(String raw) {
    check(raw != null && raw.matches("[0-9]{4}-[0-9]{2}"));
    try {
      return YearMonth.parse(raw).atDay(1);
    } catch (DateTimeException bad) {
      throw new IllegalArgumentException();
    }
  }

  static BigDecimal number(BigDecimal n) {
    check(
      n != null &&
        n.signum() >= 0 &&
        n.scale() <= 9 &&
        n.scale() >= -12 &&
        n.compareTo(new BigDecimal("1000000000000")) <= 0
    );
    return n;
  }

  static BigDecimal calculate(BigDecimal quantity, String unit, Factor factor) {
    check(factor.unit.equals(unit));
    return number(
      number(quantity)
        .multiply(number(factor.coefficient))
        .setScale(9, RoundingMode.HALF_UP)
    );
  }

  static BigDecimal total(List<Line> lines) {
    BigDecimal sum = BigDecimal.ZERO;
    for (var line : lines) {
      var amount = calculate(line.quantity, line.factor.unit, line.factor);
      state(line.co2e.compareTo(amount) == 0);
      sum = sum.add(amount);
    }
    return sum;
  }

  static boolean candidate(
    LocalDate start,
    List<Line> entries,
    LocalDate today
  ) {
    return (
      !start.plusMonths(1).isAfter(today) &&
      entries.stream().allMatch(l -> "IN".equals(l.factor.region)) &&
      total(entries).signum() > 0 &&
      categories(entries).equals(tips.keySet()) &&
      entries.size() == tips.size()
    );
  }

  static Set<String> categories(List<Line> lines) {
    var names = new HashSet<String>();
    for (var line : lines) names.add(line.factor.activity);
    return names;
  }

  // Reprice the earliest comparable mix at the displayed month's frozen rates.
  static BigDecimal baseline(List<Line> first, List<Line> now) {
    check(categories(first).equals(categories(now)));
    BigDecimal sum = BigDecimal.ZERO;
    for (var line : now) {
      var prior = first
        .stream()
        .filter(x -> x.factor.activity.equals(line.factor.activity))
        .findFirst()
        .orElseThrow();
      check(prior.factor.region.equals(line.factor.region));
      sum = sum.add(calculate(prior.quantity, prior.factor.unit, line.factor));
    }
    return sum;
  }
}
