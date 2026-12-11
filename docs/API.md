# DroidShield API & Data Contracts

## Firestore Collections

### `owners/{ownerUid}`
- `uid`: string (matches Firebase Auth UID)
- `email`: string
- `alertEmail`: string
- `emailAlertsEnabled`: boolean
- `pushAlertsEnabled`: boolean
- `alertFcmToken`: string (optional)
- `updatedAtEpochMs`: number

### `devices/{deviceId}`
- `deviceId`: string
- `ownerUid`: string
- `deviceName`: string (e.g. `"iQOO Neo 6"`)
- `manufacturer`: string
- `model`: string
- `osVersion`: string
- `funtouchVersion`: string
- `armed`: boolean
- `stolenMode`: boolean
- `alarmActive`: boolean
- `deviceAdminEnabled`: boolean
- `batteryUnrestricted`: boolean
- `fcmToken`: string (optional)
- `registrationNonce`: string (>= 16 chars)
- `lastKnownLocation`: `{ latitude, longitude, accuracyMeters, provider, recordedAtEpochMs }`
- `capabilities`: `Record<string, "SUPPORTED" | "REQUIRES_SETUP" | "UNSUPPORTED_BY_OS">`
- `lastSeenEpochMs`: number

### `devices/{deviceId}/locations/{locationId}`
- `locationId`: string
- `deviceId`: string
- `ownerUid`: string
- `latitude`: number
- `longitude`: number
- `accuracyMeters`: number
- `provider`: string
- `recordedAtEpochMs`: number

### `incidents/{incidentId}`
- `incidentId`: string
- `deviceId`: string
- `ownerUid`: string
- `type`: `"FAILED_UNLOCK" | "MOTION_DETECTED" | "CHARGER_DISCONNECTED" | "SIM_CHANGED" | "SHUTDOWN_SIGNAL" | "ALARM_TRIGGERED" | "PROTECTION_DISABLED" | "STOLEN_MODE"`
- `severity`: `"LOW" | "MEDIUM" | "HIGH" | "CRITICAL"`
- `summary`: string
- `occurredAtEpochMs`: number
- `latitude`: number (optional)
- `longitude`: number (optional)
- `evidenceId`: string (optional)

### `commands/{commandId}`
- `commandId`: string
- `deviceId`: string
- `ownerUid`: string
- `commandType`: `"ALARM_START" | "ALARM_STOP" | "LOCK_DEVICE" | "MARK_STOLEN" | "CLEAR_STOLEN" | "SYNC_LOCATION"`
- `status`: `"PENDING" | "DELIVERED" | "EXECUTED" | "REJECTED" | "FAILED"`
- `nonce`: string (>= 16 chars, recorded in `commandNonces/{nonce}`)
- `issuedAtEpochMs`: number
- `expiresAtEpochMs`: number
- `executedAtEpochMs`: number (optional)
- `resultMessage`: string (optional)

### `evidence/{evidenceId}`
- `evidenceId`: string
- `deviceId`: string
- `ownerUid`: string
- `incidentId`: string (optional)
- `storagePath`: string (`evidence/{ownerUid}/{deviceId}/{fileName}`)
- `mimeType`: string
- `capturedAtEpochMs`: number
- `authorizationNote`: string

### `auditLogs/{logId}` (immutable)
- `ownerUid`: string
- `deviceId`: string (optional)
- `action`: string
- `detail`: string (optional)
- `timestampEpochMs`: number
