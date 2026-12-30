import { useState, type FormEvent } from "react";
import { ChartNoAxesCombined } from "lucide-react";
import { api, ApiError } from "../identity/client";
type Factor = {
  factorId: string;
  activity: string;
  unit: string;
  region: string;
  coefficient: number;
  effective: string;
  revision: number;
  source: string;
  methodology: string;
};
const smaller: Record<string, string> = {
  km: "m",
  "bus km": "bus m",
  kWh: "Wh",
  kg: "g",
  "kg butane": "g butane",
  "kg PET": "g PET",
  "kg LPG": "g LPG",
};
type Line = {
  entryId: string;
  period: string;
  quantity: number;
  factor: Factor;
  co2e: number;
};
type Assessment = {
  assessmentId: string;
  period: string;
  entries: Line[];
  co2e: number;
  baseline: number;
  change: number;
};
type Goal = { target: number; deadline: string };
type Page<T> = { items: T[]; nextCursor?: string | null };
const get = <T,>(path: string) => api<T>(path, "GET", undefined, "carbon");
const post = <T,>(path: string, body: unknown) =>
  api<T>(path, "POST", body, "carbon");
const fmt = (v: number) =>
  v.toLocaleString("en-IN", { maximumFractionDigits: 9 });
function Bars({ rows }: { rows: [string, number][] }) {
  const max = Math.max(...rows.map((r) => r[1]), 0);
  return (
    <ul className="grid gap-3">
      {rows.map(([name, value]) => (
        <li key={name}>
          <div className="flex justify-between gap-3">
            <span className="capitalize">{name}</span>
            <strong>{fmt(value)} kg</strong>
          </div>
          <div className="bg-stone-100 h-2 rounded-full mt-1">
            <div
              className="bg-emerald-600 h-full rounded-full"
              style={{ width: (max ? (100 * value) / max : 0) + "%" }}
            />
          </div>
        </li>
      ))}
    </ul>
  );
}
export function Carbon({ admin }: { admin: boolean }) {
  const [open, setOpen] = useState(false),
    [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [notice, setNotice] = useState("");
  const [factors, setFactors] = useState<Factor[]>([]),
    [lines, setLines] = useState<Line[]>([]),
    [history, setHistory] = useState<Assessment[]>([]),
    [goals, setGoals] = useState<Goal[]>([]);
  const [period, setPeriod] = useState(new Date().toISOString().slice(0, 7)),
    [focus, setFocus] = useState(""),
    [tips, setTips] = useState<string[]>([]),
    [eligible, setEligible] = useState(false),
    [what, setWhat] = useState<number>();
  const [category, setCategory] = useState("transport");
  const [candidates, setCandidates] = useState<Factor[]>([]);
  const [choice, setChoice] = useState("IN");
  const [dirty, setDirty] = useState(false);
  const draft = lines.filter((l) => l.period === period);
  const region = admin
    ? "IN"
    : (draft[0]?.factor.region ??
      history.find((r) => r.period === period)?.entries[0]?.factor.region ??
      choice);
  const active = factors.filter(
    (f) => f.region === region && (admin || f.effective.slice(0, 7) <= period),
  );
  const latest = active.filter(
    (f, i) => active.findIndex((x) => x.activity === f.activity) === i,
  );
  const missing = factors
    .filter(
      (f) =>
        f.region === "IN" && !latest.some((a) => a.activity === f.activity),
    )
    .map((f) => f.activity);
  const selected = latest.find((f) => f.activity === category),
    current = history.find((row) => row.assessmentId === focus);
  const candidate = candidates.find((f) => f.activity === category);
  const locked = history.some((r) => r.period === period);
  async function run(task: () => Promise<void>) {
    if (busy) return;
    setBusy(true);
    setError("");
    setNotice("");
    try {
      await task();
    } catch (e) {
      setError(
        e instanceof ApiError && e.status === 422
          ? "No published factor for that region and month."
          : e instanceof ApiError && e.status === 409
            ? "That period or revision has already been saved. Reopen Carbon to refresh."
            : e instanceof Error
              ? e.message
              : "Could not load Carbon.",
      );
    } finally {
      setBusy(false);
    }
  }
  async function inspect(id: string) {
    setWhat(undefined);
    setFocus("");
    setTips([]);
    setEligible(false);
    if (!id) return;
    const root = "assessments/" + id + "/";
    const [r, e] = await Promise.all([
      get<Page<{ text: string }>>(root + "recommendations"),
      get<{ eligible: boolean }>(root + "eligibility"),
    ]);
    setTips(r.items.map((t) => t.text));
    setEligible(e.eligible);
    setFocus(id);
  }
  async function refresh() {
    setDirty(false);
    const catalogue = await get<Page<Factor> & { candidates?: Factor[] }>(
      "factors",
    );
    setFactors(catalogue.items);
    setCandidates(catalogue.candidates ?? []);
    if (admin) return;
    const [drafts, targets] = await Promise.all([
      get<Page<Line>>("activities"),
      get<Page<Goal>>("goals"),
    ]);
    setLines(drafts.items);
    setGoals(targets.items);
    const actual: Assessment[] = [];
    let cursor: string | null = "0";
    while (cursor) {
      const data: Page<Assessment> = await get(
        "assessments?limit=100&cursor=" + cursor,
      );
      actual.push(...data.items);
      cursor = data.nextCursor ?? null;
    }
    setHistory(actual);
    await inspect(actual[0]?.assessmentId ?? "");
  }
  function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = e.currentTarget,
      fields = Object.fromEntries(new FormData(form));
    run(async () => {
      if (form.name === "review" && candidate) {
        const { coefficient, effective, source, methodology } = candidate;
        await api(
          "configuration/" + candidate.factorId,
          "PUT",
          {
            revision: candidate.revision,
            settings: { coefficient, effective, source, methodology },
            reason: fields.reason,
          },
          "carbon",
        );
      } else if (form.name === "configuration" && selected) {
        await api(
          "configuration/" + selected.factorId,
          "PUT",
          {
            revision: selected.revision + 1,
            settings: {
              coefficient: Number(fields.coefficient),
              effective: fields.effective + "-01",
              source: fields.source,
              methodology: fields.methodology,
            },
            reason: fields.reason,
          },
          "carbon",
        );
      } else if (form.name === "simulation" && current) {
        const changes = Object.fromEntries(
          Object.entries(fields).map(([k, v]) => [k, Number(v)]),
        );
        setWhat(
          (
            await post<{ co2e: number }>("simulations", {
              assessmentId: focus,
              changes,
            })
          ).co2e,
        );
        return;
      } else if (form.name === "goals") {
        await post("goals", {
          target: Number(fields.target),
          deadline: fields.deadline + "T23:59:59Z",
        });
      } else if (form.name === "activities") {
        if (!latest.some((f) => fields[f.activity] !== "")) {
          setError("Enter at least one activity.");
          return;
        }
        for (const f of latest) {
          const value = fields[f.activity];
          if (value !== "")
            await post("activities", {
              activity: f.activity,
              quantity: Number(value),
              unit: fields[f.activity + "Unit"] ?? f.unit,
              region,
              period,
            });
        }
        setLines((await get<Page<Line>>("activities")).items);
        form.reset();
        setDirty(false);
        setNotice("Draft saved. Review your totals before finalizing.");
        return;
      }
      form.reset();
      await refresh();
      setNotice("Saved.");
    });
  }
  return (
    <section className="panel my-5" aria-label="Carbon">
      <div className="flex flex-wrap gap-4 items-center justify-between">
        <div>
          <h2 className="flex items-center gap-2">
            <ChartNoAxesCombined />
            Carbon
          </h2>
          <p>
            {admin ? "Emission factors" : "Monthly footprint"} ·{" "}
            {region === "IN"
              ? "India · Synthetic estimates"
              : "France · Synthetic test estimates"}
          </p>
        </div>
        <button
          className="action"
          disabled={busy}
          aria-expanded={open}
          onClick={() => {
            setOpen(!open);
            if (!open) run(refresh);
          }}
        >
          {open ? "Close Carbon" : "Open Carbon"}
        </button>
      </div>
      {open && (
        <>
          <p className="text-sm">
            Development estimates in kg CO₂e. No certified credits or rewards.
          </p>
          <p role="status">{busy ? "Working…" : notice}</p>
          {error && <p role="alert">{error}</p>}
          <fieldset disabled={busy} className="grid gap-5 min-w-0">
            {admin ? (
              <>
                <label>
                  Activity
                  <select
                    value={category}
                    onChange={(e) => setCategory(e.target.value)}
                  >
                    {latest.map((f) => (
                      <option key={f.activity}>{f.activity}</option>
                    ))}
                  </select>
                </label>
                {candidate && (
                  <form
                    name="review"
                    onSubmit={submit}
                    className="panel grid gap-2"
                    key={candidate.factorId}
                  >
                    <h3>France · Synthetic test factors</h3>
                    <p>
                      {candidate.activity} · {fmt(candidate.coefficient)} kg
                      CO₂e/{candidate.unit} · v{candidate.revision} · from{" "}
                      {candidate.effective}
                    </p>
                    <p>{candidate.methodology}</p>
                    <p className="break-words">{candidate.source}</p>
                    <label>
                      Review reason
                      <input required name="reason" maxLength={160} />
                    </label>
                    <button className="action">Publish synthetic French fixture</button>
                  </form>
                )}
                {selected && (
                  <form
                    key={selected.factorId}
                    name="configuration"
                    onSubmit={submit}
                    className="grid gap-3 md:grid-cols-2"
                  >
                    <label>
                      kg CO₂e per {selected.unit}
                      <input
                        name="coefficient"
                        required
                        min="0"
                        type="number"
                        step="0.000000001"
                      />
                    </label>
                    <label>
                      Effective month
                      <input
                        type="month"
                        name="effective"
                        min={selected.effective.slice(0, 7)}
                        required
                      />
                    </label>
                    <label>
                      Source label
                      <input required maxLength={160} name="source" />
                    </label>
                    <label>
                      Methodology
                      <input required maxLength={160} name="methodology" />
                    </label>
                    <label>
                      Revision reason
                      <input required maxLength={160} name="reason" />
                    </label>
                    <button className="action self-end">
                      Publish synthetic v{selected.revision + 1}
                    </button>
                  </form>
                )}
                {factors
                  .filter((f) => f.activity === category)
                  .map((f) => (
                    <article
                      key={f.factorId}
                      className="rounded-xl bg-stone-50 p-4 break-words"
                    >
                      <strong>
                        v{f.revision} · {fmt(f.coefficient)} kg CO₂e/{f.unit} ·{" "}
                        {f.region}
                      </strong>
                      <p>
                        From {f.effective} · {f.source}
                      </p>
                      <p>{f.methodology}</p>
                    </article>
                  ))}
              </>
            ) : (
              <>
                <div className="grid gap-4 lg:grid-cols-2">
                  <div className="panel">
                    <h3 className="text-lg font-semibold">
                      Monthly activities
                    </h3>
                    <label>
                      Reporting month
                      <input
                        type="month"
                        min="2000-01"
                        max={new Date().toISOString().slice(0, 7)}
                        required
                        value={period}
                        onChange={(e) => {
                          setNotice("");
                          setDirty(false);
                          setPeriod(e.target.value);
                        }}
                      />
                    </label>
                    <label>
                      Factor region
                      <select
                        value={region}
                        disabled={locked || !!draft.length || dirty}
                        onChange={(e) => {
                          setChoice(e.target.value);
                          setNotice("");
                        }}
                      >
                        <option value="IN">India · synthetic</option>
                        <option value="FR">France · Synthetic test factors</option>
                      </select>
                    </label>
                    <p className="text-sm">
                      One region per month. Uncertainty is not quantified.
                      Missing activities are excluded, not zero.
                    </p>
                    {!!missing.length && (
                      <p role="status">
                        No published factor for this region and month:{" "}
                        {[...new Set(missing)].join(", ")}.
                      </p>
                    )}
                    {locked ? (
                      <p>Finalized. Select another month to add activities.</p>
                    ) : (
                      period &&
                      latest.length > 0 && (
                        <form
                          key={region + period + JSON.stringify(draft)}
                          name="activities"
                          onChange={() => {
                            setDirty(true);
                            setNotice("");
                          }}
                          onSubmit={submit}
                          className="grid grid-cols-2 gap-3"
                        >
                          {latest.map((f) => (
                            <div key={f.activity}>
                              <label className="capitalize">
                                {f.activity}{" "}
                                <span className="normal-case">
                                  (
                                  {smaller[f.unit]
                                    ? "choose unit below"
                                    : f.unit}
                                  )
                                </span>
                                <input
                                  type="number"
                                  min={0}
                                  max={1e12}
                                  step="0.000000001"
                                  name={f.activity}
                                  placeholder="Leave blank to keep"
                                />
                              </label>
                              {draft
                                .filter((l) => l.factor.activity === f.activity)
                                .map((l) => (
                                  <small key={l.entryId} className="block">
                                    Saved {fmt(l.quantity)} {l.factor.unit} · v
                                    {l.factor.revision}
                                  </small>
                                ))}
                              {smaller[f.unit] && (
                                <select
                                  aria-label={"Input unit in " + f.unit}
                                  name={f.activity + "Unit"}
                                  defaultValue={f.unit}
                                >
                                  <option>{f.unit}</option>
                                  <option>{smaller[f.unit]}</option>
                                </select>
                              )}
                              {region === "FR" && (
                                <small className="block">
                                  {f.methodology} · {fmt(f.coefficient)} kg
                                  CO₂e/{f.unit}
                                </small>
                              )}
                            </div>
                          ))}
                          <p className="col-span-2 text-sm">
                            Enter monthly totals in the selected units. Saved
                            quantities use the catalogue units. Blank fields
                            leave saved amounts unchanged. Use zero for no
                            activity.
                          </p>
                          <button className="action col-span-2">
                            Save monthly draft
                          </button>
                        </form>
                      )
                    )}
                    {!!draft.length && !dirty && (
                      <>
                        <strong>
                          Saved draft · {draft.length} of 6 categories
                        </strong>
                        <Bars
                          rows={draft.map((l) => [l.factor.activity, l.co2e])}
                        />
                        <p>
                          Finalizing locks these saved values for the month.
                        </p>
                        <button
                          className="action"
                          onClick={() =>
                            run(async () => {
                              await post("assessments", {
                                entryIds: draft.map((l) => l.entryId),
                                region,
                                assessmentId: crypto.randomUUID(),
                              });
                              await refresh();
                              setNotice("Assessment finalized.");
                            })
                          }
                        >
                          Finalize saved draft
                        </button>
                      </>
                    )}
                  </div>
                  <div className="panel">
                    <h3 className="text-lg font-semibold">Actual history</h3>
                    {!history.length ? (
                      <p>No finalized months yet.</p>
                    ) : (
                      <>
                        <Bars
                          rows={history
                            .slice(0, 12)
                            .reverse()
                            .map((r) => [
                              r.period + " · " + r.entries[0]?.factor.region,
                              r.co2e,
                            ])}
                        />
                        <label>
                          Assessment
                          <select
                            aria-label="Assessment"
                            value={focus}
                            onChange={(e) => run(() => inspect(e.target.value))}
                          >
                            {history.map((r) => (
                              <option
                                key={r.assessmentId}
                                value={r.assessmentId}
                              >
                                {r.period} · {r.entries[0]?.factor.region} ·{" "}
                                {fmt(r.co2e)} kg CO₂e
                              </option>
                            ))}
                          </select>
                        </label>
                        {current && (
                          <>
                            <strong className="text-3xl">
                              {fmt(current.co2e)} kg CO₂e
                            </strong>
                            <p>
                              {current.change > 0 ? "+" : ""}
                              {fmt(current.change)} kg vs the earliest matching
                              categories and region at this month's rates (
                              {fmt(current.baseline)} kg).
                            </p>
                            <Bars
                              rows={current.entries.map((l) => [
                                l.factor.activity,
                                l.co2e,
                              ])}
                            />
                            <details>
                              <summary>Calculation details</summary>
                              {current.entries.map((l) => (
                                <p className="py-2 break-words" key={l.entryId}>
                                  {l.factor.activity} · {l.quantity}{" "}
                                  {l.factor.unit} × {l.factor.coefficient} · v
                                  {l.factor.revision} · {l.factor.region} ·{" "}
                                  {l.factor.effective} · {l.factor.source} ·{" "}
                                  {l.factor.methodology}
                                </p>
                              ))}
                            </details>
                            <small>
                              {eligible
                                ? "Local eligibility recorded."
                                : "No eligibility event for this month."}
                            </small>
                            {tips.map((t) => (
                              <p key={t}>{t}</p>
                            ))}
                          </>
                        )}
                      </>
                    )}
                  </div>
                </div>
                <div className="grid gap-4 lg:grid-cols-2">
                  <form className="panel" name="goals" onSubmit={submit}>
                    <h3 className="text-lg font-semibold">Reduction goals</h3>
                    <label>
                      Monthly ceiling (kg CO₂e)
                      <input
                        required
                        name="target"
                        min="0"
                        type="number"
                        step="0.000000001"
                      />
                    </label>
                    <label>
                      Target date
                      <input
                        required
                        type="date"
                        name="deadline"
                        min={new Date().toISOString().slice(0, 10)}
                      />
                    </label>
                    <button className="action">Save goal</button>
                    {goals.map((g) => (
                      <p key={g.deadline}>
                        {fmt(g.target)} kg by {g.deadline.slice(0, 10)}
                        {current &&
                          " · " +
                            (current.co2e <= g.target
                              ? "Within target"
                              : fmt(current.co2e - g.target) +
                                " kg above target") +
                            " in " +
                            current.period}
                      </p>
                    ))}
                  </form>
                  {current && (
                    <form
                      className="panel"
                      key={focus}
                      name="simulation"
                      onSubmit={submit}
                      onChange={() => setWhat(undefined)}
                    >
                      <h3 className="text-lg font-semibold">
                        What if? · {current.period}
                      </h3>
                      <p>Replace quantities to model a separate scenario.</p>
                      <div className="grid grid-cols-2 gap-3">
                        {current.entries.map((l) => (
                          <label key={l.entryId}>
                            {l.factor.activity} ({l.factor.unit})
                            <input
                              name={l.factor.activity}
                              defaultValue={l.quantity}
                              type="number"
                              min={0}
                              step="0.000000001"
                              required
                            />
                          </label>
                        ))}
                      </div>
                      <button className="action">Run simulation</button>
                      {what !== undefined && (
                        <output>
                          Scenario · {fmt(what)} kg CO₂e ·{" "}
                          {fmt(Math.abs(current.co2e - what))} kg{" "}
                          {what <= current.co2e ? "lower" : "higher"}
                        </output>
                      )}
                    </form>
                  )}
                </div>
              </>
            )}
          </fieldset>
        </>
      )}
    </section>
  );
}
