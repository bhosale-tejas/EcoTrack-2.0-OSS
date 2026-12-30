import { PrivatePreview } from "../media/PrivatePreview";
import { useState, useEffect, useRef, type ReactNode } from "react";
import { MapPin, RefreshCw, ClipboardList } from "lucide-react";
import { api, type Profile } from "../identity/client";
import { Location } from "./Location";

const categories = [
  "GARBAGE",
  "WATER_LEAKAGE",
  "ROAD_DAMAGE",
  "STREET_LIGHT",
  "TREE_FALL",
  "OTHER",
];
const priorities = ["MEDIUM", "HIGH", "LOW"];
const states = [
  "SUBMITTED",
  "ASSIGNED",
  "IN_PROGRESS",
  "RESOLUTION_SUBMITTED",
  "ADMIN_REVIEW",
  "CLOSED",
  "CANCELLED",
];
const label = (s: string) => s.toLowerCase().replaceAll("_", " ");
const request = <T,>(
  path: string,
  data?: unknown,
  method = data ? "POST" : "GET",
) => api<T>(path, method, data, "civic");
type Page<T> = { items: T[]; nextCursor: string | null };
type Row = {
  complaintId: string;
  reference: string;
  status: string;
  category: string;
};
type Note = { status: string; reason: string; occurredAt: string };
type Detail = Row & {
  title: string;
  description: string;
  priority: string;
  requested: string;
  latitude: number;
  longitude: number;
  due: string;
  assignmentId?: string;
  resolutionId?: string;
  reviewId?: string;
  kind?: string;
  summary?: string;
  evidence: { kind: string; fileId: string }[];
  assignments?: { workerId: string; reason: string }[];
};
const options = (names: string[]) =>
  names.map((n) => (
    <option key={n} value={n}>
      {label(n)}
    </option>
  ));
