// Pure row -> domain mappers for the Supabase backend. No SDK imports so they are unit-testable in Node.
import type {
  AuditLogEntry,
  CommandStatus,
  CommandType,
  DeviceRecord,
  EvidenceRecord,
  LocationSample,
  RemoteCommandRecord,
  SecurityIncident,
} from "../types/droidshield.ts";

export interface DeviceRow {
  id: string;
  owner_id: string;
  model: string;
  os_version: string | null;
  public_key: string | null;
  battery: number | null;
  latitude: number | null;
  longitude: number | null;
  service_status: string | null;
  last_seen: string | null;
  stolen_mode: boolean | null;
  location_tracking_enabled?: boolean | null;
  auto_capture_enabled?: boolean | null;
  alarm_active?: boolean | null;
}
export interface CommandRow {
  id: string;
  device_id: string;
  type: CommandType;
  status: "PENDING" | "CLAIMED" | "EXECUTED" | "FAILED";
  nonce: string;
  created_at: string;
  executed_at: string | null;
  expires_at: string | null;
  result_message: string | null;
}
export interface IncidentRow {
  id: string;
  device_id: string;
  event_type: string;
  evidence_path: string | null;
  metadata: Record<string, unknown> | null;
  created_at: string;
}
export interface SecurityEventRow {
  id: string;
  device_id: string | null;
  event_type: string;
  details: Record<string, unknown> | null;
  created_at: string;
}

const ms = (iso: string | null | undefined): number => {
  const t = iso ? Date.parse(iso) : NaN;
  return Number.isFinite(t) ? t : 0;
};

function validFix(lat: number | null, lon: number | null): boolean {
  return (
    typeof lat === "number" && typeof lon === "number" &&
    Number.isFinite(lat) && Number.isFinite(lon) &&
    lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180 &&
    !(lat === 0 && lon === 0)
  );
}

export function mapDeviceRow(r: DeviceRow): DeviceRecord {
  const lastSeenEpochMs = ms(r.last_seen);
  const lastKnownLocation: LocationSample | undefined = validFix(r.latitude, r.longitude)
    ? {
        locationId: `${r.id}:${lastSeenEpochMs}`,
        deviceId: r.id,
        latitude: r.latitude as number,
        longitude: r.longitude as number,
        // The schema stores only the latest coordinates, so we do not know when the fix was taken
        // separately from the heartbeat; last_seen is the closest truthful timestamp.
        recordedAtEpochMs: lastSeenEpochMs,
      }
    : undefined;
  return {
    deviceId: r.id,
    ownerUid: r.owner_id,
    deviceName: r.model,
    model: r.model,
    osVersion: r.os_version ?? "Unknown OS",
    stolenMode: r.stolen_mode === true,
    locationTrackingEnabled: r.location_tracking_enabled === true,
    autoCaptureEnabled: r.auto_capture_enabled === true,
    alarmActive: r.alarm_active === true,
    serviceStatus: r.service_status ?? undefined,
    battery: r.battery ?? undefined,
    keyEnrolled: Boolean(r.public_key),
    lastKnownLocation,
    lastSeenEpochMs,
  };
}

/** Backend CLAIMED is the device having accepted the command; the UI lifecycle calls that ACKNOWLEDGED. */
export function mapCommandStatus(s: CommandRow["status"]): CommandStatus {
  return s === "CLAIMED" ? "ACKNOWLEDGED" : s;
}

export function mapCommandRow(r: CommandRow, ownerUid: string): RemoteCommandRecord & { ownerUid: string } {
  const issuedAtEpochMs = ms(r.created_at);
  return {
    commandId: r.id,
    ownerUid,
    deviceId: r.device_id,
    commandType: r.type,
    status: mapCommandStatus(r.status),
    nonce: r.nonce,
    issuedAtEpochMs,
    expiresAtEpochMs: r.expires_at ? ms(r.expires_at) : issuedAtEpochMs + 300_000,
    executedAtEpochMs: r.executed_at ? ms(r.executed_at) : undefined,
    resultMessage: r.result_message ?? undefined,
    // EXECUTED/FAILED are written only by complete-remote-command after it verified the device's
    // ECDSA signature (or by claim-remote-command for expiry), so a stored EXECUTED is verified.
    resultVerified: r.status === "EXECUTED" ? true : undefined,
  };
}

const SEVERITIES = new Set(["LOW", "MEDIUM", "HIGH", "CRITICAL"]);
export function mapIncidentRow(r: IncidentRow): SecurityIncident {
  const m = r.metadata ?? {};
  const sev = typeof m.severity === "string" ? m.severity.toUpperCase() : "";
  const lat = typeof m.latitude === "number" ? m.latitude : undefined;
  const lon = typeof m.longitude === "number" ? m.longitude : undefined;
  return {
    incidentId: r.id,
    deviceId: r.device_id,
    type: r.event_type,
    severity: (SEVERITIES.has(sev) ? sev : "UNSPECIFIED") as SecurityIncident["severity"],
    summary: typeof m.summary === "string" ? m.summary : "",
    occurredAtEpochMs: ms(r.created_at),
    latitude: lat,
    longitude: lon,
    evidenceId: r.evidence_path ? r.id : undefined,
  };
}

export function mapSecurityEventRow(r: SecurityEventRow): AuditLogEntry {
  const d = r.details ?? {};
  const detail = Object.keys(d).length
    ? Object.entries(d).map(([k, v]) => `${k}=${typeof v === "string" ? v : JSON.stringify(v)}`).join(" ")
    : undefined;
  return {
    id: r.id,
    deviceId: r.device_id ?? undefined,
    action: r.event_type,
    detail,
    timestampEpochMs: ms(r.created_at),
  };
}

/** Evidence = incidents that carry an uploaded file in the private `evidence` bucket. */
export function mapEvidenceRow(r: IncidentRow, downloadUrl?: string): EvidenceRecord | null {
  if (!r.evidence_path) return null;
  const m = r.metadata ?? {};
  const lower = r.evidence_path.toLowerCase();
  return {
    evidenceId: r.id,
    deviceId: r.device_id,
    incidentId: r.id,
    storagePath: r.evidence_path,
    mimeType: typeof m.mimeType === "string" ? m.mimeType : lower.endsWith(".mp4") ? "video/mp4" : "image/jpeg",
    capturedAtEpochMs: ms(r.created_at),
    authorizationNote: typeof m.authorizationNote === "string" ? m.authorizationNote : `Captured for incident: ${r.event_type}`,
    downloadUrl,
  };
}

/** Insert-or-replace by key, newest first by the given timestamp; used to merge Realtime events. */
export function upsertById<T>(list: T[], item: T, id: (t: T) => string, ts: (t: T) => number, max: number): T[] {
  const next = [item, ...list.filter((x) => id(x) !== id(item))];
  next.sort((a, b) => ts(b) - ts(a));
  return next.slice(0, max);
}
