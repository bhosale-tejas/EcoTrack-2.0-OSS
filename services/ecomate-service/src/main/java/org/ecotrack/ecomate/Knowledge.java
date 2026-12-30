package org.ecotrack.ecomate;

import static org.ecotrack.ecomate.Store.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

interface Retrieval {
  record Passage(UUID knowledgeId, String source, String text, int revision) {}

  Optional<Passage> find(String topic, String locale);

  default List<Passage> library() {
    return List.of();
  }
}

interface VectorIndex {
  List<UUID> nearest(double[] vector, int limit);
}

class VectorRetrieval implements Retrieval {

  interface Encoder {
    double[] encode(String input);
  }

  final Encoder encoder;
  final VectorIndex index;
  final Knowledge curated;

  VectorRetrieval(Encoder encoder, VectorIndex index, Knowledge curated) {
    this.encoder = encoder;
    this.index = index;
    this.curated = curated;
  }

  public Optional<Passage> find(String topic, String locale) {
    var ids = index.nearest(encoder.encode(topic), 3);
    return curated
      .find(topic, locale)
      .filter(p -> ids.contains(p.knowledgeId()));
  }
}

@Component
class Knowledge implements Retrieval {

  private final JdbcTemplate db;

  Knowledge(JdbcTemplate db) {
    this.db = db;
  }

  static final String SOURCE = "docs/ECOMATE.md#materials";
  static final List<String> editions = List.of(
    "Paper and cardboard belong to the PAPER group in EcoMate.",
    "EcoMate groups paper and cardboard together. Classification alone cannot determine local recycling eligibility."
  );
  static final List<String> notices = List.of(
    "No verified local disposal guidance available.",
    "स्थानीय निपटान की सत्यापित जानकारी उपलब्ध नहीं है।",
    "स्थानिक विल्हेवाटीची पडताळलेली माहिती उपलब्ध नाही."
  );

  public Optional<Passage> find(String topic, String locale) {
    return reviewed(
      "WHERE topic=? AND locale=? ORDER BY revision DESC LIMIT 1",
      topic,
      locale
    )
      .stream()
      .findFirst();
  }

  public List<Passage> library() {
    return reviewed(
      "ORDER BY CASE WHEN source_uri='docs/ECOMATE.md#materials' THEN 0 ELSE 1 END,source_uri,revision DESC"
    );
  }

  private List<Passage> reviewed(String clause, Object... args) {
    return db.query(
      "SELECT * FROM knowledge " + clause,
      (rs, n) -> {
        String text = rs.getString("body"),
          source = rs.getString("source_uri");
        state(
          digest(text.getBytes(StandardCharsets.UTF_8)).equals(
            rs.getString("checksum")
          )
        );
        return new Passage(
          uuid(rs.getBytes("id")),
          source.startsWith("docs/") ? SOURCE : source.split("#")[0],
          text,
          rs.getInt("revision")
        );
      },
      args
    );
  }

  UUID publish(String source, String body) {
    int rev = editions.indexOf(body) + 1;
    check(SOURCE.equals(source) && rev > 0);
    state(
      rev ==
        1 +
          db.queryForObject(
            "SELECT COALESCE(MAX(revision),0) FROM knowledge WHERE source_uri=?",
            Integer.class,
            source
          )
    );
    var id = UUID.randomUUID();
    db.update(
      "INSERT INTO knowledge(id,source_uri,revision,body,checksum,published) VALUES(?,?,?,?,?,CURRENT_TIMESTAMP)",
      bin(id),
      source,
      rev,
      body,
      digest(body.getBytes(StandardCharsets.UTF_8))
    );
    return id;
  }
}
