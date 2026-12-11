import type {
  AuditLogEntry,
  DeviceRecord,
  EvidenceRecord,
  LocationSample,
  RemoteCommandRecord,
  SecurityIncident,
} from "../types/droidshield";

const now = Date.now();

export const SANDBOX_DEVICE: DeviceRecord = {
  deviceId: "sandbox-iqoo-neo6-demo",
  ownerUid: "sandbox-owner",
  ownerEmail: "owner-preview@droidshield.local",
  deviceName: "iQOO Neo 6 (Sandbox Preview)",
  manufacturer: "vivo",
  model: "iQOO Neo 6",
  osVersion: "Android 13 (API 33)",
  funtouchVersion: "Funtouch OS 13",
  armed: true,
  stolenMode: false,
  alarmActive: false,
  deviceAdminEnabled: true,
  batteryUnrestricted: true,
  failedUnlockCount: 0,
  lastKnownLocation: {
    locationId: "loc-sandbox-1",
    deviceId: "sandbox-iqoo-neo6-demo",
    latitude: 17.385044,
    longitude: 78.486671,
    accuracyMeters: 12,
    provider: "fused",
    recordedAtEpochMs: now - 120_000,
  },
  capabilities: {
    failed_unlock_detection: "SUPPORTED",
    remote_lock: "SUPPORTED",
    audible_alarm: "SUPPORTED",
    location_tracking: "SUPPORTED",
    camera_evidence: "SUPPORTED",
    funtouch_background: "SUPPORTED",
    shutdown_menu_block: "UNSUPPORTED_BY_OS",
  },
  lastSeenEpochMs: now - 45_000,
};

export const SANDBOX_LOCATIONS: LocationSample[] = [
  SANDBOX_DEVICE.lastKnownLocation!,
  {
    locationId: "loc-sandbox-2",
    deviceId: "sandbox-iqoo-neo6-demo",
    latitude: 17.3885,
    longitude: 78.4821,
    accuracyMeters: 18,
    provider: "fused",
    recordedAtEpochMs: now - 900_000,
  },
  {
    locationId: "loc-sandbox-3",
    deviceId: "sandbox-iqoo-neo6-demo",
    latitude: 17.3921,
    longitude: 78.4775,
    accuracyMeters: 24,
    provider: "network",
    recordedAtEpochMs: now - 2_400_000,
  },
];

export const SANDBOX_INCIDENTS: SecurityIncident[] = [
  {
    incidentId: "inc-sandbox-1",
    deviceId: "sandbox-iqoo-neo6-demo",
    type: "FAILED_UNLOCK",
    severity: "HIGH",
    summary: "3 consecutive failed lock-screen attempts observed via DeviceAdminReceiver.",
    occurredAtEpochMs: now - 1_800_000,
    latitude: 17.3885,
    longitude: 78.4821,
  },
  {
    incidentId: "inc-sandbox-2",
    deviceId: "sandbox-iqoo-neo6-demo",
    type: "CHARGER_DISCONNECTED",
    severity: "MEDIUM",
    summary: "USB charger unplugged while DroidShield guard was armed.",
    occurredAtEpochMs: now - 5_400_000,
    latitude: 17.3921,
    longitude: 78.4775,
  },
];

export const SANDBOX_COMMANDS: RemoteCommandRecord[] = [
  {
    commandId: "cmd-sandbox-1",
    deviceId: "sandbox-iqoo-neo6-demo",
    commandType: "SYNC_LOCATION",
    status: "EXECUTED",
    nonce: "a91b2c3d4e5f67890123456789abcdef",
    issuedAtEpochMs: now - 300_000,
    expiresAtEpochMs: now + 300_000,
    executedAtEpochMs: now - 295_000,
    resultMessage: "Location synced cleanly.",
  },
];

export const SANDBOX_EVIDENCE: EvidenceRecord[] = [];

export const SANDBOX_AUDIT_LOGS: AuditLogEntry[] = [
  {
    id: "aud-sandbox-1",
    deviceId: "sandbox-iqoo-neo6-demo",
    action: "DEVICE_SYNCED",
    detail: "iQOO Neo 6 capability report synchronized (Sandbox Preview)",
    timestampEpochMs: now - 45_000,
  },
  {
    id: "aud-sandbox-2",
    deviceId: "sandbox-iqoo-neo6-demo",
    action: "COMMAND_EXECUTED",
    detail: "SYNC_LOCATION acknowledged with valid nonce",
    timestampEpochMs: now - 295_000,
  },
];
