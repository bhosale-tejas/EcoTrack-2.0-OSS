package org.ecotrack.ecomate;

import static org.ecotrack.ecomate.Store.*;

import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

record Usage(JdbcTemplate db, UUID job, UUID prompt) {
  record Rate(BigDecimal input, BigDecimal output) {
    Rate {
      if (
        input.signum() < 0 ||
        output.signum() < 0 ||
        input.compareTo(BigDecimal.valueOf(100000)) > 0 ||
        output.compareTo(BigDecimal.valueOf(100000)) > 0
      ) throw new IllegalArgumentException("Invalid rate");
    }

    BigDecimal cost(int in, int out) {
      return input
        .multiply(BigDecimal.valueOf(in))
        .add(output.multiply(BigDecimal.valueOf(out)))
        .movePointLeft(6)
        .setScale(9, java.math.RoundingMode.HALF_UP);
    }
  }

  class Attempt {

    final UUID id = UUID.randomUUID();
    final long start = System.nanoTime();
    final Rate rate;

    Attempt(String provider, String model, Rate rate) {
      this.rate = rate;
      state(
        db.update(
          """
          INSERT INTO provider_call(job_id,attempt_id,prompt_revision_id,provider,model,attempts,outcome)
          SELECT id,?,?,?, ?,1,'UNCERTAIN' FROM inference_job
          WHERE id=? AND status='RESERVED' AND expires>CURRENT_TIMESTAMP
          """,
          bin(id),
          bin(prompt),
          provider,
          model,
          bin(job)
        ) == 1
      );
    }

    void billed(int in, int out) {
      db.update(
        "UPDATE provider_call SET input_tokens=?,output_tokens=?,tokens=?,cost=? WHERE attempt_id=?",
        in,
        out,
        in + out,
        rate.cost(in, out),
        bin(id)
      );
    }

    void finish(String status) {
      db.update(
        "UPDATE provider_call SET outcome=?,duration_ms=? WHERE attempt_id=?",
        status,
        (System.nanoTime() - start) / 1000000,
        bin(id)
      );
    }
  }

  Attempt start(String provider, String model, Rate rate) {
    return new Attempt(provider, model, rate);
  }
}
