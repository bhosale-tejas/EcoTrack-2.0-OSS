import { Workspace, PublicForm, login } from "../identity/Identity";
import { ArrowUpRight, House, HardHat, Store, ShieldCheck } from "lucide-react";
import { Link, Route, Routes } from "react-router-dom";
import { Layout } from "../../shared/Layout";
const portals = [
  {
    id: "citizen",
    label: "Citizen",
    icon: House,
    description: "Report civic issues and track sustainable choices.",
    color: "#def2bd",
  },
  {
    id: "worker",
    label: "Worker",
    icon: HardHat,
    description: "Review assigned tasks and document resolutions.",
    color: "#ffe3ae",
  },
  {
    id: "seller",
    label: "Seller",
    icon: Store,
    description: "Manage marketplace listings and seller orders.",
    color: "#cde8eb",
  },
  {
    id: "admin",
    label: "Administrator",
    icon: ShieldCheck,
    description: "Review operations and explore service reports.",
    color: "#e7dcf5",
  },
];
function Home() {
  return (
    <>
      <section className="hero relative overflow-hidden rounded-3xl bg-[#123f36] text-white p-8 sm:p-14">
        <svg
          className="absolute bottom-0 right-0 h-full w-auto opacity-40 md:opacity-100"
          viewBox="0 0 500 300"
          aria-hidden="true"
        >
          <circle cx="335" cy="125" r="85" fill="#ffda86" />
          <path d="M0 300Q250 80 500 160V300" fill="#77b79b" />
          <path d="M130 300Q250 180 500 115V300" fill="#c3e980" />
          <path d="M0 300Q230 150 500 270V300" fill="#32856b" />
          {[180, 225, 403, 445].map((x, i) => (
            <g
              transform={"translate(" + x + " " + (i < 2 ? 204 : 169) + ")"}
              key={x}
            >
              <path d="M-22 0L0 -90L22 0Z" fill="#1b594b" />
              <path d="M0 15V-42" stroke="#123f36" strokeWidth="4" />
            </g>
          ))}
          <path
            d="M245 300Q455 218 295 195Q260 186 390 158Q300 186 335 192Q500 220 390 300"
            fill="#f5efd5"
          />
        </svg>
        <div className="relative">
          <p className="text-xs tracking-[.18em] font-semibold text-lime-200 uppercase">
            Local development
          </p>
          <h1 className="text-4xl sm:text-6xl font-semibold tracking-tight my-5">
            Explore EcoTrack
          </h1>
          <p className="max-w-sm text-lg">
            Sign in to access your authorized workspaces.
          </p>
        </div>
      </section>
      <nav className="flex items-center gap-5 flex-wrap my-6">
        <a className="action" href={login}>
          Sign in
        </a>
        <Link to="/register">Create account</Link>
        <Link to="/verify">Verify email</Link>
        <Link to="/forgot">Forgot password</Link>
        <Link to="/invite">Worker invitation</Link>
        <Link to="/profile">My profile</Link>
      </nav>
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4 mt-7">
        {portals.map(({ id, label, icon: Icon, description, color }) => (
          <Link
            className="bg-white border border-stone-200 rounded-2xl p-6 hover:border-green-700 transition"
            to={"/" + id}
            key={id}
          >
            <div className="flex justify-between items-center">
              <span
                style={{ backgroundColor: color }}
                className="p-3 rounded-xl"
              >
                <Icon />
              </span>
              <ArrowUpRight size={20} />
            </div>
            <h2 className="mt-7 mb-2 font-semibold text-xl">{label}</h2>
            <p className="text-stone-600 text-sm leading-6">{description}</p>
          </Link>
        ))}
      </div>
    </>
  );
}
export function App() {
  return (
    <Layout>
      <Routes>
        <Route path="/" element={<Home />} />
        {(["register", "verify", "forgot", "reset", "invite"] as const).map(
          (page) => (
            <Route
              key={page}
              path={"/" + page}
              element={<PublicForm page={page} />}
            />
          ),
        )}
        {["profile", ...portals.map((p) => p.id)].map((path) => (
          <Route key={path} path={"/" + path} element={<Workspace />} />
        ))}
        <Route
          path="*"
          element={<Link to="/">Page unavailable. Return to all portals</Link>}
        />
      </Routes>
    </Layout>
  );
}
