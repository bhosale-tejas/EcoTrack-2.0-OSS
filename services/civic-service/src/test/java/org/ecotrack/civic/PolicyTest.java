package org.ecotrack.civic;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class PolicyTest {

  final Policy policy = new Policy(1, 10, 5, 3, 60, 40, 5, 48, 24, 5242880, 75, 8, 24, 72);

  @Test
  void greatCircle() {
    assertEquals(0, Policy.distance(1, 2, 1, 2));
    assertEquals(111.195, Policy.distance(0, 179.5, 0, -179.5), 0.001);
    assertEquals(20015.087, Policy.distance(0, 0, 0, 180), 0.001);
  }

  @Test
  void normalizedLoad() {
    assertEquals(0.5, policy.score(5, 0) + policy.score(0, 1) * 1.5, 1e-10);
    assertEquals(1, policy.score(10, 3));
    assertTrue(policy.score(1, 0) < policy.score(0, 1));
    assertEquals(28800, policy.seconds(Policy.Priority.HIGH));
  }

  @Test
  void invalidWeights() {
    assertThrows(IllegalArgumentException.class, () ->
      new Policy(1, 10, 5, 3, 80, 40, 5, 48, 24, 5242880, 75, 8, 24, 72)
    );
  }

  @Test
  void roleIsolation() {
    var id = UUID.randomUUID();
    var admin = new Access.Actor(id, "ADMIN", Set.of("civic.read"));
    admin.require("civic.read");
    assertThrows(ResponseStatusException.class, () -> admin.require("civic.assign"));
    assertThrows(ResponseStatusException.class, () ->
      new Access.Actor(id, "WORKER", Set.of("civic.review")).require("civic.review")
    );
  }
}
