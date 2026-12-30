import { useState, type FormEvent } from "react";
import { Trophy } from "lucide-react";
import { api, ApiError } from "../identity/client";

type Item = {
  rewardId: string;
  title: string;
  stock: number;
  funding: number;
  points: number;
  expires: string;
};
type Claim = {
  redemptionId: string;
  state: string;
  title: string;
  quantity: number;
  code: string;
  expires: string;
};
type Wallet = {
  alias: string;
  balance: number;
  xp: number;
  level: number;
  held: boolean;
  listed: boolean;
  dailyRemaining: number;
  streak: number;
  coupons: { couponId: string; expires: string }[];
  redemptions: Claim[];
};
type Entry = {
  entryId: string;
  points: number;
  xp: number;
  kind: string;
  revision: number;
  posted: string;
  expires: string;
};
type Badge = {
  achievementId: string;
  title: string;
  earned: boolean;
  target: number;
  value: number;
  kind: string;
};
type Citizen = {
  wallet: Wallet;
  entries: Entry[];
  catalog: Item[];
  badges: Badge[];
  board: { displayName: string; xp: number }[];
};
const fields = {
  closureXp: "Closure XP",
  closurePoints: "Closure points",
  carbonXp: "Carbon XP",
  campaignXp: "Campaign XP",
  campaignPoints: "Campaign points",
  dailyCap: "Daily points cap",
  expiryDays: "Days to expiry",
};
type Admin = {
  metrics: Record<string, number>;
  policy: { id: string; revision: number } & Record<
    keyof typeof fields,
    number
  >;
  catalog: Item[];
  pending: Claim[];
  wallets: {
    walletId: string;
    alias: string;
    held: boolean;
    balance: number;
  }[];
  reviews: { alias: string; decision: string; reason: string }[];
};
const get = <T,>(path: string) => api<T>(path, "GET", undefined, "reward");
async function list<T>(path: string) {
  let cursor: string | null = "0";
  const all: T[] = [];
  while (cursor) {
    const result: { items: T[]; nextCursor: string | null } = await get(
      path + "?limit=100&cursor=" + cursor,
    );
    all.push(...result.items);
    cursor = result.nextCursor;
  }
  return all;
}
const date = (s: string) => s.slice(0, 10);
function Stats({ values }: { values: Record<string, number> }) {
  return (
    <div className="grid grid-cols-2 lg:grid-cols-4 gap-3">
      {Object.entries(values).map(([name, value]) => (
        <div className="rounded-xl bg-emerald-50 p-3" key={name}>
          <span className="capitalize">{name}</span>
          <strong className="block text-2xl">{value}</strong>
        </div>
      ))}
    </div>
  );
}
function Reason() {
  return (
    <label>
      Audit reason
      <input name="reason" required maxLength={180} />
    </label>
  );
}
export function Rewards({ admin }: { admin: boolean }) {
  const [open, setOpen] = useState(false),
    [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [notice, setNotice] = useState(""),
    [data, setData] = useState<Citizen>(),
    [stats, setStats] = useState<Admin>();
  const w = data?.wallet;
  async function load() {
    if (admin) {
      setStats(await get<Admin>("management"));
      return;
    }
    const wallet = await get<Wallet>("wallet");
    const [entries, catalog, badges, board] = await Promise.all([
      list<Entry>("wallet/entries"),
      list<Item>("rewards"),
      list<Badge>("achievements"),
      list<{ displayName: string; xp: number }>("leaderboard"),
    ]);
    setData({ wallet, entries, catalog, badges, board });
  }
  async function run(path?: string, body?: unknown, method = "POST") {
    if (busy) return;
    setBusy(true);
    setError("");
    setNotice("");
    try {
      if (path) {
        const result = await api<{ code?: string }>(
          path,
          method,
          body,
          "reward",
        );
        setNotice(
          result.code ? "Free simulated coupon · " + result.code : "Saved.",
        );
      }
      await load();
    } catch (e) {
      setError(
        e instanceof ApiError && e.status === 409
          ? "This action is unavailable or already processed. Refresh to check the latest balance and stock."
          : e instanceof Error
            ? e.message
            : "Unable to load rewards.",
      );
      if (e instanceof ApiError && [401, 403].includes(e.status)) {
        setData(undefined);
        setStats(undefined);
      }
    } finally {
      setBusy(false);
    }
  }
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = e.currentTarget,
      values = Object.fromEntries(new FormData(form));
    if (form.name === "policy" && stats) {
      const settings = Object.fromEntries(
        Object.keys(fields).map((k) => [k, Number(values[k])]),
      );
      void run(
        "configuration/" + stats.policy.id,
        {
          revision: stats.policy.revision + 1,
          settings,
          reason: values.reason,
        },
        "PUT",
      );
    } else if (form.name === "rewards") {
      void run("rewards", {
        ...values,
        points: Number(values.points),
        stock: Number(values.stock),
        funding: Number(values.funding),
        expires: values.expires + "T23:59:59Z",
      });
    } else if (form.name === "wallet/adjustments")
      void run(form.name, { ...values, points: Number(values.points) });
    else void run(form.name, values);
  }
  return (
    <section className="panel my-5 break-words" aria-label="Rewards">
      <div className="flex flex-wrap items-center gap-3 justify-between">
        <div>
          <h2 className="flex items-center gap-2">
            <Trophy />
            Rewards
          </h2>
          <p>
            {admin ? "Operations and review" : "Progress and points"} · Local
            simulation
          </p>
        </div>
        <button
          disabled={busy}
          className="action"
          aria-expanded={open}
          onClick={() => {
            setOpen(!open);
            if (!open) void run();
          }}
        >
          {open ? "Close rewards" : "Open rewards"}
        </button>
      </div>
      {open && (
        <>
          <p>
            No cash value. XP is never spent. All offers and codes are
            simulated.
          </p>
          <div className="flex justify-between gap-2">
            <p role="status">{busy ? "Updating…" : notice}</p>
            <button className="underline" disabled={busy} onClick={() => run()}>
              Refresh rewards
            </button>
          </div>
          {error && <p role="alert">{error}</p>}
          <fieldset disabled={busy} className="grid gap-4 min-w-0">
            {w && data && (
              <>
                <Stats
                  values={{
                    "Lifetime XP": w.xp,
                    "Available points": w.balance,
                    Level: w.level,
                    "Day streak": w.streak,
                  }}
                />
                <p>
                  {w.held
                    ? "Wallet on review hold."
                    : w.dailyRemaining +
                      " more points can be earned today (UTC)."}
                </p>
                <div className="grid lg:grid-cols-2 gap-4">
                  <section className="panel">
                    <h3>Achievements and challenges</h3>
                    {data.badges.map((b) => (
                      <div key={b.achievementId}>
                        <strong>{b.title}</strong>
                        <p>
                          {b.earned ? "Earned" : b.value + " / " + b.target} ·{" "}
                          {b.kind}
                        </p>
                        <progress
                          className="w-full accent-emerald-700"
                          value={Math.min(b.value, b.target)}
                          max={b.target}
                          aria-label={b.title}
                        />
                      </div>
                    ))}
                  </section>
                  <section className="panel">
                    <h3>Leaderboard</h3>
                    <p>Your alias · {w.alias}</p>
                    <button
                      className="action"
                      onClick={() =>
                        run("privacy", { listed: !w.listed }, "PUT")
                      }
                    >
                      {w.listed ? "Leave leaderboard" : "Join leaderboard"}
                    </button>
                    {!data.board.length && <p>No public rankings yet.</p>}
                    <ol>
                      {data.board.map((p, i) => (
                        <li key={p.displayName}>
                          {i + 1}. {p.displayName} · {p.xp} XP
                        </li>
                      ))}
                    </ol>
                  </section>
                </div>
                <h3 className="text-xl font-semibold">Free scratch reveals</h3>
                {!w.coupons.length && <p>No free reveals available.</p>}
                <div className="grid gap-2 md:grid-cols-2">
                  {w.coupons.map((c) => (
                    <button
                      className="rounded-xl bg-lime-200 p-4"
                      disabled={w.held}
                      key={c.couponId}
                      onClick={() => run("coupons/" + c.couponId + "/reveal")}
                    >
                      Reveal free coupon · expires {date(c.expires)}
                    </button>
                  ))}
                </div>
                <h3 className="text-xl font-semibold">Reward catalog</h3>
                {!data.catalog.length && <p>No funded stock available.</p>}
                <div className="grid gap-3 md:grid-cols-2">
                  {data.catalog.map((item) => (
                    <article className="panel" key={item.rewardId}>
                      <strong>{item.title}</strong>
                      <p>
                        {Math.min(item.stock, item.funding)} available · expires{" "}
                        {date(item.expires)}
                      </p>
                      <button
                        className="action"
                        disabled={w.held || w.balance < item.points}
                        onClick={() =>
                          run("redemptions", {
                            rewardId: item.rewardId,
                            quantity: 1,
                          })
                        }
                      >
                        Reserve for {item.points}{" "}
                        {item.points === 1 ? "point" : "points"}
                      </button>
                    </article>
                  ))}
                </div>
                <h3>Redemptions</h3>
                {w.redemptions.length === 0 && <p>No redemptions yet.</p>}
                {w.redemptions.map((c) => (
                  <p key={c.redemptionId}>
                    {c.title} × {c.quantity} · {c.state} {c.code}{" "}
                    {c.state === "PENDING" &&
                      "until " + new Date(c.expires).toLocaleString()}
                  </p>
                ))}
                <h3>Wallet history</h3>
                {!data.entries.length && <p>No activity yet.</p>}
                {data.entries.map((e) => (
                  <p key={e.entryId}>
                    {date(e.posted)} · {e.kind} · {e.points} points · {e.xp} XP
                    · policy v{e.revision}{" "}
                    {e.expires && "· expires " + date(e.expires)}
                  </p>
                ))}
              </>
            )}
            {stats && (
              <>
                <Stats values={stats.metrics} />
                <div className="grid gap-4 lg:grid-cols-2">
                  <form
                    className="panel"
                    name="policy"
                    onSubmit={submit}
                    key={stats.policy.id}
                  >
                    <h3>Eligibility policy v{stats.policy.revision}</h3>
                    {Object.entries(fields).map(([key, title]) => (
                      <label key={key}>
                        {title}
                        <input
                          required
                          type="number"
                          min={key === "expiryDays" ? 1 : 0}
                          max={key === "expiryDays" ? 3650 : 10000}
                          name={key}
                          defaultValue={
                            stats.policy[key as keyof typeof fields]
                          }
                        />
                      </label>
                    ))}
                    <Reason />
                    <button className="action">Publish policy</button>
                  </form>
                  <form className="panel" name="rewards" onSubmit={submit}>
                    <h3>Simulated inventory</h3>
                    <label>
                      Offer title
                      <input required name="title" maxLength={180} />
                    </label>
                    <label>
                      Points per item
                      <input required type="number" min="1" name="points" />
                    </label>
                    <label>
                      Stock
                      <input required type="number" min="0" name="stock" />
                    </label>
                    <label>
                      Funded units
                      <input required type="number" min="0" name="funding" />
                    </label>
                    <label>
                      Offer expiry
                      <input name="expires" required type="date" />
                    </label>
                    <Reason />
                    <button className="action">Add offer</button>
                  </form>
                  {["fraud-reviews", "wallet/adjustments"].map((path) => (
                    <form
                      name={path}
                      key={path}
                      className="panel"
                      onSubmit={submit}
                    >
                      <h3>
                        {path === "fraud-reviews"
                          ? "Fraud review"
                          : "Ledger correction"}
                      </h3>
                      <label>
                        Wallet
                        <select name="walletId" required>
                          {stats.wallets.map((v) => (
                            <option key={v.walletId} value={v.walletId}>
                              {v.alias} · {v.balance} points{" "}
                              {v.held && " · held"}
                            </option>
                          ))}
                        </select>
                      </label>
                      {path === "fraud-reviews" ? (
                        <label>
                          Review action
                          <select name="decision">
                            <option>HOLD</option>
                            <option>RELEASE</option>
                          </select>
                        </label>
                      ) : (
                        <label>
                          Signed points
                          <input required type="number" name="points" />
                        </label>
                      )}
                      <Reason />
                      <button className="action">
                        {path === "fraud-reviews"
                          ? "Record review"
                          : "Append correction"}
                      </button>
                    </form>
                  ))}
                </div>
                <h3>Offer inventory</h3>
                {stats.catalog.map((i) => (
                  <p key={i.rewardId}>
                    {i.title} · {i.points} points · {i.stock} in stock ·{" "}
                    {i.funding} funded · {date(i.expires)}
                  </p>
                ))}
                <h3>Pending fulfillment</h3>
                {!stats.pending.length && <p>No pending requests.</p>}
                {stats.pending.map((c) => (
                  <form
                    name={"redemptions/" + c.redemptionId + "/fulfillment"}
                    key={c.redemptionId}
                    className="panel"
                    onSubmit={submit}
                  >
                    <strong>
                      {c.title} × {c.quantity} · {c.redemptionId.slice(0, 8)}
                    </strong>
                    <label>
                      Decision
                      <select required name="decision" defaultValue="">
                        <option value="">Choose…</option>
                        <option>CONFIRM</option>
                        <option>REVERSE</option>
                      </select>
                    </label>
                    <Reason />
                    <button className="action">Record fulfillment</button>
                  </form>
                ))}
                <h3>Recent reviews</h3>
                {stats.reviews.map((r, i) => (
                  <p key={i}>
                    {r.alias} · {r.decision} · {r.reason}
                  </p>
                ))}
              </>
            )}
          </fieldset>
        </>
      )}
    </section>
  );
}
