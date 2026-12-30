import { useState, type FormEvent } from "react";
import { MessagesSquare, ScanLine } from "lucide-react";
import { api, ApiError } from "../identity/client";

type Thread = { conversationId: string; locale: string };
type Message = { messageId: string; speaker: string; text: string };
type Classification = {
  answer: string;
  items: { label: string; confidence: number; category: string }[];
};
type Dashboard = {
  configId: string;
  revision: number;
  dailyLimit: number;
  source: string;
  editions: string[];
  published: number;
  metrics: Record<string, number>;
  fixtures: { fixtureId: string; text: string; expected: string }[];
  prompts: {
    promptId: string;
    revision: number;
    capability: string;
    text: string;
  }[];
};
const get = <T,>(path: string) => api<T>(path, "GET", undefined, "ecomate");
const post = <T,>(path: string, body: unknown) =>
  api<T>(path, "POST", body, "ecomate");
async function all<T>(path: string) {
  let cursor: string | null = "0";
  const rows: T[] = [];
  while (cursor) {
    const page: { items: T[]; nextCursor: string | null } = await get(
      path + "?limit=100&cursor=" + cursor,
    );
    rows.push(...page.items);
    cursor = page.nextCursor;
  }
  return rows;
}
export function EcoMate({ admin }: { admin: boolean }) {
  const [open, setOpen] = useState(false),
    [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [notice, setNotice] = useState("");
  const [threads, setThreads] = useState<Thread[]>([]),
    [messages, setMessages] = useState<Message[]>([]),
    [selected, setSelected] = useState(""),
    [locale, setLocale] = useState("en"),
    [scan, setScan] = useState(false),
    [result, setResult] = useState<Classification>(),
    [usage, setUsage] = useState("");
  const [management, setManagement] = useState<Dashboard>();
  async function run(task: () => Promise<void>) {
    if (busy) return;
    setError("");
    setNotice("");
    setBusy(true);
    try {
      await task();
    } catch (e) {
      setError(
        e instanceof ApiError
          ? e.status === 429
            ? "Limit reached. Try again later."
            : e.message
          : "Unable to reach EcoMate.",
      );
    } finally {
      setBusy(false);
    }
  }
  async function refresh() {
    if (admin) {
      setManagement(await get<Dashboard>("management"));
      return;
    }
    setThreads(await all<Thread>("conversations"));
    const row = (
      await get<{
        items: { period: string; count: number; ceiling: number }[];
      }>("usage")
    ).items[0];
    setUsage(
      row && row.period === new Date().toISOString().slice(0, 10)
        ? row.count + " / " + row.ceiling + " requests today (UTC)"
        : "No requests today",
    );
  }
  async function select(id: string) {
    setSelected(id);
    setMessages([]);
    if (!id) return;
    setLocale(threads.find((t) => t.conversationId === id)?.locale ?? locale);
    setMessages(await all<Message>("conversations/" + id + "/messages"));
  }
  function send(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = e.currentTarget,
      fields = new FormData(form),
      text = String(fields.get("question")).trim();
    run(async () => {
      if (scan) {
        setResult(undefined);
        const ids: string[] = [];
        const files = fields
          .getAll("photos")
          .filter((f): f is File => f instanceof File && !!f.name);
        if (
          files.length > 3 ||
          files.some((f) => f.size > 5242880) ||
          (!files.length && !text)
        ) {
          setError("Describe an item or select up to three images, 5 MB each.");
          return;
        }
        for (const file of files) {
          const body = new FormData();
          body.set("file", file);
          ids.push((await post<{ fileId: string }>("files", body)).fileId);
        }
        setResult(
          await post<Classification>("classifications", {
            locale,
            description: text || undefined,
            imageIds: ids.length ? ids : undefined,
          }),
        );
      } else {
        if (!text) return;
        const id =
          selected ||
          (await post<Thread>("conversations", { locale })).conversationId;
        setSelected(id);
        await post("conversations/" + id + "/messages", { text });
        await select(id);
      }
      form.reset();
      await refresh();
    });
  }
  function manage(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = e.currentTarget,
      fields = Object.fromEntries(new FormData(form)),
      path = form.name,
      d = management;
    if (!d) return;
    run(async () => {
      if (path === "configuration")
        await api(
          "configuration/" + d.configId,
          "PUT",
          {
            revision: d.revision + 1,
            settings: { dailyLimit: Number(fields.limit) },
            reason: fields.reason,
          },
          "ecomate",
        );
      else
        await post(
          path,
          path === "knowledge"
            ? { source: d.source, text: d.editions[d.published] }
            : fields,
        );
      form.reset();
      await refresh();
      setNotice("Saved and audited.");
    });
  }
  return (
    <section className="panel my-5" aria-label="EcoMate">
      <div className="flex flex-wrap gap-4 items-center justify-between">
        <div>
          <h2>EcoMate</h2>
          <p className="text-sm">
            Synthetic testing · mock by default ·{" "}
            {admin
              ? "AI management"
              : "Waste identification and environmental questions"}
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
          {open ? "Close EcoMate" : "Open EcoMate"}
        </button>
      </div>
      {open && (
        <>
          <div role="status">{busy ? "Working…" : notice}</div>
          {error && <p role="alert">{error}</p>}
          <fieldset disabled={busy} className="grid gap-4 min-w-0">
            {admin ? (
              management && (
                <>
                  <div className="grid grid-cols-2 md:grid-cols-4 gap-3">
                    {Object.entries(management.metrics).map(([name, value]) => (
                      <div className="rounded-xl bg-emerald-50 p-3" key={name}>
                        <span className="capitalize">{name}</span>
                        <strong className="block text-xl">
                          {Number(value)
                            .toFixed(name.toLowerCase() === "cost" ? 9 : 2)
                            .replace(/\.00$/, "")}
                        </strong>
                      </div>
                    ))}
                  </div>
                  <p>
                    Mock usage is estimated at zero cost. Other costs use
                    configured USD rates and exclude unknown charges. Quality is
                    the fraction of matching evaluations
                  </p>
                  <div className="grid md:grid-cols-2 gap-4">
                    <form name="knowledge" className="panel" onSubmit={manage}>
                      <h3>Reviewed knowledge · v{management.published}</h3>
                      <small>{management.source}</small>
                      <p>{management.editions[management.published - 1]}</p>
                      {management.editions[management.published] && (
                        <>
                          <p>
                            Next revision ·{" "}
                            {management.editions[management.published]}
                          </p>
                          <button className="action">
                            Publish next revision
                          </button>
                        </>
                      )}
                    </form>
                    <form name="prompts" className="panel" onSubmit={manage}>
                      <h3>Prompt revisions</h3>
                      <label>
                        Capability
                        <select name="capability">
                          <option>chat</option>
                          <option>classification</option>
                        </select>
                      </label>
                      <label>
                        New template
                        <input name="text" required maxLength={500} />
                      </label>
                      <button className="action">Publish prompt</button>
                    </form>
                    <form
                      name="evaluations"
                      className="panel"
                      onSubmit={manage}
                    >
                      <h3>Quality checks</h3>
                      <label>
                        Fixture
                        <select name="fixtureId">
                          {management.fixtures.map((f) => (
                            <option key={f.fixtureId} value={f.fixtureId}>
                              {f.text} → {f.expected}
                            </option>
                          ))}
                        </select>
                      </label>
                      <label>
                        Prompt
                        <select name="promptId">
                          {management.prompts.map((p) => (
                            <option key={p.promptId} value={p.promptId}>
                              {p.capability} v{p.revision} · {p.text}
                            </option>
                          ))}
                        </select>
                      </label>
                      <button className="action">Run evaluation</button>
                    </form>
                    <form
                      name="configuration"
                      key={management.revision}
                      className="panel"
                      onSubmit={manage}
                    >
                      <h3>Quota for new daily periods</h3>
                      <label>
                        Requests per account
                        <input
                          type="number"
                          name="limit"
                          required
                          min={1}
                          max={100}
                          defaultValue={management.dailyLimit}
                        />
                      </label>
                      <label>
                        Reason
                        <input required name="reason" maxLength={191} />
                      </label>
                      <button className="action">Update quota</button>
                    </form>
                  </div>
                </>
              )
            ) : (
              <>
                <div className="flex flex-wrap gap-3 items-center">
                  {["Conversation", "Classify waste"].map((title, i) => (
                    <button
                      key={title}
                      aria-pressed={scan === !!i}
                      className="flex gap-2 rounded-full p-3 aria-pressed:bg-lime-200"
                      onClick={() => {
                        setScan(!!i);
                        setResult(undefined);
                        setError("");
                        if (selected)
                          setLocale(
                            threads.find((t) => t.conversationId === selected)
                              ?.locale ?? locale,
                          );
                      }}
                    >
                      {i ? <ScanLine /> : <MessagesSquare />}
                      {title}
                    </button>
                  ))}
                  <small>{usage}</small>
                </div>
                <div className="grid sm:grid-cols-2 gap-3">
                  {!scan && (
                    <label>
                      History
                      <select
                        value={selected}
                        onChange={(e) => run(() => select(e.target.value))}
                      >
                        <option value="">New conversation</option>
                        {threads.map((t) => (
                          <option
                            key={t.conversationId}
                            value={t.conversationId}
                          >
                            {t.locale} · {t.conversationId.slice(0, 8)}
                          </option>
                        ))}
                      </select>
                    </label>
                  )}
                  <label>
                    Language
                    <select
                      value={locale}
                      disabled={!scan && !!selected}
                      onChange={(e) => setLocale(e.target.value)}
                    >
                      <option value="en">English</option>
                      <option value="hi">हिन्दी</option>
                      <option value="mr">मराठी</option>
                    </select>
                  </label>
                </div>
                {!scan && (
                  <div className="grid gap-3 break-words">
                    {messages.length === 0 && (
                      <p>
                        Try “paper and glass” or describe a material in your
                        language.
                      </p>
                    )}
                    {messages.map((m) => (
                      <article
                        key={m.messageId}
                        className={
                          m.speaker === "user"
                            ? "justify-self-end rounded-xl bg-stone-100 p-3"
                            : "rounded-xl p-3 bg-emerald-50"
                        }
                      >
                        <strong>
                          {m.speaker === "user" ? "You" : "EcoMate"}
                        </strong>
                        <p>{m.text}</p>
                        {m.speaker === "assistant" && (
                          <div className="flex gap-3 mt-2">
                            {[1, 5].map((rating) => (
                              <button
                                className="underline"
                                key={rating}
                                onClick={() =>
                                  run(async () => {
                                    await post(
                                      "messages/" + m.messageId + "/feedback",
                                      { rating },
                                    );
                                    setNotice("Feedback recorded.");
                                  })
                                }
                              >
                                {rating === 5 ? "Helpful" : "Needs work"}
                              </button>
                            ))}
                          </div>
                        )}
                      </article>
                    ))}
                  </div>
                )}
                <form
                  key={String(scan) + selected}
                  onSubmit={send}
                  className="grid gap-3"
                >
                  <label>
                    {scan ? "Item description" : "Ask EcoMate"}
                    <input
                      required={!scan}
                      name="question"
                      maxLength={500}
                      autoComplete="off"
                    />
                  </label>
                  {scan && (
                    <label>
                      Up to three PNG or JPEG images · 5 MB each
                      <input
                        type="file"
                        name="photos"
                        multiple
                        accept="image/png,image/jpeg"
                      />
                      Mock vision recognizes test swatches only. Real
                      photographs need clarification.
                    </label>
                  )}
                  <small>
                    Use synthetic examples only. Avoid personal details. No
                    verified local disposal advice.
                  </small>
                  <button className="action">
                    {scan ? "Identify items" : "Send question"}
                  </button>
                </form>
                {scan && result && (
                  <div aria-live="polite">
                    <ul>
                      {result.items.map((item, i) => (
                        <li key={i}>
                          {item.label} · {Math.round(item.confidence * 100)}%
                          classification confidence
                        </li>
                      ))}
                    </ul>
                    <p>{result.answer}</p>
                  </div>
                )}
              </>
            )}
          </fieldset>
        </>
      )}
    </section>
  );
}
