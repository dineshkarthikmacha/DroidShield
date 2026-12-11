# DroidShield Architecture

## Overview

DroidShield is a three-component mobile anti-theft and device security platform:

1. **Android Application (`android/`)** — Multi-module Kotlin + Jetpack Compose + Material 3 app targeting Android 13 (with `minSdk = 23`, `targetSdk = 35`, `compileSdk = 36`).
2. **Firebase Cloud Backend (`backend/firebase/`)** — Firebase Authentication, Cloud Firestore, Firebase Storage, Firebase Cloud Messaging (FCM), Security Rules, and TypeScript Cloud Functions.
3. **SOC Owner Web Dashboard (`dashboard/`)** — React + TypeScript + Vite + Tailwind CSS + Leaflet dark SOC console for monitoring devices, viewing location history and authorized evidence, and issuing replay-protected remote commands.

## Android Module Graph

```
        :app (Compose UI, Navigation, MainActivity, Settings, Onboarding)
       /   |   \      \
      /    |    \      \
  :security :location :notifications :data
      \      |        /            /
       \     |       /            /
        ---> :core <--- (Domain models, Replay guard, OEM compatibility matrix)
```

- **`:core`**: Pure Kotlin/Android domain contracts (`DeviceRecord`, `SecurityIncident`, `LocationSample`, `RemoteCommand`, `ProtectionSettings`, `OemCapabilityStatus`), nonce/replay validation, and Funtouch OS 13 capability evaluation.
- **`:data`**: Firebase Auth, Firestore, Storage, and local persistence (`SharedPreferences` / encrypted-friendly local fallback) with explicit runtime detection of whether `google-services.json` is configured.
- **`:security`**:
  - `DroidShieldDeviceAdminReceiver` (`watch-login`, `force-lock`) for failed lock-screen PIN/password detection and supported remote locking (`DevicePolicyManager.lockNow()`).
  - `AntiTheftMonitorService` (foreground service) for accelerometer movement detection, high-volume alarm playback (`USAGE_ALARM`), and protection heartbeat.
  - `DeviceEventReceiver` for `BOOT_COMPLETED`, `ACTION_POWER_DISCONNECTED`, `ACTION_SHUTDOWN`, and SIM state change broadcasts.
  - `FuntouchCompatibilityInspector` for inspecting iQOO Neo 6 / Funtouch OS 13 background execution readiness.
  - `AuthorizedEvidenceCaptureActivity` for foreground-compliant CameraX / Camera2 evidence capture when Android permits.
- **`:location`**: Fused / platform location collector, last-known location, and timestamped location history sync.
- **`:notifications`**: Notification channels and `DroidShieldMessagingService` for FCM remote command wakeup and owner alerts.

## Data Flow

1. **Owner & Device Registration**: Owner signs in via Firebase Auth (`owners/{uid}`). Device registers under `devices/{deviceId}` with `ownerUid == uid`, device model, OS version, capability matrix, and FCM token.
2. **Event Detection & Evidence**: Suspicious events (failed unlock threshold via `DeviceAdminReceiver`, unauthorized motion while armed, charger unplug while armed, SIM change, shutdown broadcast) create `incidents/{incidentId}` and immutable `auditLogs/{logId}`.
3. **Location Reporting**: Authorized location updates write to `devices/{deviceId}/locations/{locationId}` and update `lastKnownLocation` on `devices/{deviceId}`.
4. **Remote Commands**: Owner dashboard writes/calls a command with a unique >=16-char `nonce` and `expiresAtEpochMs`. Firestore rules + Cloud Functions verify `ownerUid`, check `commandNonces/{nonce}` uniqueness, log to `auditLogs`, and dispatch high-priority FCM data messages to the device.
