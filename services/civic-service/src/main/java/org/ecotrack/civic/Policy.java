package org.ecotrack.civic;

import static java.lang.StrictMath.*;

import java.util.*;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("civic.policy")
record Policy(
  int revision,
  double radius,
  int freshMinutes,
  int capacity,
  int distanceWeight,
  int loadWeight,
  int retryMinutes,
  int verifyHours,
  int retentionHours,
  int imageBytes,
  int warningPercent,
  int high,
  int medium,
  int low
) {
  enum Category {
    GARBAGE,
    WATER_LEAKAGE,
    ROAD_DAMAGE,
    STREET_LIGHT,
    TREE_FALL,
    OTHER,
  }

  enum Priority {
    HIGH,
    MEDIUM,
    LOW,
  }

  Policy {
    if (
      revision < 1 ||
      !Double.isFinite(radius) ||
      radius <= 0 ||
      freshMinutes <= 0 ||
      capacity <= 0 ||
      distanceWeight < 0 ||
      loadWeight < 0 ||
      distanceWeight + loadWeight != 100 ||
      retryMinutes <= 0 ||
      verifyHours <= 0 ||
      retentionHours <= 0 ||
      retentionHours > 24 ||
      freshMinutes > retentionHours * 60 ||
      imageBytes <= 0 ||
      imageBytes > 5242880 ||
      warningPercent <= 0 ||
      warningPercent >= 100 ||
      high <= 0 ||
      medium <= 0 ||
      low <= 0
    ) throw new IllegalArgumentException("Invalid Civic policy");
  }

  int seconds(Priority p) {
    return Math.multiplyExact(
      3600,
      switch (p) {
        case HIGH -> high;
        case MEDIUM -> medium;
        case LOW -> low;
      }
    );
  }

  static double distance(double a, double b, double x, double y) {
    double h =
      pow(sin(toRadians(x - a) / 2), 2) +
      cos(toRadians(a)) * cos(toRadians(x)) * pow(sin(toRadians(y - b) / 2), 2);
    return 12742 * asin(sqrt(min(1, h)));
  }

  double score(double km, int active) {
    return ((distanceWeight * km) / radius + (loadWeight * (double) active) / capacity) / 100;
  }

  // One-degree synthetic service areas. No external provider receives coordinates.
  static String area(double x, double y) {
    return (int) floor(x) + "," + (int) floor(y);
  }
}
