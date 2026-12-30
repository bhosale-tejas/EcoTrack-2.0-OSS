import { useEffect, useState, type ReactNode } from "react";
import { Leaf, RefreshCw } from "lucide-react";
import { Link } from "react-router-dom";
import { checkGateway } from "./api";

export function Connection() {
  const [attempt, retry] = useState(0);
  const [status, set] = useState("Checking gateway");
  useEffect(() => {
    const controller = new AbortController();
    set("Checking gateway");
    checkGateway(
      AbortSignal.any([controller.signal, AbortSignal.timeout(6000)]),
    )
      .then(() => {
        if (!controller.signal.aborted) set("Gateway connected");
      })
      .catch(() => {
        if (!controller.signal.aborted) set("Gateway unavailable");
      });
    return () => controller.abort();
  }, [attempt]);
  return (
    <button
      className="flex items-center gap-2 rounded-full border border-stone-300 px-3 py-2 text-xs"
      onClick={() => retry(attempt + 1)}
      aria-label="Recheck gateway"
    >
      <span
        className={
          "size-2 rounded-full " +
          (status === "Gateway connected" ? "bg-emerald-600" : "bg-amber-500")
        }
      />
      <span role="status">{status}</span>
      <RefreshCw size={13} />
    </button>
  );
}
export function Layout({ children }: { children: ReactNode }) {
  return (
    <div className="max-w-6xl mx-auto px-5 sm:px-10">
      <header className="flex items-center justify-between py-6">
        <Link
          to="/"
          className="flex items-center gap-2 font-bold text-xl tracking-tight"
        >
          <Leaf fill="#c5ec79" /> EcoTrack
        </Link>
        <Connection />
      </header>
      <main>{children}</main>
      <footer className="mt-12 py-6 border-t border-stone-300 text-sm text-stone-600">
        EcoTrack 2.0 · Development environment · Use synthetic data only.
      </footer>
    </div>
  );
}
