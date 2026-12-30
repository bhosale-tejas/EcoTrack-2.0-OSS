import { useState, useEffect, type ReactNode } from "react";
import { api } from "../identity/client";
import "./notifications.css";
type Item = {
  notificationId: string;
  title: string;
  body: string;
  read: boolean;
  createdAt: string;
};
type Page<T> = { items: T[]; nextCursor: string | null };
type Channel = {
  channel: string;
  enabled: boolean;
  starts: string;
  ends: string;
  zone: string;
  locale: string;
};
type Preferences = {
  items: Channel[];
  vapidPublicKey: string;
  subscription: string;
  webPush: boolean;
  smtp: boolean;
};
type Delivery = {
  notificationId: string;
  status: string;
  channel: string;
  attempts: number;
  nextAttempt: string;
  provider: string;
  outcome: string;
};
type Dashboard = {
  metrics: Record<string, number>;
  templates: { kind: string; locale: string; revision: number }[];
  id: string;
  revision: number;
  minutes: string;
};
const request = <T,>(path: string, method = "GET", body?: unknown) =>
  api<T>(path, method, body, "notification");
const date = (s: string) => new Date(s).toLocaleString();
const time = (s: string) => new Date(s).toISOString();
function Form({
  children,
  submit,
  label,
}: {
  children: ReactNode;
  submit: (f: Record<string, string>) => void;
  label: string;
}) {
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        submit(
          Object.fromEntries(new FormData(e.currentTarget)) as Record<
            string,
            string
          >,
        );
      }}
    >
      {children}
      <button className="action">{label}</button>
    </form>
  );
}
const languages = (
  <>
    <option value="en">English</option>
    <option value="hi">हिन्दी</option>
    <option value="mr">मराठी</option>
  </>
);
const schedule = (
  <label>
    Local time
    <input required name="schedule" type="datetime-local" />
  </label>
);
function encode(bytes: Uint8Array) {
  return btoa(String.fromCharCode(...bytes))
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replaceAll("=", "");
}