const reason = (
  <label>
    Reason
    <input required maxLength={191} name="reason" />
  </label>
);
const category = (
  <label>
    Category<select name="category">{options(categories)}</select>
  </label>
);
function photo(title: string, required = true) {
  return (
    <label>
      {title}
      <input
        name="photo"
        type="file"
        accept="image/png,image/jpeg"
        required={required}
      />
      PNG or JPEG · 5 MiB maximum · quarantine only
    </label>
  );
}
async function evidence(form: FormData) {
  const file = form.get("photo") as File;
  if (!file?.name) return [];
  const body = new FormData();
  body.set("file", file);
  return [(await request<{ fileId: string }>("files", body)).fileId];
}
function Action({
  title,
  children,
  work,
}: {
  title: string;
  children?: ReactNode;
  work: (data: FormData) => Promise<void>;
}) {
  const [busy, set] = useState(false);
  return (
    <form
      className="grid gap-3 border-t border-stone-200 pt-4"
      onSubmit={async (e) => {
        e.preventDefault();
        if (busy) return;
        set(true);
        const f = e.currentTarget;
        try {
          await work(new FormData(f));
          f.reset();
        } catch {
          /* Parent reports the error. */
        } finally {
          set(false);
        }
      }}
    >
      {children}
      <button disabled={busy} className="action">
        {busy ? "Saving…" : title}
      </button>
    </form>
  );
}
export function Civic({ me }: { me: Profile }) {
  const locationRequest = useRef(0);
  useEffect(
    () => () => {
      locationRequest.current++;
    },
    [],
  );
  const citizen = me.activeRole === "CITIZEN",
    worker = me.activeRole === "WORKER",
    can = (p: string) => me.permissions.includes("civic." + p);
  const [rows, list] = useState<Row[]>([]),
    [filter, select] = useState(""),
    [next, more] = useState<string | null>(null);
  const [detail, view] = useState<Detail>(),
    [history, timeline] = useState<Note[]>([]),
    [message, tell] = useState(""),
    [loading, load] = useState(true);
  const [metrics, stats] = useState<{ period: string; count: number }[]>([]),
    [ranking, rank] = useState<{ workerId: string; score: number }[]>([]);
  const generation = useRef(0),
    selection = useRef(0);
  const error = (e: unknown) =>
    tell(e instanceof Error ? e.message : "Could not complete this request.");
  async function refresh(cursor?: string) {
    const current = ++generation.current;
    load(true);
    try {
      const q = new URLSearchParams();
      if (filter) q.set("filter", filter);
      if (cursor) q.set("cursor", cursor);
      const page = await request<Page<Row>>("complaints?" + q);
      if (current !== generation.current) return;
      list((prev) => (cursor ? [...prev, ...page.items] : page.items));
      more(page.nextCursor);
      if (worker)
        stats(
          (
            await request<Page<{ period: string; count: number }>>(
              "workers/me/performance",
            )
          ).items,
        );
    } catch (e) {
      if (current !== generation.current) return;
      list([]);
      view(undefined);
      error(e);
    } finally {
      if (current === generation.current) load(false);
    }
  }
  useEffect(() => {
    selection.current++;
    view(undefined);
    void refresh();
  }, [filter]);
  async function open(id: string) {
    const current = ++selection.current;
    view(undefined);
    rank([]);
    try {
      const path = "complaints/" + id;
      const d = await request<Detail>(path);
      const notes: Note[] = [];
      let cursor: string | null = null;
      do {
        const page: Page<Note> = await request(
          path +
            "/history?limit=100" +
            (cursor ? "&cursor=" + encodeURIComponent(cursor) : ""),
        );
        notes.push(...page.items);
        cursor = page.nextCursor;
      } while (cursor);
      if (current !== selection.current) return;
      timeline(notes);
      view({ ...d, complaintId: id });
      if (
        can("assign") &&
        ["SUBMITTED", "ASSIGNED", "IN_PROGRESS", "ADMIN_REVIEW"].includes(
          d.status,
        )
      ) {
        const choices = await request<
          Page<{ workerId: string; score: number }>
        >(path + "/ranking");
        if (current === selection.current) rank(choices.items);
      }
    } catch (e) {
      error(e);
    }
  }
  function save(task: (f: FormData) => Promise<unknown>, id?: string) {
    return async (f: FormData) => {
      tell("");
      try {
        await task(f);
        tell("Saved.");
        await refresh();
        if (id) await open(id);
      } catch (e) {
        error(e);
        throw e;
      }
    };
  }
  const d = detail,
    path = "complaints/" + d?.complaintId,
    assignment = "assignments/" + d?.assignmentId;
  return (
    <section className="mb-8" aria-label="Civic service">
      <div className="flex items-center justify-between mb-4">
        <h2 className="text-2xl font-semibold">
          {worker
            ? "My field tasks"
            : citizen
              ? "My complaints"
              : "Civic operations"}
        </h2>
        <button
          className="flex gap-2"
          onClick={() => {
            void refresh();
            if (d) void open(d.complaintId);
          }}
        >
          <RefreshCw size={18} /> Refresh
        </button>
      </div>
      <p role="status" className="text-sm mb-3">
        {message}
      </p>
      <div className="grid gap-5 lg:grid-cols-2 items-start">
        <div className="grid gap-5 min-w-0">
          {citizen && (
            <details className="panel">
              <summary className="cursor-pointer font-semibold">
                Report a civic issue
              </summary>
              <Action
                title="Submit complaint"
                work={save(async (f) => {
                  const { complaintId } = await request<{
                    complaintId: string;
                  }>("complaints", {
                    title: f.get("title"),
                    description: f.get("description"),
                    category: f.get("category"),
                    priority: f.get("priority"),
                    latitude: Number(f.get("latitude")),
                    longitude: Number(f.get("longitude")),
                    evidenceIds: await evidence(f),
                  });
                  await open(complaintId);
                })}
              >
                <label>
                  Title
                  <input required name="title" maxLength={191} />
                </label>
                <label>
                  Description
                  <textarea
                    className="block rounded-xl border w-full p-3"
                    required
                    name="description"
                    maxLength={8000}
                  />
                </label>
                <div className="grid grid-cols-2 gap-3">
                  {category}
                  <label>
                    Requested priority
                    <select name="priority">{options(priorities)}</select>
                  </label>
                </div>
                <Location />
                {photo("Optional photo", false)}
              </Action>
            </details>
          )}
          {worker && (
            <div className="panel">
              <h2>On duty</h2>
              <p className="break-all text-sm">Worker ID · {me.accountId}</p>
              <div className="flex gap-5">
                {metrics.map((m) => (
                  <strong key={m.period}>
                    {m.count} {m.period}
                  </strong>
                ))}
              </div>
              <p>
                Share one foreground test location. Refresh within five minutes
                for matching. Going offline clears the point.
              </p>
              <Action
                title="Share location & go online"
                work={save(async () => {
                  if (document.hidden || !navigator.geolocation)
                    throw Error("Foreground location is unavailable.");
                  const attempt = ++locationRequest.current;
                  const p = await new Promise<GeolocationPosition>((ok, no) =>
                    navigator.geolocation.getCurrentPosition(ok, no, {
                      timeout: 10000,
                      maximumAge: 0,
                    }),
                  );
                  if (attempt !== locationRequest.current) return;
                  if (document.hidden) throw Error("Return to the dashboard.");
                  return request(
                    "workers/me/availability",
                    {
                      available: true,
                      latitude: p.coords.latitude,
                      longitude: p.coords.longitude,
                    },
                    "PUT",
                  );
                })}
              />
              <Action
                title="Go offline"
                work={save(() => {
                  locationRequest.current++;
                  return request(
                    "workers/me/availability",
                    { available: false },
                    "PUT",
                  );
                })}
              />
            </div>
          )}
          {can("policy") && (
            <details className="panel">
              <summary className="cursor-pointer">
                Worker profiles & SLA
              </summary>
              <Action
                title="Save worker profile"
                work={save((f) =>
                  request(
                    "configuration/" + f.get("id"),
                    {
                      revision: Number(f.get("revision")),
                      settings: {
                        skills: f.getAll("skill"),
                        area: f.get("area"),
                      },
                      reason: f.get("reason"),
                    },
                    "PUT",
                  ),
                )}
              >
                <label>
                  Worker UUID
                  <input required name="id" />
                </label>
                <label>
                  Area · latitude,longitude rounded down
                  <input name="area" required placeholder="18,73" />
                </label>
                <label>
                  Revision
                  <input
                    name="revision"
                    type="number"
                    defaultValue={1}
                    min={1}
                  />
                </label>
                {categories.map((c) => (
                  <label key={c}>
                    <input type="checkbox" value={c} name="skill" /> {label(c)}
                  </label>
                ))}
                {reason}
              </Action>
              <Action
                title="Set SLA"
                work={save((f) =>
                  request(
                    "sla/" + crypto.randomUUID(),
                    {
                      duration: Number(f.get("hours")) * 3600,
                      priority: f.get("priority"),
                      category: f.get("category"),
                      reason: f.get("reason"),
                    },
                    "PUT",
                  ),
                )}
              >
                {category}
                <label>
                  Priority<select name="priority">{options(priorities)}</select>
                </label>
                <label>
                  Hours
                  <input type="number" name="hours" min={1} required />
                </label>
                {reason}
              </Action>
            </details>
          )}
          <div className="panel">
            <label>
              Filter by status
              <select value={filter} onChange={(e) => select(e.target.value)}>
                <option value="">All statuses</option>
                {options(states)}
              </select>
            </label>
            {loading
              ? "Loading…"
              : !rows.length
                ? "No matching reports."
                : rows.map((r) => (
                    <button
                      key={r.complaintId}
                      aria-pressed={d?.complaintId === r.complaintId}
                      onClick={() => open(r.complaintId)}
                      className="text-left p-3 rounded-xl border border-stone-200 aria-pressed:bg-lime-100 hover:bg-green-50"
                    >
                      <span className="flex justify-between gap-2 capitalize">
                        <strong>{label(r.category)}</strong>
                        {label(r.status)}
                      </span>
                      <span className="text-xs break-all">{r.reference}</span>
                    </button>
                  ))}
            {next && <button onClick={() => refresh(next)}>Load more</button>}
          </div>
        </div>
        {!d ? (
          <div className="panel text-stone-600">
            <ClipboardList />
            Select a report to see its timeline and available actions.
          </div>
        ) : (
          <article
            key={d.complaintId + d.status}
            className="panel break-words min-w-0"
          >
            <span className="text-xs break-all">{d.reference}</span>
            <h2>{d.title}</h2>
            <p>{d.description}</p>
            <p className="flex items-center gap-2">
              <MapPin size={18} />
              {d.latitude}, {d.longitude}
            </p>
            <p>
              {d.priority} · Requested {d.requested}
              <br />
              Due {new Date(d.due).toLocaleString()}
            </p>
            {d.summary && <p>Resolution · {d.summary}</p>}
            <p className="text-sm">
              Quarantined photos ·{" "}
              {d.evidence.map((e) => label(e.kind)).join(", ") || "none"}
            </p>
            {d.evidence.map((e) => <PrivatePreview key={e.fileId} path={"/api/v1/civic/complaints/"+d.complaintId+"/evidence/"+e.fileId} label={label(e.kind)} />)}
            <ol className="border-l-2 border-green-700 pl-4 grid gap-4">
              {history.map((n, i) => (
                <li key={i}>
                  <strong className="capitalize">{label(n.status)}</strong>
                  <p>{n.reason}</p>
                  <time className="text-xs">
                    {new Date(n.occurredAt).toLocaleString()}
                  </time>
                </li>
              ))}
            </ol>
            {d.assignments?.map((a, i) => (
              <p className="text-xs break-all" key={i}>
                Assigned to {a.workerId} · {a.reason}
              </p>
            ))}
            {citizen && d.status === "SUBMITTED" && (
              <Action
                title="Cancel complaint"
                work={save(
                  (f) =>
                    request(path + "/cancellations", {
                      reason: f.get("reason"),
                    }),
                  d.complaintId,
                )}
              >
                {reason}
              </Action>
            )}
            {worker && d.status === "ASSIGNED" && (
              <Action
                title="Start task"
                work={save(
                  async (f) =>
                    request(assignment + "/start", {
                      evidenceIds: await evidence(f),
                    }),
                  d.complaintId,
                )}
              >
                {photo("Before photo")}
              </Action>
            )}
            {worker && d.status === "IN_PROGRESS" && (
              <Action
                title="Submit resolution"
                work={save(
                  async (f) =>
                    request(assignment + "/resolutions", {
                      summary: f.get("summary"),
                      evidenceIds: await evidence(f),
                    }),
                  d.complaintId,
                )}
              >
                <label>
                  Resolution summary
                  <input name="summary" required />
                </label>
                {photo("After photo")}
              </Action>
            )}
            {worker && ["ASSIGNED", "IN_PROGRESS"].includes(d.status) && (
              <Action
                title="Flag for review"
                work={save(
                  async (f) =>
                    request(assignment + "/flags", {
                      reason: f.get("reason"),
                      evidenceIds: await evidence(f),
                    }),
                  d.complaintId,
                )}
              >
                {photo("Flag evidence")}
                {reason}
              </Action>
            )}
            {citizen &&
              d.status === "RESOLUTION_SUBMITTED" &&
              ["CONFIRM", "DISPUTE"].map((decision) => (
                <Action
                  key={decision}
                  title={
                    decision === "CONFIRM"
                      ? "Confirm resolution"
                      : "Dispute resolution"
                  }
                  work={save(
                    (f) =>
                      request("resolutions/" + d.resolutionId + "/reviews", {
                        decision,
                        reason: f.get("reason") || undefined,
                      }),
                    d.complaintId,
                  )}
                >
                  {decision === "DISPUTE" && reason}
                </Action>
              ))}
            {can("review") && d.reviewId && (
              <Action
                title="Decide review"
                work={save(
                  (f) =>
                    request(
                      d.kind === "FLAG"
                        ? "flags/" + d.reviewId + "/reviews"
                        : "disputes/" + d.reviewId + "/decisions",
                      Object.fromEntries(f),
                    ),
                  d.complaintId,
                )}
              >
                <label>
                  Decision
                  <select name="decision">
                    {options(["REOPEN", "CLOSE"])}
                  </select>
                </label>
                {reason}
              </Action>
            )}
            {can("review") &&
              ["SUBMITTED", "ASSIGNED", "IN_PROGRESS", "ADMIN_REVIEW"].includes(
                d.status,
              ) && (
                <Action
                  title="Save priority and remark"
                  work={save(
                    (f) => request(path + "/remarks", Object.fromEntries(f)),
                    d.complaintId,
                  )}
                >
                  <label>
                    Effective priority
                    <select name="priority" defaultValue={d.priority}>
                      {options(priorities)}
                    </select>
                  </label>
                  {reason}
                </Action>
              )}
            {can("review") &&
              ["SUBMITTED", "ASSIGNED", "IN_PROGRESS", "ADMIN_REVIEW"].includes(
                d.status,
              ) && (
                <Action
                  title="Escalate complaint"
                  work={save(
                    (f) =>
                      request(path + "/escalations", {
                        stage: Number(f.get("stage")),
                        reason: f.get("reason"),
                      }),
                    d.complaintId,
                  )}
                >
                  <label>
                    Stage
                    <select name="stage">
                      <option value="1">Warning</option>
                      <option value="2">Escalation</option>
                    </select>
                  </label>
                  {reason}
                </Action>
              )}
            {can("assign") && ranking.length > 0 && (
              <Action
                title={d.assignmentId ? "Reassign" : "Assign"}
                work={save(
                  (f) =>
                    request(
                      d.assignmentId
                        ? assignment + "/reassignments"
                        : path + "/assignments",
                      Object.fromEntries(f),
                    ),
                  d.complaintId,
                )}
              >
                <label>
                  Eligible workers by score
                  <select name="workerId">
                    {ranking.map((r) => (
                      <option key={r.workerId} value={r.workerId}>
                        {r.score.toFixed(3)} · {r.workerId}
                      </option>
                    ))}
                  </select>
                </label>
                {reason}
              </Action>
            )}
          </article>
        )}
      </div>
    </section>
  );
}
