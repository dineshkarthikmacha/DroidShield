# DroidShield Testing & Verification Report

## Executed Automated Verification

### 1. Android Multi-Module Build & Unit Tests
- Command: `.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon` (from `android/`)
- Result: **PASSED** (`BUILD SUCCESSFUL`, 220 actionable tasks executed)
- APK Generated: `android/app/build/outputs/apk/debug/app-debug.apk` (`23,045,782` bytes)
- Unit Test Results:
  - `:core` — 3 passed, 0 failed, 0 skipped
  - `:data` — 2 passed, 0 failed, 0 skipped
  - `:location` — 1 passed, 0 failed, 0 skipped
  - `:security` — 2 passed, 0 failed, 0 skipped
  - `:app` — 1 passed, 0 failed, 0 skipped
  - **Total Android JVM Unit Tests**: **9 passed, 0 failed, 0 skipped**

### 2. Firebase Cloud Functions (`backend/firebase/functions`)
- Commands: `npm run build` (`tsc`) and `npm test`
- Result: **PASSED** — TypeScript build clean; **7 passed, 0 failed, 0 skipped**

### 3. SOC Owner Web Dashboard (`dashboard`)
- Commands: `npm test` and `npm run build` (`tsc -b && vite build`)
- Result: **PASSED** — **2 passed, 0 failed, 0 skipped**; production bundle built into `dashboard/dist/`

## Primary Target Hardware Status (iQOO Neo 6 / Funtouch OS 13)

- **ADB Status**: `adb devices` reported 0 attached devices during this build session, so physical device installation, `connectedDebugAndroidTest`, live GPS fix accuracy, reboot Autostart survival, and iQOO Neo 6 lock-screen PIN callback hardware verification have **not** been executed yet.
- **Firebase Cloud Config**: `google-services.json` and `dashboard/.env` are intentionally excluded from Git; live end-to-end cloud roundtrips require adding your Firebase project configuration per [FIREBASE_SETUP.md](FIREBASE_SETUP.md).

## Known Limitations & Honest OS Constraints

- Standard non-Device-Owner apps on Android 13 cannot block the hardware power-off menu; `ACTION_SHUTDOWN` is logged best-effort only.
- Android 13 blocks starting a `camera` foreground service from the background; camera evidence capture uses an authorized foreground `Activity` (`AuthorizedEvidenceCaptureActivity`).
- Production deployment of Firebase Cloud Functions v2 requires the Firebase Blaze plan (within free invocation quotas), while Auth, Firestore, Storage, FCM, Android, and Dashboard run on the ₹0 Spark plan.
