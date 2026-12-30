package org.ecotrack.community;

import static org.ecotrack.community.Space.*;
import static org.ecotrack.community.Store.*;

import java.time.*;
import java.util.*;
import java.util.regex.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/community")
@Transactional
class Posts {

  private final Space s;
  private final JdbcTemplate db;

  Posts(Space s) {
    this.s = s;
    db = s.db;
  }

  record NewPost(
    String text,
    List<UUID> mediaIds,
    String visibility,
    UUID groupId,
    String region
  ) {}

  record Edit(String text, String visibility) {}

  record Reply(String text, UUID parentId) {}

  record Reaction(String kind) {}

  record Comment(UUID replyId, UUID parentId, String handle, String text) {}

  record Card(
    UUID postId,
    String text,
    UUID accountId,
    String handle,
    String visibility,
    UUID groupId,
    String region,
    List<UUID> mediaIds,
    List<String> tags,
    int reactions,
    String reaction,
    boolean bookmarked,
    boolean following,
    boolean mine,
    boolean canArchive,
    boolean canInteract
  ) {}

  static final Set<String> regions = Set.of(
    "NORTH",
    "SOUTH",
    "EAST",
    "WEST",
    "CENTRAL",
    "NORTHEAST"
  );
  static final Pattern tokens = Pattern.compile(
    "(?<![\\p{L}\\p{N}_])([#@])([\\p{L}\\p{M}\\p{N}_]{1,48})(?![\\p{L}\\p{M}\\p{N}_])"
  );

  void index(UUID id, String body, UUID group) {
    db.update("DELETE FROM post_tag WHERE post_id=?", bin(id));
    db.update("DELETE FROM mention WHERE post_id=?", bin(id));
    var found = tokens.matcher(body);
    var seen = new HashSet<String>();
    while (found.find()) {
      String word = found.group(2).toLowerCase(Locale.ROOT);
      if (!seen.add(found.group(1) + word)) continue;
      check(seen.size() <= 20);
      if (found.group(1).equals("#")) db.update(
        "INSERT INTO post_tag VALUES(?,?)",
        bin(id),
        word
      );
      else {
        var users = db.queryForList(
          "SELECT account_ref FROM profile_ref WHERE handle=?",
          byte[].class,
          word
        );
        if (
          !users.isEmpty() && s.allowed(group, uuid(users.getFirst()))
        ) db.update(
          "INSERT INTO mention VALUES(?,?)",
          bin(id),
          users.getFirst()
        );
      }
    }
    s.signal(id, body);
  }

  @PostMapping("/posts")
  Map<String, ?> create(@RequestBody NewPost post) {
    var actor = s.citizen();
    return s.write(post, () -> {
      check(
        (post.groupId == null ? "PUBLIC" : "GROUP").equals(post.visibility)
      );
      if (post.groupId != null) permit(s.member(post.groupId, actor));
      check(post.region == null || regions.contains(post.region));
      var id = UUID.randomUUID();
      db.update(
        "INSERT INTO post(id,author,body,region,visibility,group_id) VALUES(?,?,?,?,?,?)",
        bin(id),
        bin(actor),
        clean(post.text, 3000),
        post.region,
        post.visibility,
        key(post.groupId)
      );
      Media.attach(db, actor, post.mediaIds, id, null);
      index(id, post.text, post.groupId);
      return Map.of("postId", id);
    });
  }

  @PatchMapping("/posts/{id}")
  Map<String, ?> edit(@PathVariable UUID id, @RequestBody Edit body) {
    var actor = s.citizen();
    return s.write(body, () -> {
      s.interact(id);
      var p = s.row("SELECT * FROM post WHERE id=?", bin(id));
      permit(actor.equals(ref(p, "author")));
      check(p.get("visibility").equals(body.visibility));
      db.update(
        "UPDATE post SET body=? WHERE id=?",
        clean(body.text, 3000),
        bin(id)
      );
      index(id, body.text, ref(p, "group_id"));
      s.audit(id, "EDIT", "Author edit");
      return Map.of("postId", id);
    });
  }

  @DeleteMapping("/posts/{id}")
  Map<String, ?> archive(@PathVariable UUID id) {
    var actor = s.citizen();
    return s.write(id, () -> {
      s.view(id);
      var p = s.row("SELECT author,group_id FROM post WHERE id=?", bin(id));
      var g = ref(p, "group_id");
      permit(
        actor.equals(ref(p, "author")) || (g != null && s.manager(g, actor))
      );
      db.update("UPDATE post SET archived=TRUE WHERE id=?", bin(id));
      s.audit(id, "ARCHIVE", "Community archive");
      return Map.of("postId", id);
    });
  }

