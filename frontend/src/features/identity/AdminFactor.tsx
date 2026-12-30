import { useEffect, useState } from "react";
import { api } from "./client";

type Result = {
  status: "PENDING" | "ADMIN" | "RELOGIN";
  secret?: string;
  recoveryCodes?: string[];
};
export function AdminFactor({
  done,
  close,
}: {
  done: () => void;
  close: () => void;
}) {
  const [mode, choose] = useState("verify"),
    [result, set] = useState<Result>(),
    [message, warn] = useState(""),
    [busy, wait] = useState(false);
  useEffect(() => {
    if (!result) return;
    const timer = setTimeout(() => {
      set(undefined);
      warn("Sensitive details cleared.");
    }, 120000);
    return () => clearTimeout(timer);
  }, [result]);
  if (result?.status === "ADMIN")
    return (
      <section aria-label="Recovery codes">
        <p>
          Save these single-use recovery codes now. They disappear in two
          minutes.
        </p>
        <ul>
          {result.recoveryCodes?.map((code) => (
            <li className="break-all font-mono" key={code}>
              {code}
            </li>
          ))}
        </ul>
        <button type="button" onClick={done}>
          Continue to administration
        </button>
      </section>
    );
  if (result?.status === "RELOGIN")
    return (
      <a href="/oauth2/authorization/eco">
        Sessions revoked. Sign in and enroll again.
      </a>
    );
  return (
    <section
      className="grid gap-3 mt-4"
      aria-label="Administrator verification"
    >
      <p>Administrator verification</p>
      <div className="flex gap-3 flex-wrap">
        {["verify", "enroll", "recover"].map((action) => (
          <button
            key={action}
            type="button"
            disabled={busy}
            aria-pressed={mode === action}
            className="underline"
            onClick={() => {
              set(undefined);
              warn("");
              choose(action);
            }}
          >
            {action === "enroll"
              ? "Set up authenticator"
              : action === "recover"
                ? "Recover access"
                : "Verify code"}
          </button>
        ))}
      </div>
      {result?.secret && (
        <p>
          Add this key to your authenticator using time-based six-digit codes.{" "}
          <code className="break-all">{result.secret}</code>
        </p>
      )}
      <form
        key={mode}
        className="grid gap-2"
        onSubmit={async (e) => {
          e.preventDefault();
          if (busy) return;
          const fields = new FormData(e.currentTarget);
          e.currentTarget.reset();
          wait(true);
          warn("");
          try {
            const reply = await api<Result>("session/admin-factor", "POST", {
              action: mode,
              ...Object.fromEntries(fields),
            });
            if (reply.status === "ADMIN" && !reply.recoveryCodes?.length) {
              done();
              return;
            }
            set(reply);
            choose("verify");
          } catch {
            warn(
              "Verification failed. Check your details or wait before retrying.",
            );
          } finally {
            wait(false);
          }
        }}
      >
        {mode !== "verify" && (
          <label>
            Current password
            <input
              className="text-black bg-white"
              autoComplete="current-password"
              type="password"
              name="password"
              maxLength={1024}
              required
            />
          </label>
        )}
        {mode !== "enroll" && (
          <label>
            {mode === "verify" ? "Authenticator code" : "Recovery code"}
            <input
              className="text-black bg-white"
              name="code"
              type="password"
              autoComplete="one-time-code"
              pattern={mode === "verify" ? "[0-9]{6}" : "[a-f0-9]{32}"}
              required
            />
          </label>
        )}
        {message && <p role="alert">{message}</p>}
        <button disabled={busy} className="action">
          {mode === "recover" ? "Revoke sessions and reset factor" : "Continue"}
        </button>
        <button type="button" disabled={busy} onClick={close}>
          Cancel
        </button>
      </form>
    </section>
  );
}
