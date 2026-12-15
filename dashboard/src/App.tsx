import { useEffect, useState } from "react";
import type { FormEvent } from "react";
import { onAuthStateChanged } from "firebase/auth";
import { Layout } from "./components/Layout";
import { LiveMap } from "./components/LiveMap";
import {
  SANDBOX_AUDIT_LOGS,
  SANDBOX_COMMANDS,
  SANDBOX_DEVICE,
  SANDBOX_EVIDENCE,
  SANDBOX_INCIDENTS,
  SANDBOX_LOCATIONS,
} from "./data/sandboxData";
import {
  auth,
  dispatchReplayProtectedCommand,
  fetchDeviceLocationHistory,
  isFirebaseWebConfigured,
  loginOwner,
  loginOwnerWithGoogle,
  logoutOwner,
  registerOwner,
  subscribeOwnerAuditLogs,
  subscribeOwnerCommands,
  subscribeOwnerDevices,
  subscribeOwnerEvidence,
  subscribeOwnerIncidents,
  updateOwnerPreferences,
} from "./services/firebase";
import { describeCommandStatus, sortDevicesByFreshness } from "./services/commandLifecycle";
import type {
  AuditLogEntry,
  CommandType,
  DeviceRecord,
  EvidenceRecord,
  LocationSample,
  PageKey,
  RemoteCommandRecord,
  SecurityIncident,
} from "./types/droidshield";

