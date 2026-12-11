# DroidShield Requirements & Feature Matrix

## Functional Requirements

1. **Android App (`android/`)**
   - Owner sign-in / registration (Firebase Auth when configured, explicit local configuration state otherwise).
   - Device registration with unique installation ID, model, Android/Funtouch OS info, and capability report.
   - Interactive permission & Funtouch OS 13 onboarding checklist.
   - Anti-theft protection dashboard (Arm/Disarm, Alarm trigger/stop, Motion guard, Charger-unplug guard, Failed-unlock counter, Stolen mode status).
   - Audible alarm engine overriding media/ringer silence via `USAGE_ALARM` (respecting user stop/owner auth).
   - Location collector (last-known location + timestamped history).
   - Authorized camera evidence capture (only when foreground-permitted by Android 13).
   - FCM high-priority remote command receiver with replay protection.
   - Owner-controlled protection settings & notification toggles.

2. **Cloud Backend (`backend/firebase/`)**
   - Firebase Authentication, Cloud Firestore, Firebase Storage, Firebase Cloud Messaging.
   - Owner-only Firestore & Storage security rules.
   - Replay-protected remote command issuing (`commandNonces` + TTL expiry).
   - Immutable `auditLogs`.
   - Verified-owner push and optional SMTP email notifications.

3. **Owner Web Dashboard (`dashboard/`)**
   - Dark SOC-inspired UI built with React, TypeScript, Vite, Tailwind CSS, and Leaflet.
   - Pages: Login, Overview, Registered Devices, Live Location, Incident History, Security Events, Evidence Management, Remote Device Controls, Account Settings.
   - Supports both live Firebase mode (via `.env` config) and an explicit clearly-labeled Demo Sandbox Mode when Firebase web env vars are not yet supplied (never disguising demo data as live telemetry).

## Budget Constraint

- Target initial development cost: **₹0**.
- Uses free open-source tooling (Kotlin, Jetpack Compose, React, Vite, Tailwind, Leaflet, OpenStreetMap tiles) and Firebase Spark free tier for Auth, Firestore, Storage, Hosting, and FCM.
- Note on Firebase Cloud Functions: Deploying Cloud Functions v2 in production requires the Firebase Blaze plan (pay-as-you-go with free monthly invocations quota). All core Firestore + Auth + Storage + Dashboard + Android direct-sync flows work on the ₹0 Spark plan; Cloud Functions source and tests are included and verified locally for when/if Blaze or local emulators are used.
