import { useEffect, useState, type ReactNode } from "react";
import { api } from "../identity/client";
import "./community.css";
type Group = {
  groupId: string;
  name: string;
  visibility: string;
  role: string;
  members: { accountId: string; handle: string; role: string }[];
};
type Groups = { items: Group[]; accountId: string; handle: string };
type Campaign = {
  campaignId: string;
  title: string;
  starts: string;
  ends: string;
  canRegister: boolean;
  organizer: boolean;
  participants: { participantId: string; handle: string; verified: boolean }[];
};
type Post = {
  postId: string;
  accountId: string;
  handle: string;
  text: string;
  region?: string;
  visibility: string;
  mediaIds: string[];
  mine: boolean;
  following: boolean;
  bookmarked: boolean;
  canInteract: boolean;
  canArchive: boolean;
  reactions: number;
  reaction: string;
};
type Reply = {
  replyId: string;
  parentId?: string;
  text: string;
  handle: string;
};
type Article = {
  articleId: string;
  text: string;
  revision: number;
  source: string;
  publishAt?: string;
};
type Report = {
  reportId: string;
  signal: string;
  text: string;
  decision: string;
  reason: string;
  appeal: string;
  outcome: string;
  canReview: boolean;
};
type Page<T> = { items: T[]; nextCursor?: string };
type Config = { id: string; keyword: string; revision: number };
const request = <T,>(url: string, m = "GET", data?: unknown) =>
  api<T>(url, m, data, "community");
const date = (s: string) => new Date(s).toLocaleString();
const regions = ["NORTH", "SOUTH", "EAST", "WEST", "CENTRAL", "NORTHEAST"];
const options = (values: string[]) =>
  values.map((v) => <option key={v}>{v}</option>);
