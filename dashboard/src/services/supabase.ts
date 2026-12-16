import { createClient, FunctionsHttpError } from "@supabase/supabase-js";
import type { RealtimeChannel, Session, SupabaseClient, User } from "@supabase/supabase-js";
import { generateCommandNonce } from "./commandSecurity";
import {
  mapCommandRow,
  mapDeviceRow,
  mapEvidenceRow,
  mapIncidentRow,
  mapSecurityEventRow,
  upsertById,
} from "./supabaseMappers";
import type { CommandRow, DeviceRow, IncidentRow, SecurityEventRow } from "./supabaseMappers";
import type {
  AuditLogEntry,
  CommandType,
  DeviceRecord,
  EvidenceRecord,
  OwnerProfile,
  RemoteCommandRecord,
  SecurityIncident,
} from "../types/droidshield";

function cleanConfigValue(value: string | undefined): string {
  return (value ?? "").trim().replace(/^(['"])(.*)\1$/, "$2").trim();
}

const supabaseUrl = cleanConfigValue(import.meta.env.VITE_SUPABASE_URL);
const supabasePublishableKey =
  cleanConfigValue(import.meta.env.VITE_SUPABASE_PUBLISHABLE_KEY) ||
  cleanConfigValue(import.meta.env.VITE_SUPABASE_ANON_KEY);

if (
  supabasePublishableKey &&
  (supabasePublishableKey.toLowerCase().startsWith("sb_secret_") || supabasePublishableKey.startsWith("eyJ"))
) {
  throw new Error(
    "VITE_SUPABASE_PUBLISHABLE_KEY must be a publishable key, not a Supabase secret or service_role key.",
  );
}

export const isSupabaseConfigured = Boolean(supabaseUrl && supabasePublishableKey);

/** Only the publishable key is ever used in the browser. Secrets stay in the Edge Functions. */
export const supabase: SupabaseClient | null = isSupabaseConfigured
  ? createClient(supabaseUrl as string, supabasePublishableKey as string, {
      auth: { persistSession: true, autoRefreshToken: true, detectSessionInUrl: true },
    })
  : null;

const EVIDENCE_BUCKET = "evidence";
const COMMAND_TTL_MS = 5 * 60_000;

// ---------------------------------------------------------------- authentication

export interface OwnerSession {
  uid: string;
  email: string | null;
  preferences: Pick<OwnerProfile, "emailAlertsEnabled" | "pushAlertsEnabled">;
}

function toOwner(user: User): OwnerSession {
  const meta = (user.user_metadata ?? {}) as Record<string, unknown>;
  return {
    uid: user.id,
    email: user.email ?? null,
    preferences: {
      emailAlertsEnabled: meta.email_alerts_enabled === true,
      pushAlertsEnabled: meta.push_alerts_enabled !== false,
    },
  };
}

/** Fires with the current session on load (INITIAL_SESSION) and on every sign-in / sign-out / refresh. */
export function onOwnerChange(cb: (owner: OwnerSession | null) => void): () => void {
  if (!supabase) return () => {};
  const { data } = supabase.auth.onAuthStateChange((_event, session: Session | null) => {
    cb(session?.user ? toOwner(session.user) : null);
  });
  return () => data.subscription.unsubscribe();
}

export async function loginOwner(email: string, password: string) {
  if (!supabase) throw new Error("Supabase is not configured.");
  const { error } = await supabase.auth.signInWithPassword({ email: email.trim(), password });
  if (error) throw new Error(error.message);
}

export async function resendOwnerConfirmation(email: string) {
  if (!supabase) throw new Error("Supabase is not configured.");
  const { error } = await supabase.auth.resend({
    type: "signup",
    email: email.trim(),
    options: { emailRedirectTo: window.location.origin },
  });
  if (error) throw new Error(error.message);
}

/** Requires the Google provider to be enabled in Supabase Auth settings; otherwise Supabase returns an error. */
export async function loginOwnerWithGoogle() {
  if (!supabase) throw new Error("Supabase is not configured.");
  const { error } = await supabase.auth.signInWithOAuth({
    provider: "google",
    options: { redirectTo: window.location.origin },
  });
  if (error) throw new Error(error.message);
}

/** Returns true when the account was created and is signed in; false when e-mail confirmation is required first. */
export async function registerOwner(email: string, password: string): Promise<boolean> {
  if (!supabase) throw new Error("Supabase is not configured.");
  const { data, error } = await supabase.auth.signUp({ email: email.trim(), password });
  if (error) throw new Error(error.message);
  return Boolean(data.session);
}

export async function logoutOwner() {
  if (!supabase) return;
  await supabase.auth.signOut();
}

export async function updateOwnerPreferences(profile: OwnerProfile) {
  if (!supabase) throw new Error("Supabase is not configured.");
  const { error } = await supabase.auth.updateUser({
    data: {
      email_alerts_enabled: profile.emailAlertsEnabled,
      push_alerts_enabled: profile.pushAlertsEnabled,
    },
  });
  if (error) throw new Error(error.message);
}

// ---------------------------------------------------------------- realtime subscriptions

type ErrorSink = (message: string) => void;

interface TableSpec<Row, T> {
  table: "devices" | "commands" | "incidents" | "security_events";
  ownerUid: string;
  orderBy: string;
  limit: number;
  idOf: (row: Row) => string;
  map: (row: Row) => T;
  itemId: (item: T) => string;
  itemTs: (item: T) => number;
  onData: (items: T[]) => void;
  onError?: ErrorSink;
}

/**
 * Loads the owner's rows, then keeps them live through Postgres Changes. RLS (owner_id = auth.uid())
 * is enforced server-side for both the query and the Realtime stream; the filter below only narrows it.
 * After every (re)connect the list is re-fetched so events missed while offline are never lost.
 */
function subscribeOwnerTable<Row extends object, T>(spec: TableSpec<Row, T>): () => void {
  const client = supabase;
  if (!client) return () => {};
  let items: T[] = [];
  let disposed = false;

  const reload = async () => {
    const { data, error } = await client
      .from(spec.table)
      .select("*")
      .eq("owner_id", spec.ownerUid)
      .order(spec.orderBy, { ascending: false })
      .limit(spec.limit);
    if (disposed) return;
    if (error) {
      spec.onError?.(`Could not load ${spec.table}: ${error.message}`);
      return;
    }
    items = (data as unknown as Row[]).map(spec.map);
    spec.onData(items);
  };

  const channel: RealtimeChannel = client
    .channel(`${spec.table}:${spec.ownerUid}`)
    .on(
      "postgres_changes",
      { event: "*", schema: "public", table: spec.table, filter: `owner_id=eq.${spec.ownerUid}` },
      (payload) => {
        if (disposed) return;
        if (payload.eventType === "DELETE") {
          const oldId = (payload.old as { id?: string }).id;
          items = items.filter((x) => spec.itemId(x) !== oldId);
        } else {
          items = upsertById(items, spec.map(payload.new as Row), spec.itemId, spec.itemTs, spec.limit);
        }
        spec.onData(items);
      },
    )
    .subscribe((status) => {
      if (status === "SUBSCRIBED") void reload();
      else if (status === "CHANNEL_ERROR" || status === "TIMED_OUT") {
        spec.onError?.(`Live updates for ${spec.table} interrupted (${status}); retrying.`);
      }
    });

  void reload();
  return () => {
    disposed = true;
    void client.removeChannel(channel);
  };
}

export function subscribeOwnerDevices(ownerUid: string, onData: (d: DeviceRecord[]) => void, onError?: ErrorSink) {
  return subscribeOwnerTable<DeviceRow, DeviceRecord>({
    table: "devices", ownerUid, orderBy: "last_seen", limit: 50,
    idOf: (r) => r.id, map: mapDeviceRow,
    itemId: (d) => d.deviceId, itemTs: (d) => d.lastSeenEpochMs, onData, onError,
  });
}

export function subscribeOwnerCommands(ownerUid: string, onData: (c: RemoteCommandRecord[]) => void, onError?: ErrorSink) {
  return subscribeOwnerTable<CommandRow, RemoteCommandRecord>({
    table: "commands", ownerUid, orderBy: "created_at", limit: 50,
    idOf: (r) => r.id, map: (r) => mapCommandRow(r, ownerUid),
    itemId: (c) => c.commandId, itemTs: (c) => c.issuedAtEpochMs, onData, onError,
  });
}

export function subscribeOwnerIncidents(ownerUid: string, onData: (i: SecurityIncident[]) => void, onError?: ErrorSink) {
  return subscribeOwnerTable<IncidentRow, SecurityIncident>({
    table: "incidents", ownerUid, orderBy: "created_at", limit: 100,
    idOf: (r) => r.id, map: mapIncidentRow,
    itemId: (i) => i.incidentId, itemTs: (i) => i.occurredAtEpochMs, onData, onError,
  });
}

/** Security events written by the Edge Functions (command issued/claimed/executed, key enrolled, invalid signatures). */
export function subscribeOwnerSecurityEvents(ownerUid: string, onData: (e: AuditLogEntry[]) => void, onError?: ErrorSink) {
  return subscribeOwnerTable<SecurityEventRow, AuditLogEntry>({
    table: "security_events", ownerUid, orderBy: "created_at", limit: 100,
    idOf: (r) => r.id, map: mapSecurityEventRow,
    itemId: (e) => e.id, itemTs: (e) => e.timestampEpochMs, onData, onError,
  });
}

/** Evidence is any incident with an uploaded file; files live in the private bucket and are served via short-lived signed URLs. */
export function subscribeOwnerEvidence(ownerUid: string, onData: (e: EvidenceRecord[]) => void, onError?: ErrorSink) {
  const client = supabase;
  if (!client) return () => {};
  let disposed = false;

  const reload = async () => {
    const { data, error } = await client
      .from("incidents").select("*").eq("owner_id", ownerUid)
      .not("evidence_path", "is", null).order("created_at", { ascending: false }).limit(50);
    if (disposed) return;
    if (error) return onError?.(`Could not load evidence: ${error.message}`);
    const rows = data as unknown as IncidentRow[];
    const paths = rows.map((r) => r.evidence_path as string);
    const urlByPath = new Map<string, string>();
    if (paths.length) {
      const { data: signed, error: signErr } = await client.storage.from(EVIDENCE_BUCKET).createSignedUrls(paths, 3600);
      if (signErr) onError?.(`Could not sign evidence URLs: ${signErr.message}`);
      signed?.forEach((s) => { if (s.path && s.signedUrl) urlByPath.set(s.path, s.signedUrl); });
    }
    if (disposed) return;
    onData(rows.map((r) => mapEvidenceRow(r, urlByPath.get(r.evidence_path as string))).filter((e): e is EvidenceRecord => e !== null));
  };

  const channel = client
    .channel(`evidence:${ownerUid}`)
    .on("postgres_changes", { event: "*", schema: "public", table: "incidents", filter: `owner_id=eq.${ownerUid}` }, () => void reload())
    .subscribe((status) => { if (status === "SUBSCRIBED") void reload(); });
  void reload();
  return () => { disposed = true; void client.removeChannel(channel); };
}

// ---------------------------------------------------------------- remote commands

const FRIENDLY: Record<string, string> = {
  DEVICE_NOT_ENROLLED: "This phone has not enrolled its security key yet. Open DroidShield on the phone and sign in with this account.",
  OWNERSHIP_MISMATCH: "That device does not belong to this account.",
  REPLAY_DETECTED: "That command nonce was already used. Try again.",
  UNSUPPORTED_COMMAND: "The backend does not support that command.",
  INVALID_NONCE: "The command nonce was rejected. Try again.",
};

async function readFunctionError(error: unknown): Promise<string> {
  if (error instanceof FunctionsHttpError) {
    try {
      const body = (await error.context.json()) as { error?: { message?: string } };
      const m = body?.error?.message;
      if (m) return FRIENDLY[m] ?? m;
    } catch {
      /* fall through */
    }
    return `The command service returned an error (HTTP ${error.context.status}).`;
  }
  return error instanceof Error ? error.message : "Failed to reach the command service.";
}

export interface IssuedCommand {
  commandId: string;
  nonce: string;
  type: CommandType;
  expiresAt: string;
}

/**
 * The only way the dashboard creates commands: the authenticated issue-remote-command Edge Function
 * validates the caller, device ownership and enrollment, reserves the nonce and inserts the row.
 * Clients have no INSERT/UPDATE grant on public.commands.
 * "Issued" means queued (PENDING). Success is shown only when the device reports EXECUTED.
 */
export async function dispatchRemoteCommand(params: { deviceId: string; commandType: CommandType }): Promise<IssuedCommand> {
  if (!supabase) throw new Error("Supabase is not configured.");
  const { data: sessionData } = await supabase.auth.getSession();
  if (!sessionData.session) throw new Error("Sign in before issuing a remote command.");
  const { data, error } = await supabase.functions.invoke("issue-remote-command", {
    body: {
      deviceId: params.deviceId,
      commandType: params.commandType,
      nonce: generateCommandNonce(),
      ttlMs: COMMAND_TTL_MS,
    },
  });
  if (error) throw new Error(await readFunctionError(error));
  const out = data as { commandId?: string; nonce?: string; type?: CommandType; expiresAt?: string };
  if (!out?.commandId || !out.nonce || !out.type || !out.expiresAt) throw new Error("Unexpected response from the command service.");
  return { commandId: out.commandId, nonce: out.nonce, type: out.type, expiresAt: out.expiresAt };
}
