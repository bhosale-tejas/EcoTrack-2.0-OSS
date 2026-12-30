package org.ecotrack.carbon;

import static org.ecotrack.carbon.Footprint.*;
import static org.ecotrack.carbon.Store.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

// Synthetic preview fixtures are immutable. Add new IDs and revisions for later releases.
final class Catalogue {

  static final String SOURCE =
    "Synthetic · FR preview fixtures v1 · no measured data";

  private static Factor reference(
    int id,
    String activity,
    String unit,
    String coefficient,
    String scope
  ) {
    return new Factor(
      new UUID(0x4652505245560001L, id),
      activity,
      "FR",
      unit,
      new BigDecimal(coefficient),
      1,
      LocalDate.of(2026, 12, 1),
      SOURCE,
      scope + " · Uncertainty not quantified"
    );
  }

  static final List<Factor> FR = List.of(
    reference(
      1,
      "transport",
      "bus km",
      "0.1",
      "Synthetic test case 1. Not for reporting"
    ),
    reference(
      2,
      "electricity",
      "kWh",
      "0.2",
      "Synthetic test case 2. Not for reporting"
    ),
    reference(
      3,
      "cooking",
      "kg butane",
      "0.3",
      "Synthetic test case 3. Not for reporting"
    ),
    reference(
      4,
      "food",
      "egg meal",
      "0.4",
      "Synthetic test case 4. Not for reporting"
    ),
    reference(
      5,
      "shopping",
      "cotton T-shirt",
      "0.5",
      "Synthetic test case 5. Not for reporting"
    ),
    reference(
      6,
      "waste",
      "kg PET",
      "0.6",
      "Synthetic test case 6. Not for reporting"
    )
  );

  static BigDecimal convert(BigDecimal quantity, String unit, Factor factor) {
    number(quantity);
    if (factor.unit().equals(unit)) return quantity;
    String smaller = switch (factor.unit()) {
      case "km" -> "m";
      case "bus km" -> "bus m";
      case "kWh" -> "Wh";
      case "kg" -> "g";
      case "kg butane" -> "g butane";
      case "kg PET" -> "g PET";
      case "kg LPG" -> "g LPG";
      default -> "";
    };
    check(!smaller.isEmpty() && smaller.equals(unit));
    // Reject sub-storage precision instead of silently rounding a positive activity to zero.
    return number(quantity.movePointLeft(3).stripTrailingZeros());
  }
}
