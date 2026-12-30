import { useState, type FormEvent } from "react";
import { api, type Profile } from "../identity/client";
import "./administration.css";
const metrics = [
  [
    "hotspots",
    "Geographic hotspots",
    "civic",
    "Submissions per one-degree grid cell",
  ],
  ["trends", "Complaint trends", "civic", "New submissions by UTC day"],
  [
    "performance",
    "Verified worker closures",
    "civic",
    "Distinct verified complaint closures by pseudonymous worker",
  ],
  [
    "assignments",
    "Initial assignments",
    "civic",
    "First assignments by UTC day",
  ],
  [
    "escalations",
    "Escalations",
    "civic",
    "Escalation stages recorded by UTC day",
  ],
  [
    "captures",
    "Captured INR",
    "finance",
    "Gross verified captures before refunds by UTC day",
  ],
  [
    "grants",
    "Account roles",
    "activity",
    "Distinct account and role grants by role",
  ],
  ["redemptions", "Rewards", "activity", "Fulfilled redemptions by UTC day"],
];
const controls = [
  [
    "admin-analytics",
    "analytics.configure",
    "Export expiry (minutes)",
    "expiryMinutes",
  ],
  [
    "identity",
    "analytics.identity",
    "Minimum password length",
    "minimumLength",
  ],
  [
    "commerce",
    "finance.configure",
    "Commission (basis points)",
    "commissionBps",
  ],
  ["civic", "civic.policy", "Worker profile revisions", ""],
  ["ecomate", "ai.manage", "AI daily quota", ""],
  ["community", "community.moderate", "Moderation rule revisions", ""],
  ["carbon", "carbon.manage", "Emission coefficients", ""],
  ["notification", "notification.manage", "Retry delays", ""],
  ["reward", "reward.manage", "Reward policy values", ""],
] as const;
type History = {
  actor: string;
  changed: string;
  before: string | number;
  after: string | number;
  reason?: string;
  operation?: string;
  revision?: number;
  target?: string;
};
type Policy = {
  id: string;
  value: number;
  revision: number;
  history: History[];
};
type Directory = {
  items: {
    accountId: string;
    roles: string[];
    verified: boolean;
    allowed: boolean;
  }[];
  more: boolean;
};
type Result = {
  reportId: string;
  total: number;
  amount: string;
  fingerprint: string;
  nextCursor: string | null;
  freshness: { since: string; asOf: string; stale: boolean };
  items: { period: string; count: number; amount: string }[];
};
const today = () => new Date().toISOString().slice(0, 10);
const domain = "admin-analytics";
export function Administration({ me }: { me: Profile }) {
  const can = (p: string) =>
    me.activeRole === "ADMIN" && me.permissions.includes(p);
  const reports = metrics.filter((m) => can("analytics." + m[2]));
  const policies = controls.filter((c) => can(c[1]));
  const [metric, select] = useState(reports[0]?.[0] ?? ""),
    [from, start] = useState(today),
    [to, end] = useState(today),
    [filter, match] = useState("");
  const [result, show] = useState<Result>(),
    [policy, setPolicy] = useState<Policy>(),
    [which, choose] = useState(0),
    [busy, wait] = useState(false),
    [error, alert] = useState("");
  const [role, setRole] = useState(""),
    [directory, list] = useState<Directory>(),
    [offset, setOffset] = useState(0);
  const selected = policies[which];
  async function run(task: () => Promise<void>) {
    wait(true);
    alert("");
    try {
      await task();
    } catch (e) {
      alert(e instanceof Error ? e.message : "Request failed");
    } finally {
      wait(false);
    }
  }
  async function report(cursor = "0") {
    const args = new URLSearchParams({ from, to, filter, cursor });
    const r = await api<Result>(
      "analytics/" + metric + "?" + args,
      "GET",
      undefined,
      domain,
    );
    if (cursor !== "0" && r.fingerprint !== result?.fingerprint) {
      show(undefined);
      throw new Error("Data changed. Run the report again.");
    }
    show(cursor === "0" ? r : { ...r, items: [...result!.items, ...r.items] });
  }
  async function download() {
    if (!result || result.freshness.stale) return;
    const job = await api<{ exportId: string }>(
      "exports",
      "POST",
      {
        reportId: result.reportId,
        filters: { from, to, filter },
        fingerprint: result.fingerprint,
      },
      domain,
    );
    const { downloadId } = await api<{ downloadId: string }>(
      "exports/" + job.exportId,
      "GET",
      undefined,
      domain,
    );
    const response = await fetch(
      "/api/v1/admin-analytics/exports/" + downloadId + "/download",
      { cache: "no-store" },
    );
    if (
      !response.ok ||
      !response.headers.get("content-type")?.includes("text/csv")
    )
      throw new Error("Export unavailable");
    const link = document.createElement("a");
    link.href = URL.createObjectURL(await response.blob());
    link.download = "synthetic-" + metric + ".csv";
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 10000);
  }
  async function config() {
    setPolicy(
      await api<Policy>(
        selected[3] ? "configuration" : "configuration/history",
        "GET",
        undefined,
        selected[0],
      ),
    );
  }
  function revise(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    if (policy)
      void run(async () => {
        await api(
          "configuration/" + policy.id,
          "PUT",
          {
            revision: policy.revision + 1,
            settings: { [selected[3]]: Number(data.get("value")) },
            reason: data.get("reason"),
          },
          selected[0],
        );
        await config();
      });
  }
  function accounts(cursor: number) {
    void run(async () => {
      list(
        await api<Directory>("directory?role=" + role + "&cursor=" + cursor),
      );
      setOffset(cursor);
    });
  }
  if (!reports.length && !policies.length && !can("analytics.directory"))
    return null;
  return (
    <section
      className="panel my-5 oversight"
      aria-label="Administration and analytics"
    >
      <h2 className="text-xl font-bold">Administration and analytics</h2>
      <p>Synthetic development data · UTC dates include both endpoints</p>
      <fieldset disabled={busy}>
        {error && <p role="alert">{error} Refresh before retrying.</p>}
        {busy && <p role="status">Loading…</p>}
        {reports.length > 0 && (
          <>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                show(undefined);
                void run(() => report());
              }}
              onChange={() => show(undefined)}
            >
              <label>
                Metric
                <select value={metric} onChange={(e) => select(e.target.value)}>
                  {reports.map((m) => (
                    <option key={m[0]} value={m[0]}>
                      {m[1]}
                    </option>
                  ))}
                </select>
              </label>
              <label>
                From
                <input
                  type="date"
                  required
                  value={from}
                  max={to}
                  onChange={(e) => start(e.target.value)}
                />
              </label>
              <label>
                Through
                <input
                  type="date"
                  required
                  value={to}
                  max={today()}
                  onChange={(e) => end(e.target.value)}
                />
              </label>
              <label>
                Exact bucket
                <input
                  value={filter}
                  placeholder="Cell, role or worker alias"
                  onChange={(e) => match(e.target.value)}
                />
              </label>
              <button className="action">Run report</button>
            </form>
            <p>{reports.find((m) => m[0] === metric)?.[3]}</p>
            {result && (
              <article>
                <strong>
                  {result.total} events{" "}
                  {result.amount && " · INR " + result.amount}
                </strong>
                <p>
                  Coverage starts {result.freshness.since || "unknown"} · Queue
                  checked {result.freshness.asOf || "never"}
                </p>
                <p>Earlier history and unpublished events are excluded.</p>
                {result.freshness.stale ? (
                  <p role="alert">
                    Stale or incomplete projection. Export disabled.
                  </p>
                ) : (
                  can("analytics.export") && (
                    <button className="action" onClick={() => run(download)}>
                      Export CSV
                    </button>
                  )
                )}
                <table>
                  <thead>
                    <tr>
                      <th>Bucket</th>
                      <th>Events</th>
                      <th>Captured INR</th>
                    </tr>
                  </thead>
                  <tbody>
                    {result.items.map((r) => (
                      <tr key={r.period}>
                        <td>{r.period}</td>
                        <td>
                          {r.count}{" "}
                          <meter
                            min={0}
                            max={result.total || 1}
                            value={r.count}
                          />
                        </td>
                        <td>{r.amount || "—"}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
                {result.nextCursor && (
                  <button onClick={() => run(() => report(result.nextCursor!))}>
                    More rows
                  </button>
                )}
              </article>
            )}
          </>
        )}
        {can("analytics.directory") && (
          <>
            <div className="flex flex-wrap gap-3">
              <select
                aria-label="Account role"
                value={role}
                onChange={(e) => {
                  setRole(e.target.value);
                  list(undefined);
                }}
              >
                <option value="">All roles</option>
                {["CITIZEN", "WORKER", "SELLER", "ADMIN"].map((x) => (
                  <option key={x}>{x}</option>
                ))}
              </select>
              <button onClick={() => accounts(0)}>Account directory</button>
            </div>
            {directory && (
              <article>
                <h3>Account access</h3>
                {directory.items.map((a) => (
                  <p key={a.accountId}>
                    {a.accountId} · {a.roles.join(", ")} ·{" "}
                    {!a.verified
                      ? "Unverified"
                      : a.allowed
                        ? "Active"
                        : "Restricted"}
                  </p>
                ))}
                {offset > 0 && (
                  <button onClick={() => accounts(offset - 25)}>
                    Previous
                  </button>
                )}
                {directory.more && (
                  <button onClick={() => accounts(offset + 25)}>Next</button>
                )}
              </article>
            )}
          </>
        )}
        {policies.length > 0 && (
          <>
            <div className="flex flex-wrap gap-3">
              <select
                aria-label="Configuration"
                value={which}
                onChange={(e) => {
                  choose(Number(e.target.value));
                  setPolicy(undefined);
                }}
              >
                {policies.map((c, i) => (
                  <option key={c[0]} value={i}>
                    {c[2]}
                  </option>
                ))}
              </select>
              <button onClick={() => run(config)}>View policy history</button>
            </div>
            {policy && (
              <article>
                {selected[3] && (
                  <form key={policy.revision} onSubmit={revise}>
                    <label>
                      {selected[2]} · revision {policy.revision}
                      <input
                        name="value"
                        type="number"
                        required
                        defaultValue={policy.value}
                      />
                    </label>
                    <select
                      name="reason"
                      aria-label="Change reason"
                      required
                      defaultValue=""
                    >
                      <option value="">Choose reason</option>
                      <option>POLICY_REVIEW</option>
                      <option>CORRECTION</option>
                      <option>LOCAL_TEST</option>
                    </select>
                    <button className="action">Save new revision</button>
                  </form>
                )}
                {!selected[3] && (
                  <p>Use the owning module below to change this policy.</p>
                )}
                <h3>Latest changes</h3>
                {policy.history.map((h, i) => (
                  <p key={i}>
                    {h.changed} · {h.operation || "Revision " + h.revision} ·{" "}
                    {h.before} → {h.after} · {h.reason} · Actor {h.actor}{" "}
                    {h.target && " · Target " + h.target}
                  </p>
                ))}
                {!policy.history.length && <p>No recorded changes</p>}
              </article>
            )}
          </>
        )}
      </fieldset>
    </section>
  );
}
