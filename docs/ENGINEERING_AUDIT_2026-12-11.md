# DroidShield Engineering Completion Audit

**Audit date:** 2026-12-11  
**Audited ref:** `main` at commit `b000ef81a9a16d1ab316125af14fad5ad91dedf7`  
**Working branch:** `audit/engineering-completion`  
**Scope:** Android app, Firebase rules/functions, React dashboard, deployment configuration.

## Executive result

The repository is a single monorepo containing separate Android, Firebase backend, and web dashboard projects. The architecture is coherent, and the repository contains real implementations for authentication, device registration, Firestore telemetry, command issuance, location capture, evidence upload, FCM, and OS compatibility reporting.

**The application is not yet verified as end-to-end complete or deployment-ready.** Source inspection found one definite Firestore query/rules mismatch and several risks in command delivery and status reporting. The actual deployed Firebase project configuration and the runtime cause of the reported `PERMISSION_DENIED` cannot be established from committed source alone.

## Architecture and configuration findings

| Area | Source evidence | Finding | Status |
|---|---|---|---|
| Android package | `android/app/build.gradle.kts` | Application ID is `com.droidshield.app`; it matches the package documented in README and Firebase setup guide. | Verified in source |
| Android Firebase config | `android/app/build.gradle.kts`, README | Google Services plugin is applied only when `android/app/google-services.json` exists. That file is intentionally not committed. | Runtime config not verifiable |
| Web Firebase config | `dashboard/src/services/firebase.ts`, `dashboard/.env.example` | Web SDK requires `VITE_FIREBASE_*` variables. Missing values result in no Firebase app/db/auth and preview/sandbox behavior. | Source verified; deployed values not verifiable |
| Hosting | `backend/firebase/firebase.json` | Hosting serves `../../dashboard/dist`; Firestore and Storage rules and Functions are configured. | Source verified; deployed release not verified |
| Firestore rules | `backend/firebase/firestore.rules` | Owner-scoped rules are present, with default deny. | Static review only |
| Storage rules | `backend/firebase/storage.rules` | Evidence paths are scoped to authenticated owner UID and have a 10 MB limit and content-type checks. | Static review only |

## Confirmed defects fixed on this branch

### Owner profile read rule incorrectly referenced request.resource

**File:** `backend/firebase/firestore.rules`

The original `owners/{ownerUid}` rule grouped `read`, `create`, and `update` in one expression that referenced `request.resource.data.uid`. Firestore read requests do not provide `request.resource`, so owner profile reads could be denied even for the authenticated owner. The rule now separates read authorization (`request.auth.uid == ownerUid`) from create/update validation and preserves immutable UID ownership.

This is a confirmed rules defect that can cause owner-profile reads to return `PERMISSION_DENIED`. It does not prove this was the only cause of the reported device sync error.

### Firestore command-listener query omitted owner UID

**File:** `android/data/src/main/java/com/droidshield/data/cloud/FirebaseShieldClient.kt`

The command listener originally queried `commands` using only `deviceId` and status. The Firestore rule for reading a command requires `resource.data.ownerUid == request.auth.uid`. Firestore Security Rules are not post-query filters: a query must constrain results so every possible returned document satisfies the rule.

The listener now includes:

- `whereEqualTo("ownerUid", currentUserUid)`
- `whereEqualTo("deviceId", deviceId)`
- the existing pending/delivered status filter

This is a concrete fix for command-stream reads that can fail with `PERMISSION_DENIED`. It does **not** establish that this was the cause of the Settings screen's Sync Device error.

## Remaining findings and risks

### 1. Reported device-sync PERMISSION_DENIED — exact runtime cause unresolved

The Android `upsertDevice` writes `devices/{deviceId}`. Rules permit create only when the authenticated UID is the owner UID, the document ID matches `deviceId`, and `registrationNonce` is a string of at least 16 characters. Updates are allowed only when the existing document is already owned by the current UID and ownership remains unchanged.

Therefore a sync failure can occur if:
- the existing device document belongs to a different Firebase UID;
- the registration nonce is absent/too short;
- the APK is connected to a different Firebase project than the dashboard;
- the request is unauthenticated or the deployed rules differ from this repository.

Do not weaken rules to make the write pass. Confirm the failing document path and authenticated UID from Android Logcat/Firebase error details before changing policy.

### 2. Device registration and FCM token lifecycle

The app fetches an FCM token during device sync and stores refreshed tokens locally from `DroidShieldMessagingService.onNewToken`. A refreshed token is not immediately written to the cloud; it depends on a subsequent successful device sync. Ensure the foreground monitor/service runs a sync after token refresh or enqueue a retry after sign-in/network recovery.

The registration document uses `set(payload)`. Rules prevent a different owner from taking over an existing device record, which is correct. Do not change this to an ownership-overwriting merge.

### 3. Remote command delivery has two delivery paths

The Android monitor starts a Firestore command listener, while the FCM service also parses and validates remote command payloads. Both paths can observe the same command. The replay guard makes a nonce single-use locally, but the losing path can report the same command as rejected after the other path has already accepted it. This can produce misleading status/audit entries.

