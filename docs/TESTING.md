# DroidShield Testing & Verification Report

## Executed Automated Verification

### 1. Android Multi-Module Build & Unit Tests
- Command: `.\gradlew.bat testDebugUnitTest assembleDebug connectedDebugAndroidTest --no-daemon` (from `android/`)
- Result: **PASSED** (`BUILD SUCCESSFUL` in `1m 36s`)
- APK Generated: `android/app/build/outputs/apk/debug/app-debug.apk` (`23,733,060` bytes)
- Unit Test Results:
  - `:core` — 5 passed, 0 failed, 0 skipped (Replay guard, TTL/device validation, Funtouch compatibility, and `ProtectionPosture` state rules)
  - `:data` — 2 passed, 0 failed, 0 skipped (SHA-256 PIN hashing, cryptographic nonce length)
  - `:location` — 1 passed, 0 failed, 0 skipped (Coordinate validation)
  - `:security` — 2 passed, 0 failed, 0 skipped (Accelerometer motion delta math)
  - `:app` — 1 passed, 0 failed, 0 skipped (`WelcomeMessageTest`)
  - **Total Android JVM Unit Tests**: **11 passed, 0 failed, 0 skipped**

### 2. Hardware & Instrumentation Tests on iQOO Neo 6 (`I2202`)
- **Detected Device via ADB**: `10BCA12EJ6000EE` (`vivo I2202`, Android `14` / API `34`, `ro.vivo.os.version=5.0`, build `PD2199F_EX_A_14.2.15.3.W30.V000L1`, display `1080x2400`)
- **Instrumentation Suite (`:app:connectedDebugAndroidTest`)**: **3 passed, 0 failed, 0 skipped**:
  1. `mainActivityLaunchesCleanly` — Verified Compose UI launch on `I2202 - 14`.
  2. `deviceInspectorReadsRealHardwareAndHonestPosture` — Verified real battery capacity reading (`65%`, `38.5°C`), OS/OEM metadata, and confirmed `ProtectionPosture` never reports `MONITORING` when prerequisites are missing.
  3. `incidentEnginePersistsIncidentFields` — Verified Direct-Boot-safe `LocalShieldStore` (`createDeviceProtectedStorageContext`) persists incidents even when user 0 is `RUNNING_LOCKED`.
- **Visual & Runtime Checks on Device**:
  - Verified all 5 redesigned SOC screens (`Home`, `Device`, `Incidents`, `Location`, `Settings`) render cleanly on `1080x2400` without gesture-bar or status-bar overlap.
  - Verified real system state detection: Device screen displayed `65%` charging battery, `38.5°C` thermal sensor, `45% READY` when core permissions were granted, and `Location` screen detected system `location_mode=0` (Location Services off) with a direct settings launcher.
  - **Direct Boot Fix Verified**: Switching `LocalShieldStore` to `createDeviceProtectedStorageContext` resolved `IllegalStateException: SharedPreferences in credential encrypted storage are not available until after user (id 0) is unlocked` observed during locked-user testing.

### 3. Firebase Cloud Functions (`backend/firebase/functions`)
- Commands: `npm run build` (`tsc`) and `npm test`
- Result: **PASSED** — TypeScript build clean; **7 passed, 0 failed, 0 skipped**

### 4. SOC Owner Web Dashboard (`dashboard`)
- Commands: `npm test` and `npm run build` (`tsc -b && vite build`)
- Result: **PASSED** — **2 passed, 0 failed, 0 skipped**; production bundle built into `dashboard/dist/`

## Remaining Manual / Cloud Setup Items

- **On-Device Owner Actions**: Enable Device Administrator, Background Location (*Allow all the time*), Battery **Unrestricted**, and Funtouch **Autostart** / **High background power consumption** in the **Device** tab, and turn **ON** Device Location Services for live GPS fixes.
- **Firebase Cloud Config**: Supply `android/app/google-services.json` and `dashboard/.env` per [FIREBASE_SETUP.md](FIREBASE_SETUP.md) to activate live cloud sync, FCM remote commands, and owner dashboard telemetry.
- **Known Android OS Restrictions**:
  - Normal non-Device-Owner apps cannot intercept the hardware power-off menu (`ACTION_SHUTDOWN` logs best-effort timestamp only).
  - Android 13/14 blocks background `camera` foreground service starts and displays a privacy indicator; camera capture runs only inside an authorized foreground session (`AuthorizedEvidenceCaptureActivity`).
