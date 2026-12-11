# DroidShield

**DroidShield** is an integrated Android anti-theft and mobile security platform built for **Android 13 / Funtouch OS 13** (primary target hardware: **iQOO Neo 6**), backed by **Firebase** and a dark SOC-inspired **React + TypeScript + Leaflet** owner dashboard.

## Repository Structure

```
DroidShield/
  android/                  # Multi-module Kotlin + Jetpack Compose + Material 3 Android app
    app/                    # Compose UI, navigation, MainActivity, ViewModel
    core/                   # Domain models, replay guard, Funtouch OS 13 compatibility matrix
    data/                   # Local persistent store + Firebase Auth/Firestore/Storage/FCM client
    security/               # DeviceAdminReceiver, AntiTheftMonitorService, Alarm, CameraX capture
    location/               # FusedLocationProvider + LocationManager collector
    notifications/          # Notification channels + FirebaseMessagingService
  backend/
    firebase/               # firestore.rules, storage.rules, indexes, TypeScript Cloud Functions
  dashboard/                # React + TypeScript + Vite + Tailwind + Leaflet SOC Owner Dashboard
  docs/                     # Architecture, Security, API, iQOO Neo 6 Compatibility, Firebase & Testing docs
  .github/workflows/ci.yml  # Automated CI for Android, Cloud Functions, and Dashboard
```

## Quick Start

### 1. Build the Android APK (Windows 11)
```powershell
cd android
# Ensure android/local.properties points sdk.dir to your Android SDK
.\gradlew.bat testDebugUnitTest assembleDebug
```
Debug APK output: `android/app/build/outputs/apk/debug/app-debug.apk`

To enable live Firebase sync on Android, download `google-services.json` from your Firebase project (`com.droidshield.app`) and place it at `android/app/google-services.json` (gitignored).

### 2. Run the SOC Owner Dashboard
```powershell
cd dashboard
npm install
npm test
npm run build
npm run dev
```
Copy `dashboard/.env.example` to `dashboard/.env` with your Firebase Web config to connect live owner authentication and device telemetry. Without `.env`, the dashboard launches in an explicit **Sandbox Preview Mode**.

### 3. Verify & Deploy Firebase Backend
```powershell
cd backend/firebase/functions
npm install
npm run build
npm test
```
Deploy Firestore & Storage rules on the Firebase Spark (₹0) free tier using `docs/FIREBASE_SETUP.md`.

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [Requirements & Budget](docs/REQUIREMENTS.md)
- [Security Model & Android 13 Honesty](docs/SECURITY.md)
- [API & Firestore Schema](docs/API.md)
- [iQOO Neo 6 & Funtouch OS 13 Compatibility](docs/IQOO_NEO6_COMPATIBILITY.md)
- [Firebase Setup Guide](docs/FIREBASE_SETUP.md)
- [Testing Report](docs/TESTING.md)
