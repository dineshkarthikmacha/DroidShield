export type CapabilityStatus = "SUPPORTED" | "REQUIRES_SETUP" | "UNSUPPORTED_BY_OS";

/** Commands accepted by the issue-remote-command Edge Function (matches public.commands.type). */
export type CommandType =
  | "remote_alarm"
  | "alarm_stop"
  | "remote_lock"
  | "remote_power_off"
  | "capture_evidence"
  | "auto_capture_on"
  | "auto_capture_off"
  | "mark_stolen"
  | "clear_stolen"
  | "sync_location"
  | "location_tracking_on"
  | "location_tracking_off";

export type CommandStatus = "PENDING" | "DELIVERED" | "ACKNOWLEDGED" | "EXECUTED" | "REJECTED" | "FAILED";

export type PageKey =
  | "login"
  | "overview"
  | "devices"
  | "location"
  | "incidents"
  | "events"
  | "evidence"
  | "controls"
  | "settings";

export interface LocationSample {
  locationId: string;
  deviceId: string;
  latitude: number;
  longitude: number;
  /** Not stored by the backend schema; present only when a source provides it. */
  accuracyMeters?: number;
  provider?: string;
  recordedAtEpochMs: number;
}

export interface DeviceRecord {
  deviceId: string;
  ownerUid: string;
  ownerEmail?: string;
  deviceName: string;
  model: string;
  osVersion: string;
  stolenMode: boolean;
  lastKnownLocation?: LocationSample;
  lastSeenEpochMs: number;
  /** Reported by the device's heartbeat (public.devices.service_status). */
  serviceStatus?: string;
  battery?: number;
  /** True once the device's ECDSA public key is enrolled; commands cannot be issued before that. */
  keyEnrolled?: boolean;
  locationTrackingEnabled?: boolean;
  autoCaptureEnabled?: boolean;
  alarmActive?: boolean;
  /** Fields below exist only in the offline sandbox preview; the Supabase schema does not store them. */
  manufacturer?: string;
  funtouchVersion?: string;
  armed?: boolean;
  deviceAdminEnabled?: boolean;
  batteryUnrestricted?: boolean;
  failedUnlockCount?: number;
  capabilities?: Record<string, CapabilityStatus>;
}

export interface SecurityIncident {
  incidentId: string;
  deviceId: string;
  type: string;
  severity: "LOW" | "MEDIUM" | "HIGH" | "CRITICAL" | "UNSPECIFIED";
  summary: string;
  occurredAtEpochMs: number;
  latitude?: number;
  longitude?: number;
  evidenceId?: string;
}

export interface RemoteCommandRecord {
  commandId: string;
  deviceId: string;
  commandType: CommandType;
  status: CommandStatus;
  nonce: string;
  issuedAtEpochMs: number;
  expiresAtEpochMs: number;
  acknowledgedAtEpochMs?: number;
  executedAtEpochMs?: number;
  resultMessage?: string;
  resultVerified?: boolean;
}

export interface EvidenceRecord {
  evidenceId: string;
  deviceId: string;
  incidentId?: string;
  storagePath: string;
  mimeType: string;
  capturedAtEpochMs: number;
  authorizationNote: string;
  downloadUrl?: string;
}

export interface AuditLogEntry {
  id: string;
  deviceId?: string;
  action: string;
  detail?: string;
  timestampEpochMs: number;
}

export interface OwnerProfile {
  uid: string;
  email: string;
  alertEmail: string;
  emailAlertsEnabled: boolean;
  pushAlertsEnabled: boolean;
}