Before calling remote command delivery complete, implement a single atomic command-claim transition (transaction) shared by both delivery paths, or designate one transport as authoritative and use the other only as a wake-up signal. Execution must happen only after a successful claim. Keep nonce/expiry/device checks.

### 4. Command outcome semantics need tightening

The `SYNC_LOCATION` path reports `EXECUTED` after a location capture attempt without checking whether capture returned a valid sample or whether the cloud upload succeeded. The evidence path reports `EXECUTED` when a capture activity is launched, not when capture and evidence persistence have completed.

Use explicit outcomes such as `ACKNOWLEDGED`, `RUNNING`, `EXECUTED`, and `FAILED`, and mark `EXECUTED` only after the operation's required success condition has been met. Keep issued/delivered/acknowledged/executed timestamps distinct.

### 5. Cloud Function command issuer is not the dashboard's current path

`backend/firebase/functions/src/index.ts` provides an `issueRemoteCommand` callable that validates caller identity, device ownership, nonce and expiry, and writes a command/audit record. The dashboard's `dispatchReplayProtectedCommand` currently writes the nonce, command and audit documents directly from the client. Prefer the callable as the only command-issuance path so the server controls validation and command creation. Confirm Firebase Functions billing/plan requirements before enabling deployment.

### 6. Live location must distinguish current, stale and absent data

The Android collector validates coordinate ranges and records a timestamp. The dashboard can query location history. The UI must not infer a current location from a map's initial center or stale last-known coordinate. Show the source timestamp, accuracy, and a stale/unknown state. A map tile loading successfully is not evidence of a device location update.

### 7. OS compatibility

The manifest and compatibility matrix contain location, camera, foreground-service and device-admin capabilities. Funtouch battery/autostart behavior is OEM-dependent and must be validated on the actual iQOO device. Android cannot be assumed to allow a standard app to intercept the hardware power-off menu. Keep this explicitly unsupported unless OEM/device-owner provisioning is available.

## Security rules review

The current rules use owner UID checks and a default-deny catch-all. They should not be replaced with permissive rules. The command listener query fix above aligns the Android query with the existing read rule.

Before production deployment, test every permitted operation in the Firebase Emulator Suite, including:
- owner reads/writes only their own owner profile;
- owner can create a device with a valid registration nonce;
- a different UID cannot read, update, delete or claim that device;
- location writes require an owned parent device and valid coordinates;
- command reads require owner UID, and command creation requires an owned device, allowed command type, pending status, valid nonce/expiry and unused nonce;
- command nonce documents cannot be modified or deleted;
- evidence Storage paths cannot be accessed across owner UIDs;
- all unmatched collections and paths remain denied.

The current source rules are in `backend/firebase/firestore.rules` and `backend/firebase/storage.rules`. Do not deploy rule changes without emulator tests against the actual app's collection paths and field shapes.

## Test execution status

No Android SDK/device, Firebase Emulator credentials/project configuration, or deployed runtime logs were available during this repository-only audit. Therefore the following are **not claimed as passed**:

| Test | Status |
|---|---|
| Android unit/instrumentation test suite | Not run in this audit |
| Cloud Functions build/tests | Not run in this audit |
| Dashboard tests/build | Not run in this audit |
| Firebase Emulator rules tests | Not present/ not run |
| Authentication against deployed project | Not run |
| Device registration on enrolled iQOO | Not run |
| Cloud sync and Firestore authorization | Not run |
| FCM delivery and command acknowledgement | Not run |
| Location upload and live dashboard update | Not run |
| Evidence capture/upload | Not run |
| Background execution after process/app restart | Not run |
| Network-loss recovery | Not run |

## Required Firebase configuration checklist

1. Confirm the Firebase project ID in Firebase Console.
2. Download the Android config for package `com.droidshield.app` and place it at `android/app/google-services.json` locally; never commit it.
3. Register a Web app in the same Firebase project and set all `VITE_FIREBASE_*` values in the dashboard build environment.
4. Verify Android and web project IDs, Auth domain, storage bucket and sender ID refer to the same project.
5. Enable Email/Password and any other sign-in providers actually used.
6. Verify the exact signed-in UID is the same owner UID in both clients.
7. Deploy the repository's Firestore and Storage rules only after Emulator Suite tests.
8. Confirm the Hosting site/project association and that the deployed build was built with the intended environment variables.
9. Configure FCM and deploy Cloud Functions only after reviewing their runtime, billing plan and authorization behavior.
10. Never paste service-account private keys, passwords, refresh tokens or FCM server credentials into GitHub or chat.

## Deployment readiness

**Not production-ready / not yet demonstrated end-to-end.**

The codebase has substantial feature implementation, but the following are release blockers:
- determine the precise device-sync permission failure from runtime logs and actual Firebase project configuration;
- add automated Firestore/Storage rules tests;
- make FCM and Firestore command delivery idempotent with an atomic claim;
- ensure command success states reflect completed operations rather than attempted/started actions;
- execute Android, Functions and dashboard CI/build/test suites;
- validate location freshness, evidence flow and background behavior on the target iQOO/Funtouch device;
- verify the deployed Hosting build uses the intended Firebase project configuration.

This report intentionally distinguishes source inspection from runtime verification. No test result is represented as successful unless it was actually executed.
