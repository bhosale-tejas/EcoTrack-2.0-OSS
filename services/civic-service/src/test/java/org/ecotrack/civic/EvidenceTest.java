package org.ecotrack.civic;

import static org.junit.jupiter.api.Assertions.*;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class EvidenceTest {

  @Test
  void jobBoundEvidence() {
    var owner = UUID.randomUUID();
    var worker = UUID.randomUUID();
    var job = new Dispatch.Job(
      UUID.randomUUID(),
      owner,
      "ASSIGNED",
      null,
      0,
      0,
      null,
      worker,
      null,
      null
    );
    job.read(new Access.Actor(owner, "CITIZEN", Set.of()));
    job.read(new Access.Actor(worker, "WORKER", Set.of()));
    for (String role : List.of("CITIZEN", "WORKER", "ADMIN", "SELLER"))
      assertThrows(ResponseStatusException.class, () ->
        job.read(new Access.Actor(UUID.randomUUID(), role, Set.of()))
      );
  }
}
