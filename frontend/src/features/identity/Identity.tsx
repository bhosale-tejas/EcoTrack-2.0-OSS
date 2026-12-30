import { AdminFactor } from "./AdminFactor";
import { PrivatePreview } from "../media/PrivatePreview";
import { Administration } from "../admin/Administration";
import { Notifications } from "../notification/Notifications";
import { Community } from "../community/Community";
import { Rewards } from "../rewards/Rewards";
import { Carbon } from "../carbon/Carbon";
import { EcoMate } from "../ecomate/EcoMate";
import { Orders } from "../orders/Orders";
import { Market } from "../market/Market";
import { Civic } from "../civic/Civic";
import {
  useState,
  useEffect,
  useRef,
  type ReactNode,
  type FormEvent,
} from "react";
import { Link, useNavigate, useLocation } from "react-router-dom";
import { api, ApiError, type Profile, type Review } from "./client";

export const login = "/oauth2/authorization/eco";
const pages = {
  register: [
    "Create a citizen account",
    "registrations",
    "Check the local mailbox for a verification code.",
  ],
  verify: [
    "Verify email",
    "verifications",
    "Email verified. You can now sign in.",
  ],
  forgot: [
    "Recover access",
    "password-resets",
    "If eligible, a reset code is in the local mailbox.",
  ],
  reset: [
    "Reset password",
    "password-resets/confirm",
    "Password changed. Please sign in again.",
  ],
  invite: [
    "Accept worker invitation",
    "invitations/accept",
    "Invitation accepted. Sign in to continue.",
  ],
} as const;
type Fields = Record<string, string>;
function Form({
  title,
  children,
  submit,
  label = "Save",
  success = "Saved.",
}: {
  title: string;
  children: ReactNode;
  submit: (data: Fields, form: FormData) => Promise<unknown>;
  label?: string;
  success?: string;
}) {
  const [busy, setBusy] = useState(false),
    [message, setMessage] = useState("");
  async function send(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const el = e.currentTarget,
      data = new FormData(el);
    setBusy(true);
    setMessage("");
    try {
      await submit(Object.fromEntries(data) as Fields, data);
      el.reset();
      setMessage(success);
    } catch (error) {
      setMessage(error instanceof Error ? error.message : "Please try again.");
    } finally {
      setBusy(false);
    }
  }
  return (
    <form className="panel" onSubmit={send}>
      <h2>{title}</h2>
      {children}
      <button className="action" disabled={busy}>
        {busy ? "Working…" : label}
      </button>
      <p role="status">{message}</p>
    </form>
  );
}
function Field({
  name,
  label,
  type = "text",
  value,
}: {
  name: string;
  label: string;
  type?: string;
  value?: string;
}) {
  return (
    <label>
      {label}
      <input
        required
        name={name}
        type={type}
        defaultValue={value}
        autoComplete={
          type === "password"
            ? "new-password"
            : type === "email"
              ? "email"
              : "off"
        }
        minLength={type === "password" ? 15 : undefined}
      />
    </label>
  );
}
export function PublicForm({ page }: { page: keyof typeof pages }) {
  const [title, url, success] = pages[page];
  return (
    <section className="max-w-lg mx-auto py-8">
      <Form
        key={page}
        title={title}
        label="Continue"
        success={success}
        submit={(data) => api(url, "POST", data)}
      >
        {page === "register" || page === "forgot" ? (
          <Field name="email" label="Email address" type="email" />
        ) : (
          <Field name="token" label="Code from the local mailbox" />
        )}
        {["register", "reset", "invite"].includes(page) && (
          <Field
            name="password"
            type="password"
            label={
              page === "invite"
                ? "Existing password or new passphrase (15+ characters)"
                : "New passphrase (15+ characters)"
            }
          />
        )}
      </Form>
      <nav className="flex gap-4 flex-wrap mt-5 text-sm underline">
        <a href={login}>Sign in</a>
        <Link to="/verify">Verify email</Link>
        <Link to="/forgot">Forgot password</Link>
        <Link to="/reset">Use reset code</Link>
      </nav>
    </section>
  );
}
export function Workspace() {
  const [factor, verify] = useState(false);
  const [me, set] = useState<Profile>(),
    [error, show] = useState(""),
    [pending, list] = useState<Review[]>([]);
  const navigate = useNavigate(),
    location = useLocation();
  const generation = useRef(0);
  async function refresh() {
    const request = ++generation.current;
    try {
      const data = await api<Profile>("accounts/me");
      if (generation.current !== request) return;
      const reviews = data.permissions.includes("seller.review")
        ? await api<Review[]>("seller-applications")
        : [];
      if (generation.current !== request) return;
      list(reviews);
      set(data);
      show("");
    } catch (e) {
      if (generation.current !== request) return;
      set(undefined);
      list([]);
      show(e instanceof ApiError ? e.message : "Connection unavailable.");
    }
  }
  useEffect(() => {
    void refresh();
    const check = () => void refresh();
    window.addEventListener("focus", check);
    return () => {
      ++generation.current;
      window.removeEventListener("focus", check);
    };
  }, []);
  // Clear visible private data without polling or extending the server session.
  useEffect(() => {
    if (!me) return;
    const minutes = me.activeRole === "ADMIN" ? 15 : 30;
    const timer = window.setTimeout(() => {
      ++generation.current;
      set(undefined);
      list([]);
      show("Please sign in again.");
    }, minutes * 60_000);
    return () => window.clearTimeout(timer);
  }, [me]);
  async function run(task: () => Promise<unknown>) {
    try {
      await task();
      show("");
      await refresh();
    } catch (e) {
      if (e instanceof ApiError && [401, 403].includes(e.status))
        await refresh();
      throw e;
    }
  }
  if (!me)
    return (
      <div className="panel">
        {error ? (
          <>
            <p>{error}</p>
            <a className="action" href={login}>
              Sign in
            </a>
          </>
        ) : (
          <p>Checking your session…</p>
        )}
      </div>
    );
  const path = location.pathname.slice(1);
  if (path !== "profile" && me.activeRole.toLowerCase() !== path)
    return (
      <div className="panel">
        This portal requires its active role.{" "}
        <Link to="/profile">Switch role</Link>
      </div>
    );
  const allowed = (p: string) => me.permissions.includes(p);
  return (
    <>
      <div className="rounded-3xl bg-[#123f36] text-white p-8 mb-6">
        <div className="flex justify-between gap-4 flex-wrap">
          <div>
            <p className="text-lime-200">
              {me.activeRole} · {me.email}
            </p>
            <h1 className="text-3xl font-semibold mt-2">{me.displayName}</h1>
          </div>
          <button
            className="underline"
            onClick={() =>
              api("sessions/current", "DELETE")
                .then(() => {
                  set(undefined);
                  navigate("/");
                })
                .catch(() => show("Sign out failed. Please retry."))
            }
          >
            Sign out
          </button>
        </div>
        <div className="mt-5 flex gap-2 flex-wrap">
          {me.roles.map((role) => (
            <button
              key={role}
              aria-pressed={role === me.activeRole}
              className="rounded-full border px-4 py-2 aria-pressed:text-green-950 aria-pressed:bg-lime-200"
              onClick={() =>
                role==="ADMIN" ? (me.activeRole==="ADMIN"?navigate("/admin"):verify(true)) : run(() => api("session/role", "PUT", { role }))
                  .then(() => navigate("/" + role.toLowerCase()))
                  .catch(() => show("Role unavailable."))
              }
            >
              {role}
            </button>
          ))}
        </div>
        {factor&&me.roles.includes("ADMIN")&&<AdminFactor key={me.accountId} close={()=>verify(false)} done={()=>{verify(false);void refresh().then(()=>navigate("/admin"));}}/>}
      </div>
      {path === "admin" && (
        <Administration
          key={"admin-" + me.accountId + me.permissions.join(",")}
          me={me}
        />
      )}
      <p role="alert">{error}</p>
      {path !== "profile" && (
        <Notifications
          key={"notifications-" + me.accountId + me.activeRole}
          manage={me.activeRole === "ADMIN" && allowed("notification.manage")}
          broadcast={
            me.activeRole === "ADMIN" && allowed("notification.broadcast")
          }
        />
      )}
      {path !== "profile" &&
        (me.activeRole === "CITIZEN" ||
          (me.activeRole === "ADMIN" &&
            (allowed("community.publish") ||
              allowed("community.moderate")))) && (
          <Community
            key={"community-" + me.accountId + me.activeRole}
            admin={me.activeRole === "ADMIN"}
            publish={allowed("community.publish")}
            moderate={allowed("community.moderate")}
          />
        )}
      {path !== "profile" &&
        (me.activeRole === "CITIZEN" ||
          (me.activeRole === "ADMIN" && allowed("reward.manage"))) && (
          <Rewards
            key={"reward-" + me.accountId + me.activeRole}
            admin={me.activeRole === "ADMIN"}
          />
        )}
      {path !== "profile" &&
        (me.activeRole === "CITIZEN" ||
          (me.activeRole === "ADMIN" && allowed("carbon.manage"))) && (
          <Carbon
            key={"carbon-" + me.accountId + me.activeRole}
            admin={me.activeRole === "ADMIN"}
          />
        )}
      {path !== "profile" &&
        (me.activeRole === "CITIZEN" ||
          (me.activeRole === "ADMIN" && allowed("ai.manage"))) && (
          <EcoMate
            key={"eco-" + me.accountId + me.activeRole}
            admin={me.activeRole === "ADMIN"}
          />
        )}
      {path === "admin" &&
        !allowed("market.moderate") &&
        me.permissions.some((p) => p.startsWith("finance.")) && (
          <Orders me={me} />
        )}
      {path !== "profile" &&
        (["CITIZEN", "SELLER"].includes(me.activeRole) ||
          allowed("market.moderate")) && (
          <Market me={me} key={"market-" + me.accountId + me.activeRole} />
        )}
      {path !== "profile" &&
        (["CITIZEN", "WORKER"].includes(me.activeRole) ||
          allowed("civic.read")) && (
          <Civic key={"civic-" + me.accountId + me.activeRole} me={me} />
        )}
      <section className="grid gap-5 md:grid-cols-2 items-start">
        <Form
          title="Your profile"
          submit={(d) => run(() => api("accounts/" + me.accountId, "PATCH", d))}
        >
          <Field
            name="displayName"
            label="Display name"
            value={me.displayName}
          />
          <p className="text-xs break-all">Account ID · {me.accountId}</p>
        </Form>
        <Form
          title="Addresses"
          submit={(d) => run(() => api("accounts/me/addresses", "POST", d))}
        >
          {me.addresses.map((a, i) => (
            <p key={i}>{a}</p>
          ))}
          <Field name="address" label="New address" />
        </Form>
        {me.activeRole === "CITIZEN" && !me.roles.includes("SELLER") && (
          <Form
            title="Apply to sell"
            label="Submit application"
            success="Submitted for review."
            submit={(_, f) =>
              run(async () => {
                const upload = await api<{ fileId: string }>(
                  "files",
                  "POST",
                  f,
                );
                await api("seller-applications", "POST", {
                  documentId: upload.fileId,
                });
              })
            }
          >
            <label>
              Synthetic document · PDF, JPEG or PNG, up to 10 MiB
              <input
                required
                type="file"
                name="file"
                accept="application/pdf,image/png,image/jpeg"
              />
            </label>
          </Form>
        )}
        {allowed("worker.invite") && (
          <Form
            title="Invite a worker"
            label="Send invitation"
            submit={(d) =>
              run(() => api("invitations", "POST", { ...d, role: "WORKER" }))
            }
          >
            <Field name="email" label="Worker email" type="email" />
            <Field name="reason" label="Invitation reason" />
          </Form>
        )}
        {allowed("seller.review") && pending.length === 0 && (
          <div className="panel">No pending seller applications.</div>
        )}
        {allowed("seller.review") &&
          pending.map((r) => (
            <Form
              key={r.applicationId}
              title={"Seller · " + r.email}
              submit={(d) =>
                run(() =>
                  api(
                    "seller-applications/" + r.applicationId + "/decisions",
                    "POST",
                    d,
                  ),
                )
              }
            >
              <p className="break-all">Quarantined document · {r.documentId}</p>
              <PrivatePreview label="seller document" pages path={"/api/v1/identity/seller-applications/" + r.applicationId + "/document"} />
              <label>
                Decision
                <select name="decision">
                  <option>REJECT</option>
                  <option>APPROVE</option>
                </select>
              </label>
              <Field name="reason" label="Decision reason" />
            </Form>
          ))}
        {allowed("account.restrict") && (
          <Form
            title="Restrict an account"
            submit={(d) =>
              run(() =>
                api("accounts/" + d.accountId + "/restrictions", "POST", {
                  reason: d.reason,
                  expires: new Date(d.expires).toISOString(),
                }),
              )
            }
          >
            <Field name="accountId" label="Account ID" />
            <Field
              name="expires"
              type="datetime-local"
              label="Restrict until"
            />
            <Field name="reason" label="Reason" />
          </Form>
        )}
        {allowed("admin.grant") && (
          <Form
            title="Provision administrator"
            submit={(d) => run(() => api("administrators", "POST", d))}
          >
            <Field name="accountId" label="Verified account ID" />
            <Field name="reason" label="Reason" />
          </Form>
        )}
        {allowed("permission.write") && (
          <Form
            title="Replace admin permissions"
            submit={(_, f) =>
              run(() =>
                api("accounts/" + f.get("accountId") + "/permissions", "PUT", {
                  permissions: f.getAll("permissions"),
                  reason: f.get("reason"),
                }),
              )
            }
          >
            <Field name="accountId" label="Administrator ID" />
            {me.permissions.map((p) => (
              <label key={p}>
                <input type="checkbox" name="permissions" value={p} /> {p}
              </label>
            ))}
            <Field name="reason" label="Reason" />
          </Form>
        )}
      </section>
    </>
  );
}