export function App() {
  const [page, setPage] = useState<PageKey>(isFirebaseWebConfigured ? "login" : "overview");
  const [ownerUid, setOwnerUid] = useState<string | null>(null);
  const [ownerEmail, setOwnerEmail] = useState<string | null>(null);
  const [sandboxMode, setSandboxMode] = useState<boolean>(!isFirebaseWebConfigured);

  const [devices, setDevices] = useState<DeviceRecord[]>(sandboxMode ? [SANDBOX_DEVICE] : []);
  const [selectedDeviceId, setSelectedDeviceId] = useState<string>(
    sandboxMode ? SANDBOX_DEVICE.deviceId : "",
  );
  const [locations, setLocations] = useState<LocationSample[]>(sandboxMode ? SANDBOX_LOCATIONS : []);
  const [incidents, setIncidents] = useState<SecurityIncident[]>(
    sandboxMode ? SANDBOX_INCIDENTS : [],
  );
  const [commands, setCommands] = useState<RemoteCommandRecord[]>(
    sandboxMode ? SANDBOX_COMMANDS : [],
  );
  const [evidence, setEvidence] = useState<EvidenceRecord[]>(sandboxMode ? SANDBOX_EVIDENCE : []);
  const [auditLogs, setAuditLogs] = useState<AuditLogEntry[]>(
    sandboxMode ? SANDBOX_AUDIT_LOGS : [],
  );

  const [authEmail, setAuthEmail] = useState("");
  const [authPassword, setAuthPassword] = useState("");
  const [authMessage, setAuthMessage] = useState<string | null>(null);
  const [commandStatusMsg, setCommandStatusMsg] = useState<string | null>(null);
  const [emailAlertsEnabled, setEmailAlertsEnabled] = useState(false);
  const [pushAlertsEnabled, setPushAlertsEnabled] = useState(true);

  useEffect(() => {
    if (!auth) return;
    return onAuthStateChanged(auth, (user) => {
      if (user) {
        setOwnerUid(user.uid);
        setOwnerEmail(user.email);
        setSandboxMode(false);
        setPage("overview");
      } else {
        setOwnerUid(null);
        setOwnerEmail(null);
      }
    });
  }, []);

  useEffect(() => {
    if (!ownerUid || sandboxMode) return;
    const unsubs = [
      subscribeOwnerDevices(ownerUid, (list) => {
        const fresh = sortDevicesByFreshness(list);
        setDevices(fresh);
        if (fresh.length > 0 && !fresh.some((d) => d.deviceId === selectedDeviceId)) {
          setSelectedDeviceId(fresh[0].deviceId);
        }
      }),
      subscribeOwnerIncidents(ownerUid, setIncidents),
      subscribeOwnerCommands(ownerUid, setCommands),
      subscribeOwnerEvidence(ownerUid, setEvidence),
      subscribeOwnerAuditLogs(ownerUid, setAuditLogs),
    ];
    return () => unsubs.forEach((u) => u());
  }, [ownerUid, sandboxMode, selectedDeviceId]);

  useEffect(() => {
    if (sandboxMode || !selectedDeviceId || !ownerUid) return;
    setLocations([]);
    fetchDeviceLocationHistory(selectedDeviceId)
      .then((history) => setLocations(history.filter((sample) => sample.deviceId === selectedDeviceId)))
      .catch(() => setLocations([]));
  }, [selectedDeviceId, ownerUid, sandboxMode]);

  const activeDevice = devices.find((d) => d.deviceId === selectedDeviceId) ?? devices[0];

  async function handleLogin(e: FormEvent) {
    e.preventDefault();
    setAuthMessage(null);
    try {
      await loginOwner(authEmail, authPassword);
    } catch (err) {
      setAuthMessage(err instanceof Error ? err.message : "Sign-in failed.");
    }
  }

  async function handleGoogleLogin() {
    setAuthMessage(null);
    try {
      await loginOwnerWithGoogle();
    } catch (err) {
      setAuthMessage(err instanceof Error ? err.message : "Google sign-in failed.");
    }
  }

  async function handleRegister() {
    setAuthMessage(null);
    try {
      await registerOwner(authEmail, authPassword);
    } catch (err) {
      setAuthMessage(err instanceof Error ? err.message : "Registration failed.");
    }
  }

  async function handleRemoteCommand(commandType: CommandType) {
    if (!activeDevice) return;
    if (sandboxMode) {
      const simulated: RemoteCommandRecord = {
        commandId: `sandbox-cmd-${Date.now()}`,
        deviceId: activeDevice.deviceId,
        commandType,
        status: "PENDING",
        nonce: crypto.randomUUID().replace(/-/g, ""),
        issuedAtEpochMs: Date.now(),
        expiresAtEpochMs: Date.now() + 300_000,
        resultMessage: "Sandbox preview only — connect Firebase to dispatch to physical phone.",
      };
      setCommands((prev) => [simulated, ...prev]);
      setCommandStatusMsg(`Sandbox recorded ${commandType} (not sent to real hardware).`);
      return;
    }
    if (!ownerUid) {
      setCommandStatusMsg("Owner authentication required before issuing remote commands.");
      setPage("login");
      return;
    }
    try {
      const created = await dispatchReplayProtectedCommand({
        ownerUid,
        deviceId: activeDevice.deviceId,
        commandType,
      });
      setCommandStatusMsg(`Issued ${commandType} (nonce ${created.nonce.slice(0, 8)}...)`);
    } catch (err) {
      setCommandStatusMsg(err instanceof Error ? err.message : "Failed to issue command.");
    }
  }

  return (
    <Layout
      activePage={page}
      onNavigate={setPage}
      ownerEmail={ownerEmail}
      sandboxMode={sandboxMode}
      onSignOut={() => logoutOwner()}
    >
      {page === "login" && (
        <div className="mx-auto max-w-md rounded-2xl border border-slate-800 bg-slate-900/70 p-6">
          <h2 className="text-xl font-bold text-white">Owner Authentication</h2>
          <p className="mt-1 text-sm text-slate-400">
            Remote tracking, evidence inspection, and commands require verified owner credentials.
          </p>
          <form onSubmit={handleLogin} className="mt-5 space-y-4">
            <input
              type="email"
              value={authEmail}
              onChange={(e) => setAuthEmail(e.target.value)}
              placeholder="owner@example.com"
              className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm"
              required
            />
            <input
              type="password"
              value={authPassword}
              onChange={(e) => setAuthPassword(e.target.value)}
              placeholder="Password"
              className="w-full rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-sm"
              required
            />
            {authMessage && <p className="text-xs text-rose-400">{authMessage}</p>}
            <div className="flex gap-3">
              <button
                type="submit"
                disabled={!isFirebaseWebConfigured}
                className="flex-1 rounded-lg bg-cyan-500 px-4 py-2 text-sm font-semibold text-slate-950 hover:bg-cyan-400 disabled:opacity-40"
              >
                Sign In
              </button>
              <button
                type="button"
                onClick={handleRegister}
                disabled={!isFirebaseWebConfigured}
                className="flex-1 rounded-lg border border-slate-700 px-4 py-2 text-sm font-semibold text-slate-200 hover:bg-slate-800 disabled:opacity-40"
              >
                Register
              </button>
            </div>
            <button
              type="button"
              onClick={handleGoogleLogin}
              disabled={!isFirebaseWebConfigured}
              className="w-full rounded-lg border border-cyan-500/40 bg-cyan-500/10 px-4 py-2 text-sm font-semibold text-cyan-200 hover:bg-cyan-500/20 disabled:opacity-40"
            >
              Continue with Google (Gmail)
            </button>
          </form>
          {!isFirebaseWebConfigured && (
            <button
              onClick={() => {
                setSandboxMode(true);
                setDevices([SANDBOX_DEVICE]);
                setSelectedDeviceId(SANDBOX_DEVICE.deviceId);
                setLocations(SANDBOX_LOCATIONS);
                setIncidents(SANDBOX_INCIDENTS);
                setCommands(SANDBOX_COMMANDS);
                setAuditLogs(SANDBOX_AUDIT_LOGS);
                setPage("overview");
              }}
              className="mt-4 w-full rounded-lg border border-amber-500/40 bg-amber-500/10 px-4 py-2 text-xs font-medium text-amber-200"
            >
              Open Sandbox Preview (Firebase .env not configured)
            </button>
          )}
        </div>
      )}

      {page === "overview" && (
        <div className="space-y-6">
          <header className="flex flex-wrap items-center justify-between gap-4">
            <div>
              <h2 className="text-2xl font-bold text-white">Security Overview</h2>
              <p className="text-sm text-slate-400">
                Real-time device posture, telemetry, and incident triage
              </p>
            </div>
            {activeDevice && (
              <span
                className={`rounded-full px-3 py-1 text-xs font-semibold ${
                  activeDevice.stolenMode
                    ? "bg-rose-500/20 text-rose-300 ring-1 ring-rose-500/40"
                    : activeDevice.armed
                      ? "bg-emerald-500/20 text-emerald-300 ring-1 ring-emerald-500/40"
                      : "bg-amber-500/20 text-amber-300 ring-1 ring-amber-500/40"
                }`}
              >
                {activeDevice.stolenMode
                  ? "STOLEN RECOVERY MODE"
                  : activeDevice.armed
                    ? "ARMED & PROTECTED"
                    : "DISARMED"}
              </span>
            )}
          </header>

          <div className="grid gap-4 md:grid-cols-4">
            <StatCard label="Registered Devices" value={String(devices.length)} />
            <StatCard label="Security Incidents" value={String(incidents.length)} />
            <StatCard
              label="Failed Unlocks"
              value={String(activeDevice?.failedUnlockCount ?? 0)}
            />
            <StatCard
              label="Device Admin"
              value={activeDevice?.deviceAdminEnabled ? "ACTIVE" : "INACTIVE"}
            />
          </div>

          <div className="grid gap-6 lg:grid-cols-2">
            <div className="rounded-xl border border-slate-800 bg-slate-900/60 p-4">
              <h3 className="mb-3 text-sm font-semibold text-cyan-300">Last-Known Location</h3>
              <LiveMap latest={activeDevice?.lastKnownLocation ?? locations[0]} history={locations} />
            </div>
            <div className="rounded-xl border border-slate-800 bg-slate-900/60 p-4">
              <h3 className="mb-3 text-sm font-semibold text-cyan-300">Recent Incidents</h3>
              <div className="space-y-3">
                {incidents.slice(0, 6).map((inc) => (
                  <div
                    key={inc.incidentId}
                    className="rounded-lg border border-slate-800 bg-slate-950/70 p-3"
                  >
                    <div className="flex items-center justify-between">
                      <span className="text-sm font-semibold text-white">{inc.type}</span>
                      <span className="text-xs font-mono text-amber-300">{inc.severity}</span>
                    </div>
                    <p className="mt-1 text-xs text-slate-400">{inc.summary}</p>
                    <p className="mt-1 text-[11px] text-slate-500">
                      {new Date(inc.occurredAtEpochMs).toLocaleString()}
                    </p>
                  </div>
                ))}
                {incidents.length === 0 && (
                  <p className="text-sm text-slate-500">No security incidents recorded.</p>
                )}
              </div>
            </div>
          </div>
        </div>
      )}

      {page === "devices" && (
        <div className="space-y-4">
          <h2 className="text-2xl font-bold text-white">Registered Devices</h2>
          {devices.map((dev) => (
            <div
              key={dev.deviceId}
              className="rounded-xl border border-slate-800 bg-slate-900/60 p-5"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <h3 className="text-lg font-bold text-white">{dev.deviceName}</h3>
                  <p className="text-xs text-slate-400">
                    {dev.manufacturer} {dev.model} • {dev.osVersion} • {dev.funtouchVersion}
                  </p>
                </div>
                <button
                  onClick={() => setSelectedDeviceId(dev.deviceId)}
                  className="rounded-lg border border-cyan-500/40 bg-cyan-500/10 px-3 py-1.5 text-xs font-medium text-cyan-300"
                >
                  {selectedDeviceId === dev.deviceId ? "Selected Target" : "Select Device"}
                </button>
              </div>
              <div className="mt-4 grid gap-2 sm:grid-cols-2 lg:grid-cols-3">
                {Object.entries(dev.capabilities ?? {}).map(([cap, status]) => (
                  <div
                    key={cap}
                    className="flex items-center justify-between rounded-lg bg-slate-950/80 px-3 py-2 text-xs"
                  >
                    <span className="font-mono text-slate-300">{cap}</span>
                    <span
                      className={
                        status === "SUPPORTED"
                          ? "text-emerald-400"
                          : status === "REQUIRES_SETUP"
                            ? "text-amber-400"
                            : "text-rose-400"
                      }
                    >
                      {status}
                    </span>
                  </div>
                ))}
              </div>
            </div>
          ))}
          {devices.length === 0 && (
            <p className="text-sm text-slate-400">No registered devices found for this account.</p>
          )}
        </div>
      )}

      {page === "location" && (
        <div className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-2xl font-bold text-white">Live Tracker & Location</h2>
              <p className="text-xs text-slate-400">
                Tracker Mode polls GPS/Fused coordinates every 15s and streams authorized captures.
              </p>
            </div>
            <div className="flex flex-wrap gap-2">
              <button
                onClick={() => handleRemoteCommand(activeDevice?.stolenMode ? "CLEAR_STOLEN" : "MARK_STOLEN")}
                className={`rounded-lg px-3 py-2 text-xs font-semibold ${
                  activeDevice?.stolenMode
                    ? "bg-amber-500 text-slate-950"
                    : "bg-rose-500 text-white hover:bg-rose-400"
                }`}
              >
                {activeDevice?.stolenMode ? "Stop Tracker" : "Start Live Tracker"}
              </button>
              <button
                onClick={() => handleRemoteCommand("CAPTURE_EVIDENCE")}
                className="rounded-lg border border-cyan-500/40 bg-cyan-500/10 px-3 py-2 text-xs font-semibold text-cyan-200"
              >
                Capture Photo
              </button>
              <button
                onClick={() => handleRemoteCommand("ALARM_START")}
                className="rounded-lg border border-rose-500/40 bg-rose-500/10 px-3 py-2 text-xs font-semibold text-rose-200"
              >
                Alarm
              </button>
              <button
                onClick={() => handleRemoteCommand("SYNC_LOCATION")}
                className="rounded-lg bg-cyan-500 px-3 py-2 text-xs font-semibold text-slate-950 hover:bg-cyan-400"
              >
                Refresh Location
              </button>
            </div>
          </div>
          {commandStatusMsg && (
            <div className="rounded-lg border border-cyan-500/30 bg-cyan-500/10 p-3 text-xs text-cyan-200">
              {commandStatusMsg}
            </div>
          )}
          <LiveMap latest={activeDevice?.lastKnownLocation ?? locations[0]} history={locations} />
          <div className="space-y-2">
            {locations.map((loc) => (
              <div
                key={loc.locationId}
                className="flex flex-wrap items-center justify-between rounded-lg border border-slate-800 bg-slate-900/60 px-4 py-3 text-xs"
              >
                <span className="font-mono text-slate-200">
                  {loc.latitude.toFixed(6)}, {loc.longitude.toFixed(6)}
                </span>
                <span className="text-slate-400">
                  {loc.provider} • ±{Math.round(loc.accuracyMeters)}m •{" "}
                  {new Date(loc.recordedAtEpochMs).toLocaleString()}
                </span>
              </div>
            ))}
          </div>
        </div>
      )}

      {page === "incidents" && (
        <div className="space-y-4">
          <h2 className="text-2xl font-bold text-white">Incident History</h2>
          {incidents.map((inc) => (
            <div
              key={inc.incidentId}
              className="rounded-xl border border-slate-800 bg-slate-900/60 p-4"
            >
              <div className="flex items-center justify-between">
                <span className="font-semibold text-white">{inc.type}</span>
                <span className="rounded bg-slate-800 px-2 py-0.5 font-mono text-xs text-amber-300">
                  {inc.severity}
                </span>
              </div>
              <p className="mt-1 text-sm text-slate-300">{inc.summary}</p>
              <p className="mt-2 text-xs text-slate-500">
                {new Date(inc.occurredAtEpochMs).toLocaleString()} • Device: {inc.deviceId}
              </p>
            </div>
          ))}
        </div>
      )}

      {page === "events" && (
        <div className="space-y-4">
          <h2 className="text-2xl font-bold text-white">Security Events & Immutable Audit Logs</h2>
          <div className="space-y-2">
            {auditLogs.map((log) => (
              <div
                key={log.id}
                className="flex flex-wrap items-center justify-between rounded-lg border border-slate-800 bg-slate-900/60 px-4 py-3 text-xs"
              >
                <div>
                  <span className="font-mono font-semibold text-cyan-300">{log.action}</span>
                  <span className="ml-3 text-slate-300">{log.detail}</span>
                </div>
                <span className="text-slate-500">
                  {new Date(log.timestampEpochMs).toLocaleString()}
                </span>
              </div>
            ))}
          </div>
        </div>
      )}

      {page === "evidence" && (
        <div className="space-y-4">
          <h2 className="text-2xl font-bold text-white">Authorized Evidence Management</h2>
          <p className="text-sm text-slate-400">
            Evidence items are encrypted in transit and access-controlled by owner UID in Firebase
            Storage.
          </p>
          <div className="grid gap-4 md:grid-cols-2">
            {evidence.map((ev) => (
              <div
                key={ev.evidenceId}
                className="rounded-xl border border-slate-800 bg-slate-900/60 p-4"
              >
                <div className="text-sm font-semibold text-white">{ev.evidenceId}</div>
                <p className="mt-1 text-xs text-slate-400">{ev.authorizationNote}</p>
                <p className="mt-1 text-xs text-slate-500">
                  {new Date(ev.capturedAtEpochMs).toLocaleString()}
                </p>
                {ev.downloadUrl && (
                  <img
                    src={ev.downloadUrl}
                    alt="Authorized security evidence"
                    className="mt-3 max-h-60 w-full rounded-lg object-cover"
                  />
                )}
              </div>
            ))}
            {evidence.length === 0 && (
              <p className="text-sm text-slate-500">No cloud evidence items uploaded yet.</p>
            )}
          </div>
        </div>
      )}

      {page === "controls" && (
        <div className="space-y-6">
          <div>
            <h2 className="text-2xl font-bold text-white">Remote Device Controls</h2>
            <p className="text-sm text-slate-400">
              Every command generates a unique single-use nonce and expiration timestamp.
            </p>
          </div>
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            <ControlButton label="Trigger Remote Alarm" danger onClick={() => handleRemoteCommand("ALARM_START")} />
            <ControlButton label="Silence Alarm" onClick={() => handleRemoteCommand("ALARM_STOP")} />
            <ControlButton label="Lock Device Now" onClick={() => handleRemoteCommand("LOCK_DEVICE")} />
            <ControlButton label="Start Live Tracker (Stolen)" danger onClick={() => handleRemoteCommand("MARK_STOLEN")} />
            <ControlButton label="Capture Authorized Photo" onClick={() => handleRemoteCommand("CAPTURE_EVIDENCE")} />
            <ControlButton label="Clear Stolen Mode" onClick={() => handleRemoteCommand("CLEAR_STOLEN")} />
            <ControlButton label="Force Location Sync" onClick={() => handleRemoteCommand("SYNC_LOCATION")} />
          </div>
          {commandStatusMsg && (
            <div className="rounded-lg border border-cyan-500/30 bg-cyan-500/10 p-3 text-xs text-cyan-200">
              {commandStatusMsg}
            </div>
          )}
          <div className="space-y-2">
            <h3 className="text-sm font-semibold text-slate-300">Command Execution History</h3>
            {commands.map((cmd) => (
              <div
                key={cmd.commandId}
                className="flex flex-wrap items-center justify-between rounded-lg border border-slate-800 bg-slate-900/60 px-4 py-3 text-xs"
              >
                <div>
                  <span className="font-semibold text-white">{cmd.commandType}</span>
                  <span className="ml-3 font-mono text-slate-500">nonce:{cmd.nonce.slice(0, 10)}</span>
                </div>
                <div className="flex items-center gap-3">
                  <span className="text-slate-400">{cmd.resultMessage ?? ""}</span>
                  {(() => {
                    const view = describeCommandStatus(cmd);
                    const toneClass =
                      view.tone === "success"
                        ? "text-emerald-300"
                        : view.tone === "danger"
                          ? "text-rose-300"
                          : view.tone === "warning"
                            ? "text-amber-300"
                            : "text-cyan-300";
                    return (
                      <span className={`rounded bg-slate-800 px-2 py-0.5 font-mono ${toneClass}`}>{view.label}</span>
                    );
                  })()}
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {page === "settings" && (
        <div className="max-w-xl space-y-4 rounded-xl border border-slate-800 bg-slate-900/60 p-6">
          <h2 className="text-xl font-bold text-white">Account & Notification Settings</h2>
          <p className="text-xs text-slate-400">
            Alerts are dispatched exclusively to your verified owner account.
          </p>
          <label className="flex items-center justify-between text-sm">
            <span>Push Notifications (FCM)</span>
            <input
              type="checkbox"
              checked={pushAlertsEnabled}
              onChange={(e) => setPushAlertsEnabled(e.target.checked)}
            />
          </label>
          <label className="flex items-center justify-between text-sm">
            <span>Verified Owner Email Alerts</span>
            <input
              type="checkbox"
              checked={emailAlertsEnabled}
              onChange={(e) => setEmailAlertsEnabled(e.target.checked)}
            />
          </label>
          <button
            onClick={async () => {
              if (!ownerUid || !ownerEmail) return;
              await updateOwnerPreferences({
                uid: ownerUid,
                email: ownerEmail,
                alertEmail: ownerEmail,
                emailAlertsEnabled,
                pushAlertsEnabled,
              });
            }}
            disabled={!ownerUid}
            className="rounded-lg bg-cyan-500 px-4 py-2 text-xs font-semibold text-slate-950 disabled:opacity-40"
          >
            Save Notification Settings
          </button>
        </div>
      )}
    </Layout>
  );
}

function StatCard({ label, value }: { label: string; value: string }) {
  return (
    <div className="rounded-xl border border-slate-800 bg-slate-900/60 p-4">
      <div className="text-xs text-slate-400">{label}</div>
      <div className="mt-1 text-2xl font-bold text-white">{value}</div>
    </div>
  );
}

function ControlButton({
  label,
  danger,
  onClick,
}: {
  label: string;
  danger?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      onClick={onClick}
      className={`rounded-xl border px-4 py-3 text-left text-sm font-semibold transition ${
        danger
          ? "border-rose-500/40 bg-rose-500/10 text-rose-200 hover:bg-rose-500/20"
          : "border-slate-700 bg-slate-900 text-slate-100 hover:border-cyan-500/50 hover:bg-slate-800"
      }`}
    >
      {label}
    </button>
  );
}