const member = (g: Group) => ["OWNER", "MODERATOR", "MEMBER"].includes(g.role);
function Form({
  children,
  label,
  send,
}: {
  children: ReactNode;
  label: string;
  send: (data: Record<string, string>, form: FormData) => Promise<void>;
}) {
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        const f = e.currentTarget,
          d = new FormData(f);
        void send(Object.fromEntries(d) as Record<string, string>, d)
          .then(() => {
            if (f.isConnected) f.reset();
          })
          .catch(() => {});
      }}
    >
      {children}
      <button className="action">{label}</button>
    </form>
  );
}
function upload(proof = false) {
  return (
    <label>
      {proof ? "Attendance evidence" : "Photo · optional"}
      <input
        type="file"
        name="file"
        accept="image/png,image/jpeg"
        required={proof}
      />
    </label>
  );
}
async function images(form: FormData) {
  const f = form.get("file") as File;
  if (!f?.size) return [];
  const body = new FormData();
  body.append("file", f);
  return [(await request<{ fileId: string }>("files", "POST", body)).fileId];
}
type Rights = { admin: boolean; publish: boolean; moderate: boolean };
export function Community({ admin, publish, moderate }: Rights) {
  const tabs = admin
    ? [
        ...(moderate ? ["Reports", "Settings"] : []),
        ...(publish ? ["Articles"] : []),
      ]
    : ["Feed", "Groups", "Campaigns", "Articles", "Appeals"];
  const link = !admin && new URLSearchParams(location.search).get("post");
  const [tab, setTab] = useState(""),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  const [groups, setGroups] = useState<Groups>({
    items: [],
    handle: "",
    accountId: "",
  });
  const [posts, setPosts] = useState<Page<Post>>({ items: [] }),
    [query, setQuery] = useState("feed");
  const [events, setEvents] = useState<Campaign[]>([]),
    [articles, setArticles] = useState<Article[]>([]),
    [reports, setReports] = useState<Report[]>([]),
    [config, setConfig] = useState<Config>();
  const [thread, setThread] = useState(""),
    [replies, setReplies] = useState<Page<Reply>>({ items: [] });
  async function task(fn: () => Promise<void>) {
    setError("");
    setBusy(true);
    try {
      await fn();
    } catch (e) {
      setError((e as Error).message);
      throw e;
    } finally {
      setBusy(false);
    }
  }
  async function load(name: string, url = query, more = false) {
    if (["Feed", "Groups", "Campaigns"].includes(name))
      setGroups(await request<Groups>("groups"));
    if (name === "Feed") {
      const page: Page<Post> = url.startsWith("posts/")
        ? { items: [await request<Post>(url)] }
        : await request(
            url +
              (more
                ? (url.includes("?") ? "&" : "?") + "cursor=" + posts.nextCursor
                : ""),
          );
      setPosts(
        more ? { ...page, items: [...posts.items, ...page.items] } : page,
      );
      setQuery(url);
    }
    if (name === "Campaigns")
      setEvents((await request<Page<Campaign>>("campaigns")).items);
    if (name === "Articles")
      setArticles((await request<Page<Article>>("articles")).items);
    if (name === "Reports" || name === "Appeals")
      setReports((await request<Page<Report>>("reports")).items);
    if (name === "Settings") setConfig(await request<Config>("configuration"));
    setThread("");
    setTab(name);
  }
  const go = (name: string, url = "feed", more = false) =>
    void task(() => load(name, url, more)).catch(() => {});
  useEffect(() => {
    if (link && /^[a-f0-9-]{36}$/.test(link)) go("Feed", "posts/" + link);
  }, [link]);
  const save = (url: string, data?: unknown, method = "POST", after = query) =>
    task(async () => {
      await request(url, method, data);
      await load(tab, after);
    });
  const act = (
    label: string,
    url: string,
    data?: unknown,
    m = "POST",
    after = query,
  ) => (
    <button onClick={() => void save(url, data, m, after).catch(() => {})}>
      {label}
    </button>
  );
  const flag = (id: string) => (
    <details>
      <summary>Report</summary>
      <Form
        label="Send report"
        send={(d) => save("reports", { resourceId: id, reason: d.reason })}
      >
        <input placeholder="Report reason" required name="reason" />
      </Form>
    </details>
  );
  const groupSelect = (manage = false) => (
    <label>
      Audience
      <select name="groupId">
        <option value="">Public</option>
        {groups.items
          .filter((g) => member(g) && (!manage || g.role !== "MEMBER"))
          .map((g) => (
            <option key={g.groupId} value={g.groupId}>
              {g.name} · {g.visibility}
            </option>
          ))}
      </select>
    </label>
  );
  async function comments(path: string, more = false) {
    const page = await request<Page<Reply>>(
      path + "/replies" + (more ? "?cursor=" + replies.nextCursor : ""),
    );
    setReplies(
      more ? { ...page, items: [...replies.items, ...page.items] } : page,
    );
    setThread(path);
  }
  function discussion(p: Post, path: string) {
    const reply = (parentId?: string) =>
      p.canInteract && (
        <Form
          label="Reply"
          send={(d) =>
            task(async () => {
              await request(path + "/replies", "POST", {
                text: d.text,
                parentId,
              });
              await comments(path);
            })
          }
        >
          <input required placeholder="Write a reply" name="text" />
        </Form>
      );
    return (
      <>
        <button onClick={() => void task(() => comments(path)).catch(() => {})}>
          Discussion
        </button>
        {thread === path && (
          <div>
            {reply()}
            {replies.items.map((r) => (
              <div
                key={r.replyId}
                className={r.parentId ? "ml-6 border-l pl-3" : ""}
              >
                <strong>@{r.handle}</strong>{" "}
                {r.parentId &&
                  "↳ @" +
                    (replies.items.find((x) => x.replyId === r.parentId)
                      ?.handle ?? "hidden")}{" "}
                {r.text}
                <details>
                  <summary>Respond</summary>
                  {reply(r.replyId)}
                  {flag(r.replyId)}
                </details>
              </div>
            ))}
            {replies.nextCursor && (
              <button
                onClick={() =>
                  void task(() => comments(path, true)).catch(() => {})
                }
              >
                More replies
              </button>
            )}
          </div>
        )}
      </>
    );
  }
  return (
    <section aria-label="EcoConnect" className="panel my-5 connect break-words">
      <fieldset disabled={busy}>
        <legend className="font-bold text-xl">EcoConnect</legend>
        <nav>
          {tabs.map((t) => (
            <button key={t} aria-pressed={tab === t} onClick={() => go(t)}>
              {t}
            </button>
          ))}
        </nav>
        {error && <p role="alert">{error}</p>}
        {busy && <p role="status">Updating…</p>}
        {tab === "Feed" && (
          <>
            <p>
              Posting as @{groups.handle} · Use #tags and @handles. Keep exact
              locations private.
            </p>
            <Form
              label="Share post"
              send={(d, f) =>
                task(async () => {
                  await request("posts", "POST", {
                    text: d.text,
                    region: d.region || undefined,
                    groupId: d.groupId || undefined,
                    visibility: d.groupId ? "GROUP" : "PUBLIC",
                    mediaIds: await images(f),
                  });
                  await load("Feed", "feed");
                })
              }
            >
              <textarea
                name="text"
                required
                placeholder="Share a local initiative"
                maxLength={3000}
              />
              {groupSelect()}
              <label>
                Region
                <select name="region">
                  <option value="">Undisclosed</option>
                  {options(regions)}
                </select>
              </label>
              {upload()}
            </Form>
            <Form
              label="Show feed"
              send={(d) =>
                task(() =>
                  load(
                    "Feed",
                    "feed?sort=" +
                      d.sort +
                      "&filter=" +
                      encodeURIComponent(
                        d.sort === "regional"
                          ? d.area
                          : d.tag.replace(/^#/, ""),
                      ),
                  ),
                )
              }
            >
              <select name="sort" aria-label="Feed order">
                {options([
                  "latest",
                  "trending",
                  "following",
                  "recommended",
                  "mentions",
                  "saved",
                  "regional",
                ])}
              </select>
              <select aria-label="Regional feed" name="area">
                {options(regions)}
              </select>
              <input name="tag" placeholder="#tag" />
            </Form>
            {!posts.items.length && <p>No visible posts here.</p>}
            {posts.items.map((p) => {
              const path = "posts/" + p.postId;
              return (
                <article key={path}>
                  <a href={"/citizen?post=" + p.postId}>
                    @{p.handle} · Permalink
                  </a>{" "}
                  {p.region} · {p.visibility}
                  <p className="whitespace-pre-wrap my-3">{p.text}</p>
                  {p.mediaIds.map((id) => (
                    <img
                      key={id}
                      loading="lazy"
                      className="max-h-72 rounded"
                      src={"/api/v1/community/files/" + id}
                      alt="Community upload"
                    />
                  ))}
                  {p.reactions} reactions{" "}
                  {p.canInteract &&
                    (p.reaction
                      ? act(
                          "Undo " + p.reaction,
                          path + "/reactions",
                          undefined,
                          "DELETE",
                        )
                      : ["LIKE", "SUPPORT", "INSIGHTFUL"].map((kind) => (
                          <span key={kind}>
                            {act(kind, path + "/reactions", { kind }, "PUT")}
                          </span>
                        )))}
                  {act(
                    p.bookmarked ? "Unsave" : "Save",
                    path + "/bookmark",
                    undefined,
                    p.bookmarked ? "DELETE" : "PUT",
                  )}
                  {!p.mine &&
                    act(
                      p.following ? "Unfollow" : "Follow",
                      "follows/" + p.accountId,
                      undefined,
                      p.following ? "DELETE" : "PUT",
                    )}
                  {p.mine ? (
                    <details>
                      <summary>Edit post</summary>
                      <Form
                        label="Save changes"
                        send={(d) =>
                          save(
                            path,
                            { text: d.text, visibility: p.visibility },
                            "PATCH",
                          )
                        }
                      >
                        <textarea required defaultValue={p.text} name="text" />
                      </Form>
                    </details>
                  ) : (
                    flag(p.postId)
                  )}
                  {p.canArchive &&
                    act("Archive", path, undefined, "DELETE", "feed")}
                  {discussion(p, path)}
                </article>
              );
            })}
            {posts.nextCursor && (
              <button onClick={() => go("Feed", query, true)}>
                More posts
              </button>
            )}
          </>
        )}
        {tab === "Groups" && (
          <>
            <Form label="Create group" send={(d) => save("groups", d)}>
              <input required name="name" placeholder="Group name" />
              <select aria-label="Group visibility" name="visibility">
                {options(["PUBLIC", "PRIVATE"])}
              </select>
            </Form>
            {groups.items.map((g) => {
              const role = (accountId: string, value: string, label: string) =>
                act(label, "groups/" + g.groupId + "/members", {
                  accountId,
                  role: value,
                });
              return (
                <article key={g.groupId}>
                  <h3>
                    {g.name} · {g.visibility}
                  </h3>
                  {g.role}
                  {(member(g) || g.visibility === "PUBLIC") && (
                    <button
                      onClick={() =>
                        go("Feed", "feed?sort=group&filter=" + g.groupId)
                      }
                    >
                      View posts
                    </button>
                  )}
                  {g.role === "NONE"
                    ? role(
                        groups.accountId,
                        "JOIN",
                        g.visibility === "PRIVATE" ? "Request access" : "Join",
                      )
                    : g.role !== "OWNER" &&
                      role(groups.accountId, "REMOVE", "Leave")}
                  {g.members.map((m) => (
                    <div key={m.accountId}>
                      @{m.handle} · {m.role}
                      {m.role !== "OWNER" &&
                        m.accountId !== groups.accountId &&
                        (m.role !== "MODERATOR" || g.role === "OWNER") && (
                          <>
                            {m.role === "PENDING" &&
                              role(m.accountId, "MEMBER", "Approve")}
                            {g.role === "OWNER" &&
                              m.role === "MEMBER" &&
                              role(m.accountId, "MODERATOR", "Make moderator")}
                            {m.role === "MODERATOR" &&
                              role(m.accountId, "MEMBER", "Demote")}
                            {role(m.accountId, "REMOVE", "Remove")}
                          </>
                        )}
                    </div>
                  ))}
                </article>
              );
            })}
          </>
        )}
        {tab === "Campaigns" && (
          <>
            <Form
              label="Organize event"
              send={(d) =>
                save("campaigns", {
                  title: d.title,
                  starts: new Date(d.starts).toISOString(),
                  ends: new Date(d.ends).toISOString(),
                  groupId: d.groupId || undefined,
                })
              }
            >
              <input required name="title" placeholder="Campaign title" />
              {groupSelect()}
              <label>
                Start
                <input type="datetime-local" required name="starts" />
              </label>
              <label>
                End
                <input required type="datetime-local" name="ends" />
              </label>
            </Form>
            {events.map((c) => (
              <article key={c.campaignId}>
                <h3>{c.title}</h3>
                {date(c.starts)} – {date(c.ends)}
                {c.canRegister &&
                  act(
                    "Register",
                    "campaigns/" + c.campaignId + "/registration",
                  )}
                {c.participants.map((p) => (
                  <div key={p.participantId}>
                    @{p.handle} · {p.verified ? "Verified" : "Registered"}
                    {c.organizer && !p.verified && (
                      <Form
                        label="Verify attendance"
                        send={(_, f) =>
                          task(async () => {
                            await request(
                              "participants/" +
                                p.participantId +
                                "/verification",
                              "POST",
                              { evidenceIds: await images(f) },
                            );
                            await load(tab);
                          })
                        }
                      >
                        {upload(true)}
                      </Form>
                    )}
                  </div>
                ))}
              </article>
            ))}
          </>
        )}
        {tab === "Articles" && (
          <>
            {admin && (
              <Form
                label="Save revision"
                send={(d) =>
                  save("articles", {
                    articleId: d.articleId || undefined,
                    text: d.text,
                    source: d.source,
                    draft: !d.when,
                    publishAt: d.when
                      ? new Date(d.when).toISOString()
                      : undefined,
                  })
                }
              >
                <select name="articleId" aria-label="Article">
                  <option value="">New article</option>
                  {articles
                    .filter(
                      (a, i) =>
                        articles.findIndex(
                          (x) => x.articleId === a.articleId,
                        ) === i,
                    )
                    .map((a) => (
                      <option key={a.articleId} value={a.articleId}>
                        {a.text.slice(0, 50)}
                      </option>
                    ))}
                </select>
                <textarea
                  required
                  name="text"
                  placeholder="Awareness article"
                />
                <input
                  required
                  name="source"
                  type="url"
                  placeholder="HTTPS source"
                />
                <label>
                  Publish at · leave blank for draft
                  <input name="when" type="datetime-local" />
                </label>
              </Form>
            )}
            {articles.map((a) => (
              <article key={a.articleId + a.revision}>
                Version {a.revision} ·{" "}
                {a.publishAt ? date(a.publishAt) : "Draft"}
                <p>{a.text}</p>
                <a rel="noreferrer" href={a.source}>
                  Source · {a.source}
                </a>
              </article>
            ))}
          </>
        )}
        {tab === "Settings" && config && (
          <Form
            label="Update mock rule"
            send={(d) =>
              save(
                "configuration/" + config.id,
                {
                  settings: { keyword: d.keyword },
                  revision: config.revision + 1,
                  reason: d.reason,
                },
                "PUT",
              )
            }
          >
            <label>
              Mock moderation keyword · advisory only
              <input required name="keyword" defaultValue={config.keyword} />
            </label>
            <input required name="reason" placeholder="Change reason" />
          </Form>
        )}
        {(tab === "Reports" || tab === "Appeals") && (
          <>
            <p>
              {reports.length} cases · Mock AI signals require human review.
            </p>
            {reports.map((r) => (
              <article key={r.reportId}>
                <h3>
                  {r.signal} {r.reason}
                </h3>
                <blockquote>{r.text}</blockquote>
                {r.decision} {r.appeal} {r.outcome}
                {admin &&
                  r.canReview &&
                  (!r.decision || (r.appeal && !r.outcome)) && (
                    <Form
                      label="Record decision"
                      send={(d) =>
                        save("reports/" + r.reportId + "/decisions", d)
                      }
                    >
                      <select name="decision" aria-label="Decision">
                        {options(
                          r.appeal
                            ? ["RESTORE", "UPHOLD"]
                            : ["DISMISS", "HIDE"],
                        )}
                      </select>
                      <input
                        required
                        name="reason"
                        placeholder="Decision reason"
                      />
                    </Form>
                  )}
                {!admin && !r.appeal && (
                  <Form
                    label="Appeal"
                    send={(d) => save("reports/" + r.reportId + "/appeals", d)}
                  >
                    <input required name="reason" placeholder="Appeal reason" />
                  </Form>
                )}
              </article>
            ))}
          </>
        )}
      </fieldset>
    </section>
  );
}
