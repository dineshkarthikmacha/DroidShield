import type { ReactNode } from "react";
import {
  Activity,
  AlertTriangle,
  Camera,
  LogIn,
  LogOut,
  MapPin,
  Radio,
  Settings,
  Shield,
  Smartphone,
} from "lucide-react";
import type { PageKey } from "../types/droidshield";

interface LayoutProps {
  activePage: PageKey;
  onNavigate: (page: PageKey) => void;
  ownerEmail: string | null;
  sandboxMode: boolean;
  onSignOut: () => void;
  children: ReactNode;
}

const NAV_ITEMS: Array<{ key: PageKey; label: string; icon: typeof Shield }> = [
  { key: "overview", label: "Overview", icon: Shield },
  { key: "devices", label: "Registered Devices", icon: Smartphone },
  { key: "location", label: "Live Location", icon: MapPin },
  { key: "incidents", label: "Incident History", icon: AlertTriangle },
  { key: "events", label: "Security Events", icon: Activity },
  { key: "evidence", label: "Evidence Management", icon: Camera },
  { key: "controls", label: "Remote Controls", icon: Radio },
  { key: "settings", label: "Account Settings", icon: Settings },
  { key: "login", label: "Login", icon: LogIn },
];

export function Layout({
  activePage,
  onNavigate,
  ownerEmail,
  sandboxMode,
  onSignOut,
  children,
}: LayoutProps) {
  return (
    <div className="flex min-h-screen bg-slate-950 text-slate-100">
      <aside className="flex w-64 flex-col border-r border-slate-800/80 bg-slate-900/60 p-4">
        <div className="mb-6 flex items-center gap-3 px-2">
          <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-cyan-500/15 text-cyan-400 ring-1 ring-cyan-500/30">
            <Shield className="h-5 w-5" />
          </div>
          <div>
            <h1 className="text-base font-bold tracking-tight text-white">DroidShield</h1>
            <p className="text-[11px] font-medium uppercase tracking-wider text-cyan-400">
              Mobile SOC Console
            </p>
          </div>
        </div>

        <nav className="flex-1 space-y-1">
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            const active = activePage === item.key;
            return (
              <button
                key={item.key}
                onClick={() => onNavigate(item.key)}
                className={`flex w-full items-center gap-3 rounded-lg px-3 py-2.5 text-left text-sm font-medium transition ${
                  active
                    ? "bg-cyan-500/15 text-cyan-300 ring-1 ring-cyan-500/30"
                    : "text-slate-400 hover:bg-slate-800/70 hover:text-slate-100"
                }`}
              >
                <Icon className="h-4 w-4 shrink-0" />
                <span>{item.label}</span>
              </button>
            );
          })}
        </nav>

        <div className="mt-4 border-t border-slate-800 pt-4 text-xs">
          <div className="mb-2 rounded-lg bg-slate-950/80 p-2.5">
            <div className="text-slate-400">Session</div>
            <div className="truncate font-mono text-slate-200">
              {ownerEmail ?? (sandboxMode ? "Sandbox Preview" : "Not signed in")}
            </div>
          </div>
          {ownerEmail && (
            <button
              onClick={onSignOut}
              className="flex w-full items-center justify-center gap-2 rounded-lg border border-slate-700 px-3 py-2 text-slate-300 hover:bg-slate-800"
            >
              <LogOut className="h-3.5 w-3.5" />
              Sign Out
            </button>
          )}
        </div>
      </aside>

      <main className="flex-1 overflow-y-auto">
        {sandboxMode && (
          <div className="border-b border-amber-500/30 bg-amber-500/10 px-6 py-2 text-xs text-amber-200">
            <strong>Sandbox Preview Mode:</strong> Supabase environment variables
            (VITE_SUPABASE_URL, VITE_SUPABASE_PUBLISHABLE_KEY) are not configured in{" "}
            <code className="rounded bg-slate-900 px-1">dashboard/.env</code>. Displaying sample
            iQOO Neo 6 telemetry; live device commands require Supabase Auth and the Edge Functions.
          </div>
        )}
        <div className="mx-auto max-w-6xl p-6">{children}</div>
      </main>
    </div>
  );
}