  @PostMapping("/posts/{id}/replies")
  Map<String, ?> add(@PathVariable UUID id, @RequestBody Reply body) {
    var actor = s.citizen();
    return s.write(body, () -> {
      s.interact(id);
      if (body.parentId != null) visible(
        s.exists(
          "SELECT id FROM reply WHERE id=? AND post_id=? AND hidden=FALSE",
          bin(body.parentId),
          bin(id)
        )
      );
      var rid = UUID.randomUUID();
      db.update(
        "INSERT INTO reply(id,post_id,parent_id,author,body) VALUES(?,?,?,?,?)",
        bin(rid),
        bin(id),
        key(body.parentId),
        bin(actor),
        clean(body.text, 1000)
      );
      s.signal(rid, body.text);
      return Map.of("replyId", rid);
    });
  }

  @GetMapping("/posts/{id}/replies")
  Map<String, ?> comments(
    @PathVariable UUID id,
    @RequestParam(defaultValue = "0") long cursor,
    @RequestParam(defaultValue = "20") int limit
  ) {
    s.view(id);
    check(cursor >= 0 && limit > 0 && limit <= 100);
    var items = new ArrayList<Comment>();
    long last = 0;
    boolean more = false;
    for (var r : db.queryForList(
      "SELECT * FROM reply WHERE post_id=? AND seq>? AND hidden=FALSE ORDER BY seq LIMIT ?",
      bin(id),
      cursor,
      limit + 1
    )) {
      if (items.size() == limit) {
        more = true;
        break;
      }
      items.add(
        new Comment(
          ref(r, "id"),
          ref(r, "parent_id"),
          s.handle(ref(r, "author")),
          (String) r.get("body")
        )
      );
      last = ((Number) r.get("seq")).longValue();
    }
    return page(items, more ? String.valueOf(last) : null);
  }

  @PutMapping("/posts/{id}/reactions")
  Map<String, ?> react(@PathVariable UUID id, @RequestBody Reaction body) {
    var actor = s.citizen();
    return s.write(body, () -> {
      s.interact(id);
      check(
        body.kind != null &&
          Set.of("LIKE", "SUPPORT", "INSIGHTFUL").contains(body.kind)
      );
      var rid = UUID.randomUUID();
      db.update(
        "INSERT INTO reaction VALUES(?,?,?,?)",
        bin(rid),
        bin(id),
        bin(actor),
        body.kind
      );
      return Map.of("reactionId", rid);
    });
  }

  @PutMapping("/posts/{id}/bookmark")
  Map<String, ?> mark(@PathVariable UUID id) {
    var actor = s.citizen();
    return s.write(id, () -> {
      s.view(id);
      var bid = UUID.randomUUID();
      db.update(
        "INSERT INTO bookmark VALUES(?,?,?)",
        bin(bid),
        bin(id),
        bin(actor)
      );
      return Map.of("bookmarkId", bid);
    });
  }

  @PutMapping("/follows/{id}")
  Map<String, ?> follow(@PathVariable UUID id) {
    var actor = s.citizen();
    return s.write(id, () -> {
      check(!actor.equals(id));
      visible(
        db
          .queryForList(
            "SELECT id FROM post WHERE author=?",
            byte[].class,
            bin(id)
          )
          .stream()
          .anyMatch(p -> s.readable(uuid(p), actor))
      );
      db.update("INSERT INTO follow VALUES(?,?)", bin(actor), bin(id));
      return Map.of("accountId", id);
    });
  }

  @DeleteMapping({
    "/posts/{id}/bookmark",
    "/posts/{id}/reactions",
    "/follows/{id}",
  })
  Map<String, ?> remove(
    @PathVariable UUID id,
    jakarta.servlet.http.HttpServletRequest req
  ) {
    var actor = s.citizen();
    return s.write(id, () -> {
      String path = req.getRequestURI();
      if (path.contains("/follows/")) db.update(
        "DELETE FROM follow WHERE actor=? AND target=?",
        bin(actor),
        bin(id)
      );
      else db.update(
        "DELETE FROM " +
          (path.endsWith("/bookmark") ? "bookmark" : "reaction") +
          " WHERE actor=? AND post_id=?",
        bin(actor),
        bin(id)
      );
      return Map.of("removed", true);
    });
  }

