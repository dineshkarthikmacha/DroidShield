export type CapabilityStatus = "SUPPORTED" | "REQUIRES_SETUP" | "UNSUPPORTED_BY_OS";

export type CommandType =
  | "ALARM_START"
  | "ALARM_STOP"
  | "LOCK_DEVICE"
  | "MARK_STOLEN"
  | "CLEAR_STOLEN"
  | "SYNC_LOCATION"
  | "CAPTURE_EVIDENCE";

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
  accuracyMeters: number;
  provider: string;
  recordedAtEpochMs: number;
}

export interface DeviceRecord {
  deviceId: string;
  ownerUid: string;
  ownerEmail?: string;
  deviceName: string;
  manufacturer: string;
  model: string;
  osVersion: string;
  funtouchVersion: string;
  armed: boolean;
  stolenMode: boolean;
  alarmActive: boolean;
  deviceAdminEnabled: boolean;
  batteryUnrestricted: boolean;
  failedUnlockCount: number;
  lastKnownLocation?: LocationSample;
  capabilities: Record<string, CapabilityStatus>;
  lastSeenEpochMs: number;
}

export interface SecurityIncident {
  incidentId: string;
  deviceId: string;
  type: string;
  severity: "LOW" | "MEDIUM" | "HIGH" | "CRITICAL";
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