export async function subscribe(publicKey: string, web = false) {
  if (
    !("Notification" in window) ||
    (await Notification.requestPermission()) !== "granted"
  )
    throw new Error("Push unavailable or denied. Your inbox stays available.");
  if (!publicKey) throw new Error("Push is not configured.");
  if (web) {
    if (!navigator.serviceWorker || !("PushManager" in window))
      throw new Error("Web Push unavailable in this browser.");
    await navigator.serviceWorker.register("/notification-sw.js");
    const manager = (await navigator.serviceWorker.ready).pushManager;
    const existing = await manager.getSubscription();
    const key = Uint8Array.from(
      atob(publicKey.replaceAll("-", "+").replaceAll("_", "/")),
      (c) => c.charCodeAt(0),
    );
    if (
      existing &&
      encode(
        new Uint8Array(
          existing.options.applicationServerKey ?? new ArrayBuffer(0),
        ),
      ) !== encode(key)
    )
      throw new Error(
        "Remove the old EcoTrack subscription in browser settings first.",
      );
    const sub =
      existing ??
      (await manager.subscribe({
        userVisibleOnly: true,
        applicationServerKey: key,
      }));
    try {
      const saved = await request<{ subscriptionId: string }>(
        "subscriptions",
        "POST",
        { endpoint: sub.endpoint, keys: sub.toJSON().keys },
      );
      try {
        localStorage.setItem("ecoPushId", saved.subscriptionId);
      } catch {
        /* Server ownership still applies. */
      }
      return saved;
    } catch (error) {
      if (!existing) await sub.unsubscribe();
      throw error;
    }
  }
  const pair = await crypto.subtle.generateKey(
    { name: "ECDH", namedCurve: "P-256" },
    true,
    ["deriveBits"],
  );
  const point = await crypto.subtle.exportKey("raw", pair.publicKey);
  return request("subscriptions", "POST", {
    endpoint: "https://push.invalid/" + crypto.randomUUID(),
    keys: {
      auth: encode(crypto.getRandomValues(new Uint8Array(16))),
      p256dh: encode(new Uint8Array(point)),
    },
  });
}
export function Notifications({
  manage,
  broadcast,
}: {
  manage: boolean;
  broadcast: boolean;
}) {
  const [tab, setTab] = useState(""),
    [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [status, setStatus] = useState(""),
    [live, setLive] = useState("");
  const [page, setPage] = useState<Page<Item>>({ items: [], nextCursor: null }),
    [settings, setSettings] = useState<Preferences>(),
    [mail, setMail] = useState<string[]>([]);
  const [stats, setStats] = useState<Dashboard>(),
    [jobs, setJobs] = useState<Page<Delivery>>({ items: [], nextCursor: null });
  async function run(fn: () => Promise<unknown>, message = "") {
    setBusy(true);
    setError("");
    setStatus("");
    try {
      await fn();
      setStatus(message);
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  async function refresh() {
    setPage(await request<Page<Item>>("notifications"));
  }
  async function preferences() {
    setSettings(await request<Preferences>("preferences"));
  }
  async function dashboard() {
    setStats(await request<Dashboard>("management"));
    setJobs(await request<Page<Delivery>>("deliveries"));
  }
  function open(t: string) {
    void run(async () => {
      if (t === "Open inbox") await refresh();
      if (t === "Preferences") await preferences();
      if (t === "Local mailbox")
        setMail((await request<{ items: string[] }>("mailbox")).items);
      if (t === "Delivery dashboard") await dashboard();
      setTab(t);
    });
  }
  useEffect(() => {
    if (tab !== "Open inbox" || typeof EventSource === "undefined") return;
    const last = page.items[0]?.notificationId;
    const events = new EventSource(
      "/api/v1/notification/stream" + (last ? "?after=" + last : ""),
    );
    events.onopen = () => setLive("Connected");
    events.onerror = () => setLive("Disconnected · reopen inbox to refresh");
    events.addEventListener("notification.v1", () => {
      void refresh().catch(() => setLive("Refresh unavailable"));
    });
    return () => events.close();
  }, [tab]);
  function change(id: string, read?: boolean) {
    void run(async () => {
      await request(
        "notifications/" + id,
        read === undefined ? "DELETE" : "PATCH",
        read === undefined ? undefined : { read },
      );
      await refresh();
    });
  }
  return (
    <section className="panel my-5 notices" aria-label="Notifications">
      <h2 className="font-bold text-xl">Notifications</h2>
      <fieldset disabled={busy}>
        <nav>
          {[
            "Open inbox",
            "Preferences",
            "Reminders",
            "Local mailbox",
            ...(manage ? ["Delivery dashboard"] : []),
            ...(broadcast ? ["Broadcast"] : []),
          ].map((t) => (
            <button key={t} aria-pressed={t === tab} onClick={() => open(t)}>
              {t}
            </button>
          ))}
        </nav>
        {error && <p role="alert">{error}</p>}
        <p role="status">{busy ? "Updating…" : status}</p>
        {tab === "Open inbox" && (
          <>
            <small>{live}</small>
            {!page.items.length && <p>No notifications yet.</p>}
            {page.items.map((n) => (
              <article key={n.notificationId}>
                <small>
                  {n.title} · {date(n.createdAt)}
                </small>
                <p className={n.read ? "" : "font-bold"}>{n.body}</p>
                <button onClick={() => change(n.notificationId, !n.read)}>
                  {n.read ? "Mark unread" : "Mark read"}
                </button>
                <button onClick={() => change(n.notificationId)}>Delete</button>
              </article>
            ))}
            {page.nextCursor && (
              <button
                onClick={() =>
                  run(async () => {
                    const more = await request<Page<Item>>(
                      "notifications?cursor=" + page.nextCursor,
                    );
                    setPage({ ...more, items: [...page.items, ...more.items] });
                  })
                }
              >
                Older notifications
              </button>
            )}
          </>
        )}
        {tab === "Preferences" && settings && (
          <>
            <p>
              Email mode: {settings.smtp ? "SMTP" : "Local mailbox"}. Security
              notices bypass email opt-out and quiet hours. Push always requires
              permission. Email language also controls the inbox.
            </p>
            {settings.items.map((p) => (
              <article key={p.channel}>
                <h3>{p.channel}</h3>
                <Form
                  label={"Save " + p.channel}
                  submit={(f) =>
                    run(async () => {
                      await request("preferences", "PUT", {
                        channel: p.channel,
                        enabled: !!f.enabled,
                        locale: f.locale,
                        quietHours: {
                          zone: f.zone,
                          start: f.start,
                          end: f.end,
                        },
                      });
                      await preferences();
                    }, "Preferences saved")
                  }
                >
                  <label>
                    <input
                      name="enabled"
                      type="checkbox"
                      defaultChecked={p.enabled}
                    />{" "}
                    Optional alerts
                  </label>
                  <label>
                    Language
                    <select name="locale" defaultValue={p.locale}>
                      {languages}
                    </select>
                  </label>
                  <label>
                    Time zone
                    <input name="zone" required defaultValue={p.zone} />
                  </label>
                  <label>
                    Quiet from
                    <input
                      type="time"
                      name="start"
                      required
                      defaultValue={p.starts}
                    />
                  </label>
                  <label>
                    Until
                    <input
                      type="time"
                      name="end"
                      required
                      defaultValue={p.ends}
                    />
                  </label>
                </Form>
              </article>
            ))}
            <button
              onClick={() =>
                run(async () => {
                  if (settings.subscription) {
                    await request(
                      "subscriptions/" + settings.subscription,
                      "DELETE",
                    );
                    if (
                      navigator.serviceWorker &&
                      localStorage.getItem("ecoPushId") ===
                        settings.subscription
                    ) {
                      const registration =
                        await navigator.serviceWorker.getRegistration("/");
                      const sub =
                        await registration?.pushManager?.getSubscription();
                      await sub?.unsubscribe();
                      localStorage.removeItem("ecoPushId");
                    }
                  } else
                    await subscribe(settings.vapidPublicKey, settings.webPush);
                  await preferences();
                })
              }
            >
              {settings.subscription
                ? settings.webPush
                  ? "Remove push subscription"
                  : "Remove simulated subscription"
                : settings.webPush
                  ? "Allow browser push"
                  : "Allow simulated push"}
            </button>
          </>
        )}
        {tab === "Reminders" && (
          <Form
            label="Schedule"
            submit={(f) =>
              run(
                () =>
                  request("reminders", "POST", {
                    kind: f.kind,
                    schedule: time(f.schedule),
                  }),
                "Scheduled",
              )
            }
          >
            <label>
              One-time update
              <select name="kind">
                <option value="REMINDER">Activity reminder</option>
                <option value="DIGEST">Unread digest</option>
              </select>
            </label>
            {schedule}
          </Form>
        )}
        {tab === "Local mailbox" && (
          <>
            <p>Local email simulation only</p>
            {!mail.length && <p>Mailbox empty</p>}
            {mail.map((m, i) => (
              <article key={i}>{m}</article>
            ))}
          </>
        )}
        {tab === "Broadcast" && broadcast && (
          <Form
            label="Schedule local broadcast"
            submit={(f) =>
              run(
                () =>
                  request("broadcasts", "POST", {
                    audience: {
                      accountIds: f.ids.split(",").map((id) => id.trim()),
                    },
                    text: f.text,
                    schedule: time(f.schedule),
                  }),
                "Scheduled for local recipients",
              )
            }
          >
            <label>
              Recipient account IDs, comma separated
              <input required name="ids" />
            </label>
            <textarea
              name="text"
              required
              placeholder="Announcement"
              maxLength={1000}
            />
            {schedule}
          </Form>
        )}
        {tab === "Delivery dashboard" && manage && stats && (
          <>
            <p>
              LOCAL jobs are simulated. SMTP and WEB show provider acceptance
              only. Device delivery is unknown. Read counts reflect inbox
              actions.
            </p>
            <dl className="flex gap-4 flex-wrap">
              {Object.entries(stats.metrics).map(([k, v]) => (
                <div key={k}>
                  <dt>{k}</dt>
                  <dd className="font-bold">{v}</dd>
                </div>
              ))}
            </dl>
            <details>
              <summary>Template versions</summary>
              <Form
                label="Publish version"
                submit={(f) =>
                  run(async () => {
                    await request("templates", "POST", f);
                    await dashboard();
                  }, "Version saved")
                }
              >
                <select name="kind" aria-label="Template">
                  {[...new Set(stats.templates.map((t) => t.kind))].map((k) => (
                    <option key={k}>{k}</option>
                  ))}
                </select>
                <select name="locale" aria-label="Language">
                  {languages}
                </select>
                <textarea required name="text" placeholder="Template text" />
              </Form>
              {stats.templates.map((t) => (
                <p key={t.locale + t.kind}>
                  {t.kind} · {t.locale} · v{t.revision}
                </p>
              ))}
            </details>
            <details>
              <summary>Retry schedule</summary>
              <Form
                label="Update retries"
                submit={(f) =>
                  run(async () => {
                    await request("configuration/" + stats.id, "PUT", {
                      revision: stats.revision + 1,
                      settings: { minutes: f.minutes.split(",").map(Number) },
                      reason: f.reason,
                    });
                    await dashboard();
                  }, "Retry policy saved")
                }
              >
                <label>
                  Three delays in minutes
                  <input required name="minutes" defaultValue={stats.minutes} />
                </label>
                <input name="reason" required placeholder="Reason" />
              </Form>
            </details>
            <h3>Delivery jobs · dead letters first</h3>
            {jobs.items.map((j) => (
              <article key={j.notificationId + j.channel}>
                {j.notificationId} · {j.channel} · {j.provider} · {j.outcome} ·{" "}
                {j.status} · {j.attempts} attempts{" "}
                {j.nextAttempt && date(j.nextAttempt)}
              </article>
            ))}
            {jobs.nextCursor && (
              <button
                onClick={() =>
                  run(async () =>
                    setJobs(
                      await request<Page<Delivery>>(
                        "deliveries?cursor=" + jobs.nextCursor,
                      ),
                    ),
                  )
                }
              >
                More jobs
              </button>
            )}
          </>
        )}
      </fieldset>
    </section>
  );
}
