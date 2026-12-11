# DroidShield Security Model

## Threat Model & Controls

1. **Owner-Only Access Control**
   - Every Firestore document carries `ownerUid`.
   - `firestore.rules` enforces `request.auth != null && request.auth.uid == ownerUid` on all reads and writes.
   - `devices/{deviceId}` subcollections (`locations`) and top-level `incidents`, `commands`, and `evidence` verify ownership via `get(/databases/$(database)/documents/devices/$(deviceId)).data.ownerUid == request.auth.uid`.
   - `storage.rules` scopes all evidence uploads to `evidence/{ownerUid}/{deviceId}/{fileName}` with a 10 MB size ceiling and `image/*` or `application/json` content-type validation.

2. **Remote Command Replay Protection**
   - Every remote command requires a cryptographically random `nonce` (minimum 16 characters), `issuedAtEpochMs`, and `expiresAtEpochMs`.
   - Both `firestore.rules` and Cloud Function `issueRemoteCommand` check `commandNonces/{nonce}` for prior use.
   - On Android (`CommandReplayGuard`), processed nonces and expired timestamps (`now > expiresAtEpochMs` or clock skew > 120s) are rejected before executing any action (`ALARM_START`, `ALARM_STOP`, `LOCK_DEVICE`, `MARK_STOLEN`, `CLEAR_STOLEN`, `SYNC_LOCATION`).

3. **Immutable Audit Trail**
   - `auditLogs/{logId}` allows `create` by the authenticated owner/device and forbids `update` and `delete`.

4. **Safe Alerting**
   - Email alerts are only sent to `ownerEmail` when `emailVerified == true` and `targetEmail == ownerEmail`.
   - Email notifications never include raw Firebase Storage download URLs or unauthenticated media links.

5. **Secret Hygiene**
   - `.gitignore` excludes `google-services.json`, `*service-account*.json`, `.env`, `.env.*`, `local.properties`, `*.jks`, `*.keystore`, and `keystore.properties`.
   - Android Gradle applies `com.google.gms.google-services` only if `android/app/google-services.json` is present locally, keeping secrets out of GitHub.

## Android 13 Platform Honesty (No Fake Protection)

- **Shutdown Menu Protection**: Standard non-root Android apps cannot block the hardware power button or system power-off menu. DroidShield listens for `ACTION_SHUTDOWN` to record a last-gasp incident timestamp where OS timing permits, and surfaces Device Owner provisioning requirements in the UI.
- **Failed Lock-Screen Authentication**: Supported via `DevicePolicyManager` + `DeviceAdminReceiver` with `<watch-login />`. If Device Admin is not enabled by the owner, DroidShield reports `NOT_CONFIGURED` rather than simulating detection.
- **Silent Camera Capture**: Android 12/13 blocks starting a `camera` foreground service from the background (`ForegroundServiceStartNotAllowedException`) and displays a green privacy indicator dot whenever the camera is active. DroidShield only captures camera evidence when foreground-eligible or inside an authorized foreground capture activity/service, and clearly marks `UNSUPPORTED_IN_BACKGROUND` otherwise.
