import { useEffect, useState } from "react";
import type { FormEvent } from "react";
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
  dispatchRemoteCommand,
  isSupabaseConfigured,
  loginOwner,
  loginOwnerWithGoogle,
  logoutOwner,
  onOwnerChange,
  registerOwner,
  resendOwnerConfirmation,
  subscribeOwnerCommands,
  subscribeOwnerDevices,
  subscribeOwnerEvidence,
  subscribeOwnerIncidents,
  subscribeOwnerSecurityEvents,
  updateOwnerPreferences,
} from "./services/supabase";
import {
  describeCommandStatus,
  findPossibleDuplicateDeviceIds,
  getCommandUnavailableReason,
  isDeviceOnline,
  sortDevicesByFreshness,
} from "./services/commandLifecycle";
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
  const [page, setPage] = useState<PageKey>(isSupabaseConfigured ? "login" : "overview");
  const [ownerUid, setOwnerUid] = useState<string | null>(null);
  const [ownerEmail, setOwnerEmail] = useState<string | null>(null);
  const [sandboxMode, setSandboxMode] = useState<boolean>(!isSupabaseConfigured);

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
  const [authMessage, setAuthMessage] = useState<{ text: string; tone: "error" | "success" } | null>(null);
  const [confirmationNeeded, setConfirmationNeeded] = useState(false);
  const [commandStatusMsg, setCommandStatusMsg] = useState<string | null>(null);
  const [busyCommand, setBusyCommand] = useState<CommandType | null>(null);
  const [powerOffConfirmOpen, setPowerOffConfirmOpen] = useState(false);
  const [syncError, setSyncError] = useState<string | null>(null);
  const [emailAlertsEnabled, setEmailAlertsEnabled] = useState(false);
  const [pushAlertsEnabled, setPushAlertsEnabled] = useState(true);

  useEffect(() => {
    return onOwnerChange((owner) => {
      if (owner) {
        setOwnerUid(owner.uid);
        setOwnerEmail(owner.email);
        setEmailAlertsEnabled(owner.preferences.emailAlertsEnabled);
        setPushAlertsEnabled(owner.preferences.pushAlertsEnabled);
        setSandboxMode(false);
        setPage((current) => (current === "login" ? "overview" : current));
      } else {
        setOwnerUid(null);
        setOwnerEmail(null);
        if (isSupabaseConfigured) {
          // Never keep another account's data on screen after sign-out.
          setDevices([]);
          setIncidents([]);
          setCommands([]);
          setEvidence([]);
          setAuditLogs([]);
          setLocations([]);
          setSelectedDeviceId("");
          setPage("login");
        }
      }
    });
  }, []);

  useEffect(() => {
    if (!ownerUid || sandboxMode) return;
    setSyncError(null);
    const onError = (m: string) => setSyncError(m);
    const unsubs = [
      subscribeOwnerDevices(
        ownerUid,
        (list) => {
          const fresh = sortDevicesByFreshness(list);
          setDevices(fresh);
          setSelectedDeviceId((current) =>
            fresh.length > 0 && !fresh.some((d) => d.deviceId === current) ? fresh[0].deviceId : current,
          );
        },
        onError,
      ),
      subscribeOwnerIncidents(ownerUid, setIncidents, onError),
      subscribeOwnerCommands(ownerUid, setCommands, onError),
      subscribeOwnerEvidence(ownerUid, setEvidence, onError),
      subscribeOwnerSecurityEvents(ownerUid, setAuditLogs, onError),
    ];
    return () => unsubs.forEach((u) => u());
  }, [ownerUid, sandboxMode]);

  const activeDevice = devices.find((d) => d.deviceId === selectedDeviceId) ?? devices[0];
  const possibleDuplicates = findPossibleDuplicateDeviceIds(devices);
  const commandUnavailableReason = sandboxMode ? undefined : getCommandUnavailableReason(activeDevice);
  const commandControlsDisabled = busyCommand !== null || (!sandboxMode && Boolean(commandUnavailableReason));

  // The backend stores only the latest fix per device, so the track below is built from the
  // real fixes received live during this session. Nothing is fabricated or back-filled.
  const activeFix = activeDevice?.lastKnownLocation;
  useEffect(() => {
    if (sandboxMode) return;
    setLocations([]);
  }, [activeDevice?.deviceId, sandboxMode]);
  useEffect(() => {
    if (sandboxMode || !activeFix) return;
    setLocations((prev) =>
      prev.some((p) => p.locationId === activeFix.locationId) ? prev : [activeFix, ...prev].slice(0, 100),
    );
  }, [activeFix?.locationId, sandboxMode]);

  async function handleLogin(e: FormEvent) {
    e.preventDefault();
    setAuthMessage(null);
    setConfirmationNeeded(false);
    try {
      await loginOwner(authEmail, authPassword);
    } catch (err) {
      const message = err instanceof Error ? err.message : "Sign-in failed.";
      if (message.toLowerCase().includes("email not confirmed")) {
        setConfirmationNeeded(true);
        setAuthMessage({
          text: "Confirm your email using the link in your inbox. You can resend the confirmation below.",
          tone: "error",
        });
      } else {
        setAuthMessage({ text: message, tone: "error" });
      }
    }
  }

  async function handleResendConfirmation() {
    if (!authEmail.trim()) {
      setAuthMessage({ text: "Enter your email address first.", tone: "error" });
      return;
    }
    setAuthMessage(null);
    try {
      await resendOwnerConfirmation(authEmail);
      setAuthMessage({
        text: "Confirmation email sent. Check your inbox and spam folder, then follow the link before signing in.",
        tone: "success",
      });
    } catch (err) {
      setAuthMessage({
        text: err instanceof Error ? err.message : "Could not resend the confirmation email.",
        tone: "error",
      });
    }
  }

  async function handleGoogleLogin() {
    setAuthMessage(null);
    setConfirmationNeeded(false);
    try {
      await loginOwnerWithGoogle();
    } catch (err) {
      setAuthMessage({ text: err instanceof Error ? err.message : "Google sign-in failed.", tone: "error" });
    }
  }

  async function handleRegister() {
    setAuthMessage(null);
    setConfirmationNeeded(false);
    try {
      const signedIn = await registerOwner(authEmail, authPassword);
      if (!signedIn) {
        setConfirmationNeeded(true);
        setAuthMessage({
          text: "Account created. Confirm your email using the link we sent, then sign in.",
          tone: "success",
        });
      }
    } catch (err) {
      setAuthMessage({ text: err instanceof Error ? err.message : "Registration failed.", tone: "error" });
    }
  }

  async function handleRemoteCommand(commandType: CommandType) {
    if (busyCommand) return;
    if (sandboxMode) {
      if (!activeDevice) return;
      const simulated: RemoteCommandRecord = {
        commandId: `sandbox-cmd-${Date.now()}`,
        deviceId: activeDevice.deviceId,
        commandType,
        status: "PENDING",
        nonce: crypto.randomUUID().replace(/-/g, ""),
        issuedAtEpochMs: Date.now(),
        expiresAtEpochMs: Date.now() + 300_000,
        resultMessage: "Sandbox preview only - connect Supabase to dispatch to a physical phone.",
      };
      setCommands((prev) => [simulated, ...prev]);
      setCommandStatusMsg(`Sandbox recorded ${commandType} (not sent to real hardware).`);
      return;
    }
    if (commandUnavailableReason) {
      setCommandStatusMsg(commandUnavailableReason);
      return;
    }
    if (!ownerUid) {
      setCommandStatusMsg("Owner authentication required before issuing remote commands.");
      setPage("login");
      return;
    }
    setBusyCommand(commandType);
    setCommandStatusMsg(`Sending ${commandType}...`);
    try {
      const issued = await dispatchRemoteCommand({ deviceId: activeDevice.deviceId, commandType });
      // Queued is not success: the history below turns green only after the phone reports a verified result.
      setCommandStatusMsg(
        `Queued ${issued.type} (nonce ${issued.nonce.slice(0, 8)}...). Waiting for the phone to accept and report - see Command Execution History.`,
      );
    } catch (err) {
      setCommandStatusMsg(`Not sent: ${err instanceof Error ? err.message : "Failed to issue command."}`);
    } finally {
      setBusyCommand(null);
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
              onChange={(e) => {
                setAuthEmail(e.target.value);
                setAuthMessage(null);
              }}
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
            {authMessage && (
              <p className={`text-xs ${authMessage.tone === "success" ? "text-emerald-400" : "text-rose-400"}`}>
                {authMessage.text}
              </p>
            )}
            {confirmationNeeded && (
              <button
                type="button"
                onClick={handleResendConfirmation}
                disabled={!isSupabaseConfigured}
                className="w-full rounded-lg border border-amber-500/40 bg-amber-500/10 px-4 py-2 text-xs font-medium text-amber-200 hover:bg-amber-500/20 disabled:opacity-40"
              >
                Resend confirmation email
              </button>
            )}
            <div className="flex gap-3">
              <button
                type="submit"
                disabled={!isSupabaseConfigured}
                className="flex-1 rounded-lg bg-cyan-500 px-4 py-2 text-sm font-semibold text-slate-950 hover:bg-cyan-400 disabled:opacity-40"
              >
                Sign In
              </button>
              <button
                type="button"
                onClick={handleRegister}
                disabled={!isSupabaseConfigured}
                className="flex-1 rounded-lg border border-slate-700 px-4 py-2 text-sm font-semibold text-slate-200 hover:bg-slate-800 disabled:opacity-40"
              >
                Register
              </button>
            </div>
            <button
              type="button"
              onClick={handleGoogleLogin}
              disabled={!isSupabaseConfigured}
              className="w-full rounded-lg border border-cyan-500/40 bg-cyan-500/10 px-4 py-2 text-sm font-semibold text-cyan-200 hover:bg-cyan-500/20 disabled:opacity-40"
            >
              Continue with Google (Gmail)
            </button>
          </form>
          {!isSupabaseConfigured && (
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
              Open Sandbox Preview (Supabase .env not configured)
            </button>
          )}
        </div>
      )}

      {page === "overview" && (
        <div className="space-y-6">
          {syncError && (
            <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 text-xs text-amber-200">
              {syncError}
            </div>
          )}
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
                    : isDeviceOnline(activeDevice.lastSeenEpochMs)
                      ? "bg-emerald-500/20 text-emerald-300 ring-1 ring-emerald-500/40"
                      : "bg-amber-500/20 text-amber-300 ring-1 ring-amber-500/40"
                }`}
              >
                {activeDevice.stolenMode
                  ? "STOLEN RECOVERY MODE"
                  : isDeviceOnline(activeDevice.lastSeenEpochMs)
                    ? "DEVICE ONLINE"
                    : "DEVICE OFFLINE"}
              </span>
            )}
          </header>

          <div className="grid gap-4 md:grid-cols-4">
            <StatCard label="Registered Devices" value={String(devices.length)} />
            <StatCard label="Security Incidents" value={String(incidents.length)} />
            <StatCard
              label="Battery"
              value={activeDevice?.battery !== undefined ? `${activeDevice.battery}%` : "Unknown"}
            />
            <StatCard
              label="Last Seen"
              value={activeDevice?.lastSeenEpochMs ? new Date(activeDevice.lastSeenEpochMs).toLocaleTimeString() : "Never"}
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
                    {[dev.manufacturer, dev.model, dev.osVersion, dev.funtouchVersion].filter(Boolean).join(" • ")} •{" "}
                    <span className="font-mono">{dev.deviceId.slice(0, 12)}</span>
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
                <DeviceFact
                  label="connection"
                  value={isDeviceOnline(dev.lastSeenEpochMs) ? "ONLINE" : "OFFLINE"}
                  tone={isDeviceOnline(dev.lastSeenEpochMs) ? "good" : "warn"}
                />
                <DeviceFact
                  label="command_key"
                  value={dev.keyEnrolled ? "ENROLLED" : "NOT ENROLLED"}
                  tone={dev.keyEnrolled ? "good" : "bad"}
                />
                <DeviceFact
                  label="service_status"
                  value={dev.serviceStatus ?? "UNKNOWN"}
                  tone={dev.serviceStatus?.toUpperCase() === "RUNNING" ? "good" : "warn"}
                />
                <DeviceFact label="stolen_mode" value={dev.stolenMode ? "ON" : "OFF"} tone={dev.stolenMode ? "bad" : "neutral"} />
                <DeviceFact
                  label="location_tracking"
                  value={dev.locationTrackingEnabled ? "ON" : "OFF"}
                  tone={dev.locationTrackingEnabled ? "good" : "neutral"}
                />
                <DeviceFact
                  label="auto_capture"
                  value={dev.autoCaptureEnabled ? "ON" : "OFF"}
                  tone={dev.autoCaptureEnabled ? "warn" : "neutral"}
                />
                <DeviceFact
                  label="alarm"
                  value={dev.alarmActive ? "ACTIVE" : "OFF"}
                  tone={dev.alarmActive ? "bad" : "neutral"}
                />
                <DeviceFact label="battery" value={dev.battery !== undefined ? `${dev.battery}%` : "UNKNOWN"} tone="neutral" />
                <DeviceFact
                  label="last_seen"
                  value={dev.lastSeenEpochMs ? new Date(dev.lastSeenEpochMs).toLocaleString() : "NEVER"}
                  tone="neutral"
                />
              </div>
              {possibleDuplicates.has(dev.deviceId) && (
                <p className="mt-3 text-xs text-amber-300">
                  Possible duplicate: a newer record exists for the same phone model. This may be a reinstall or a
                  separate phone; both records are kept. Remove one only after confirming it is stale.
                </p>
              )}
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
                Location sharing is controlled by the owner and requires location access on the phone.
              </p>
            </div>
            <div className="flex flex-wrap gap-2">
              <button
                disabled={commandControlsDisabled}
                onClick={() => handleRemoteCommand("location_tracking_on")}
                className="rounded-lg bg-emerald-500 px-3 py-2 text-xs font-semibold text-slate-950 disabled:opacity-50"
              >
                Enable Location Tracking
              </button>
              <button
                disabled={commandControlsDisabled}
                onClick={() => handleRemoteCommand("location_tracking_off")}
                className="rounded-lg border border-slate-700 px-3 py-2 text-xs font-semibold text-slate-200 disabled:opacity-50"
              >
                Disable Location Tracking
              </button>
              <button
                disabled={commandControlsDisabled}
                onClick={() => handleRemoteCommand(activeDevice?.stolenMode ? "clear_stolen" : "mark_stolen")}
                className={`rounded-lg px-3 py-2 text-xs font-semibold ${
                  activeDevice?.stolenMode
                    ? "bg-amber-500 text-slate-950"
                    : "bg-rose-500 text-white hover:bg-rose-400"
                }`}
              >
                {activeDevice?.stolenMode ? "Stop Tracker" : "Start Live Tracker"}
              </button>
              <button
                disabled={commandControlsDisabled}
                onClick={() => handleRemoteCommand("capture_evidence")}
                className="rounded-lg border border-cyan-500/40 bg-cyan-500/10 px-3 py-2 text-xs font-semibold text-cyan-200"
              >
                Capture Photo Now
              </button>
              <button
                disabled={commandControlsDisabled}
                onClick={() => handleRemoteCommand("remote_alarm")}
                className="rounded-lg border border-rose-500/40 bg-rose-500/10 px-3 py-2 text-xs font-semibold text-rose-200"
              >
                Alarm
              </button>
              <button
                disabled={commandControlsDisabled}
                onClick={() => handleRemoteCommand("sync_location")}
                className="rounded-lg bg-cyan-500 px-3 py-2 text-xs font-semibold text-slate-950 hover:bg-cyan-400"
              >
                Refresh Location Now
              </button>
            </div>
          </div>
          {!sandboxMode && commandUnavailableReason && (
            <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 text-xs text-amber-200">
              {commandUnavailableReason}
            </div>
          )}
          {commandStatusMsg && (
            <div className="rounded-lg border border-cyan-500/30 bg-cyan-500/10 p-3 text-xs text-cyan-200">
              {commandStatusMsg}
            </div>
          )}
          <LiveMap latest={activeDevice?.lastKnownLocation ?? locations[0]} history={locations} />
          {!sandboxMode && (
            <p className="text-[11px] text-slate-500">
              The backend keeps only the latest fix per device. The list below is the live track received since you
              opened this page.
            </p>
          )}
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
                  {[loc.provider, loc.accuracyMeters !== undefined ? `±${Math.round(loc.accuracyMeters)}m` : null]
                    .filter(Boolean)
                    .join(" • ")}
                  {loc.provider || loc.accuracyMeters !== undefined ? " • " : ""}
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
            Evidence items are encrypted in transit and access-controlled by owner ID in a private Supabase
            Storage bucket. Remote camera requests require camera permission, an on-phone capture screen and a visible notification.
          </p>
          <div className="flex flex-wrap gap-2">
            <ControlButton
              label="Capture Photo Now"
              busy={busyCommand === "capture_evidence"}
              disabled={commandControlsDisabled}
              onClick={() => handleRemoteCommand("capture_evidence")}
            />
            <ControlButton
              label={activeDevice?.autoCaptureEnabled ? "Turn Auto-Capture Off" : "Turn Auto-Capture On"}
              busy={busyCommand === (activeDevice?.autoCaptureEnabled ? "auto_capture_off" : "auto_capture_on")}
              disabled={commandControlsDisabled}
              onClick={() => handleRemoteCommand(activeDevice?.autoCaptureEnabled ? "auto_capture_off" : "auto_capture_on")}
            />
          </div>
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
              Commands use the phone's authenticated foreground monitor and a single-use nonce with a 5-minute expiry. A command is only shown as executed after the phone reports a signed result.
            </p>
          </div>
          {!sandboxMode && commandUnavailableReason && (
            <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 text-xs text-amber-200">
              {commandUnavailableReason}
            </div>
          )}
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
            <ControlButton label="Trigger Remote Alarm" danger busy={busyCommand === "remote_alarm"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("remote_alarm")} />
            <ControlButton label="Silence Alarm" busy={busyCommand === "alarm_stop"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("alarm_stop")} />
            <ControlButton label="Lock Device Now" busy={busyCommand === "remote_lock"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("remote_lock")} />
            <ControlButton label="Emergency Lockdown (Lock)" danger busy={busyCommand === "remote_power_off"} disabled={commandControlsDisabled} onClick={() => setPowerOffConfirmOpen(true)} />
            <ControlButton label="Start Live Tracker (Stolen)" danger busy={busyCommand === "mark_stolen"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("mark_stolen")} />
            <ControlButton label="Capture Photo Now" busy={busyCommand === "capture_evidence"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("capture_evidence")} />
            <ControlButton label="Enable Location Tracking" busy={busyCommand === "location_tracking_on"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("location_tracking_on")} />
            <ControlButton label="Disable Location Tracking" busy={busyCommand === "location_tracking_off"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("location_tracking_off")} />
            <ControlButton label="Refresh Location Now" busy={busyCommand === "sync_location"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("sync_location")} />
            <ControlButton label="Enable Auto-Capture Mode" busy={busyCommand === "auto_capture_on"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("auto_capture_on")} />
            <ControlButton label="Disable Auto-Capture Mode" busy={busyCommand === "auto_capture_off"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("auto_capture_off")} />
            <ControlButton label="Clear Stolen Mode" busy={busyCommand === "clear_stolen"} disabled={commandControlsDisabled} onClick={() => handleRemoteCommand("clear_stolen")} />
          </div>
          <p className="text-xs text-slate-500">
            Android does not permit third-party apps to silently power off a phone. Emergency Lockdown requests the supported Device Admin lock action only.
          </p>
          {commandStatusMsg && (
            <div className="rounded-lg border border-cyan-500/30 bg-cyan-500/10 p-3 text-xs text-cyan-200">
              {commandStatusMsg}
            </div>
          )}

          {powerOffConfirmOpen && (
            <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4" role="dialog" aria-modal="true" aria-labelledby="lockdown-title">
              <div className="max-w-md rounded-xl border border-rose-500/40 bg-slate-900 p-6">
                <h2 id="lockdown-title" className="text-lg font-bold text-white">Confirm Emergency Lockdown</h2>
                <p className="mt-2 text-sm text-slate-300">
                  Android blocks silent power-off for ordinary apps. This command can only lock the phone using its enabled Device Admin permission; it cannot shut the phone down.
                </p>
                <div className="mt-5 flex justify-end gap-3">
                  <button onClick={() => setPowerOffConfirmOpen(false)} className="rounded-lg border border-slate-700 px-4 py-2 text-sm text-slate-200">
                    Cancel
                  </button>
                  <button
                    disabled={commandControlsDisabled}
                    onClick={() => {
                      setPowerOffConfirmOpen(false);
                      void handleRemoteCommand("remote_power_off");
                    }}
                    className="rounded-lg bg-rose-600 px-4 py-2 text-sm font-semibold text-white disabled:opacity-50"
                  >
                    Lock Device
                  </button>
                </div>
              </div>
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
            <span>Push Notifications</span>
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

function DeviceFact({
  label,
  value,
  tone,
}: {
  label: string;
  value: string;
  tone: "good" | "warn" | "bad" | "neutral";
}) {
  const toneClass =
    tone === "good" ? "text-emerald-400" : tone === "warn" ? "text-amber-400" : tone === "bad" ? "text-rose-400" : "text-slate-200";
  return (
    <div className="flex items-center justify-between rounded-lg bg-slate-950/80 px-3 py-2 text-xs">
      <span className="font-mono text-slate-300">{label}</span>
      <span className={toneClass}>{value}</span>
    </div>
  );
}

function ControlButton({
  label,
  danger,
  busy,
  disabled,
  onClick,
}: {
  label: string;
  danger?: boolean;
  busy?: boolean;
  disabled?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      onClick={onClick}
      disabled={disabled}
      className={`rounded-xl border px-4 py-3 text-left text-sm font-semibold transition disabled:cursor-not-allowed disabled:opacity-50 ${
        danger
          ? "border-rose-500/40 bg-rose-500/10 text-rose-200 hover:bg-rose-500/20"
          : "border-slate-700 bg-slate-900 text-slate-100 hover:border-cyan-500/50 hover:bg-slate-800"
      }`}
    >
      {busy ? "Sending..." : label}
    </button>
  );
}