  @GetMapping("/posts/{id}")
  Card detail(@PathVariable UUID id) {
    var actor = s.citizen();
    s.view(id);
    var row = s.row("SELECT * FROM post WHERE id=?", bin(id));
    var g = ref(row, "group_id");
    var owner = ref(row, "author");
    return new Card(
      id,
      (String) row.get("body"),
      owner,
      s.handle(owner),
      (String) row.get("visibility"),
      g,
      (String) row.get("region"),
      db.query(
        "SELECT id FROM media WHERE post_id=?",
        (r, i) -> uuid(r.getBytes(1)),
        bin(id)
      ),
      db.queryForList(
        "SELECT tag FROM post_tag WHERE post_id=? ORDER BY tag",
        String.class,
        bin(id)
      ),
      db.queryForObject(
        "SELECT COUNT(*) FROM reaction WHERE post_id=?",
        Integer.class,
        bin(id)
      ),
      db
        .queryForList(
          "SELECT kind FROM reaction WHERE post_id=? AND actor=?",
          String.class,
          bin(id),
          bin(actor)
        )
        .stream()
        .findFirst()
        .orElse(""),
      s.exists(
        "SELECT id FROM bookmark WHERE post_id=? AND actor=?",
        bin(id),
        bin(actor)
      ),
      s.exists(
        "SELECT actor FROM follow WHERE actor=? AND target=?",
        bin(actor),
        bin(owner)
      ),
      actor.equals(owner),
      actor.equals(owner) || (g != null && s.manager(g, actor)),
      g == null || s.member(g, actor)
    );
  }

  record Snapshot(
    UUID viewer,
    String sort,
    String filter,
    List<UUID> ids,
    Instant expires
  ) {}

  private final LinkedHashMap<String, Snapshot> pages = new LinkedHashMap<>();

  static Map<String, ?> page(List<?> items, String next) {
    var response = new HashMap<String, Object>();
    response.put("items", items);
    response.put("nextCursor", next);
    return response;
  }

  @GetMapping("/feed")
  Map<String, ?> feed(
    @RequestParam(defaultValue = "latest") String sort,
    @RequestParam(defaultValue = "") String filter,
    @RequestParam(required = false) String cursor,
    @RequestParam(defaultValue = "20") int limit
  ) {
    var actor = s.citizen();
    check(limit >= 1 && limit <= 100 && filter.length() <= 64);
    List<UUID> ids;
    if (cursor != null) {
      Snapshot p;
      synchronized (pages) {
        p = pages.get(cursor);
      }
      visible(
        p != null &&
          p.viewer.equals(actor) &&
          p.expires.isAfter(Instant.now()) &&
          p.sort.equals(sort) &&
          p.filter.equals(filter)
      );
      ids = p.ids;
    } else {
      String order = "p.seq DESC";
      String where = switch (sort) {
        case "latest", "trending", "recommended" -> "1=1";
        case "following" -> "f.actor IS NOT NULL";
        case "mentions" -> "m.account_ref IS NOT NULL";
        case "saved" -> "b.actor IS NOT NULL";
        case "regional" -> {
          check(regions.contains(filter));
          yield "p.region=?";
        }
        case "group" -> "p.group_id=?";
        default -> throw new IllegalArgumentException();
      };
      if (sort.equals("trending")) order =
        "(SELECT COUNT(*) FROM reaction r WHERE r.post_id=p.id)+(SELECT COUNT(*) FROM reply r WHERE r.post_id=p.id AND r.hidden=FALSE) DESC,p.seq DESC";
      if (sort.equals("recommended")) order =
        "CASE WHEN m.account_ref IS NOT NULL THEN 2 WHEN f.actor IS NOT NULL THEN 1 ELSE 0 END DESC,p.seq DESC";
      var args = new ArrayList<Object>(
        List.of(bin(actor), bin(actor), bin(actor))
      );
      if (sort.equals("regional")) args.add(filter);
      else if (sort.equals("group")) args.add(bin(UUID.fromString(filter)));
      else if (!filter.isBlank()) {
        where +=
          " AND EXISTS(SELECT 1 FROM post_tag t WHERE t.post_id=p.id AND t.tag=?)";
        args.add(filter.toLowerCase(Locale.ROOT));
      }
      ids = db
        .query(
          "SELECT p.id FROM post p LEFT JOIN follow f ON f.target=p.author AND f.actor=? LEFT JOIN mention m ON m.post_id=p.id AND m.account_ref=? LEFT JOIN bookmark b ON b.post_id=p.id AND b.actor=? WHERE p.hidden=FALSE AND p.archived=FALSE AND " +
            where +
            " ORDER BY " +
            order,
          (r, i) -> uuid(r.getBytes(1)),
          args.toArray()
        )
        .stream()
        .filter(id -> s.readable(id, actor))
        .toList();
    }
    List<Card> cards = new ArrayList<>();
    int i = 0;
    while (i < ids.size() && cards.size() < limit) {
      UUID id = ids.get(i++);
      if (s.readable(id, actor)) cards.add(detail(id));
    }
    String next = null;
    if (i < ids.size()) {
      next = UUID.randomUUID().toString();
      synchronized (pages) {
        pages.values().removeIf(p -> p.expires.isBefore(Instant.now()));
        if (pages.size() >= 500) pages.pollFirstEntry();
        pages.put(
          next,
          new Snapshot(
            actor,
            sort,
            filter,
            ids.subList(i, ids.size()),
            Instant.now().plusSeconds(600)
          )
        );
      }
    }
    return page(cards, next);
  }
}
