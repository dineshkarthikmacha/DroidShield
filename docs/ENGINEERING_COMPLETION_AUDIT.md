# Engineering Completion Audit: Phase 1 (Firestore rules and automated tests)

Baseline: `origin/fix/android-build` @ `2c7a013`. Working branch: `phase1/firestore-rules-tests`.
Rules have **not** been deployed. No production Firebase data was touched. Tests use the demo project `demo-droidshield`.

## Test execution status

| Check | Result |
|---|---|
| Firestore emulator rules suite (95 tests) | **NOT EXECUTED.** The sandbox cannot download the emulator jar (`storage.googleapis.com` is blocked) and has no GitHub credentials to push or dispatch Actions. |
| Typecheck of the rules suite (`tsc --noEmit`) | Passed |
| Workflow YAML / `firebase.json` parse | Passed |
| Harness sanity: suite with no emulator | Fails (96 entries failed, 0 passed) and the summarizer exits 1, so a missing emulator cannot be reported as success |

Replace this table with the real CI numbers once `Firestore Rules Tests` has run. Until then no claim is made that the rules pass the tests.

## Provenance note

`project-blueprint.patch`, `audit-doc.patch` and `rules-tests-and-tightening.patch`, and the previously described 35 rules tests, were not available to the Phase 1 session (nothing in the uploads, nothing on any remote branch). The baseline contained no rules tests, no emulator workflow and no audit doc. The suite here was written from scratch against observed client behavior; it is not a reconciliation of those patches. Review it against the originals if they exist elsewhere.

## Evidence ownership vulnerability (fixed in rules, unverified by emulator)

Before: `evidence` create only checked `storagePath is string`; `update, delete` required only that the existing doc belong to the caller, with no immutability. A signed-in owner could:
1. create metadata whose `storagePath` points into another user's namespace (`evidence/{otherUid}/...`);
2. rewrite `ownerUid`, `deviceId`, `storagePath` or `capturedAtEpochMs` on an existing record, including handing a record to another account;
3. delete evidence records.

Storage rules already restrict file access to `evidence/{uid}/{deviceId}/{file}`, so cross-user file reads were blocked there; the exposure was metadata integrity and chain of custody.

After: create requires `evidenceId == doc id`, device ownership, and `storagePath` to split into exactly `evidence/{callerUid}/{deviceId}/{non-empty name}` (segment comparison, not regex). Update keeps `ownerUid`, `deviceId`, `evidenceId`, `storagePath`, `capturedAtEpochMs` unchanged. Delete is denied.

## Other rule changes

- `devices` update: `ownerUid` and `deviceId` immutable (previously implied by equality checks; now explicit).
- `incidents` update: `ownerUid`, `deviceId`, `incidentId`, `occurredAtEpochMs` immutable.
- `auditLogs` create: keys limited to `ownerUid, deviceId, action, detail, timestampEpochMs`.

## Compatibility with actual client writes (from source)

- Android uses `set()` for devices, incidents, evidence and audit logs. A retry on an existing doc is evaluated as an `update`, so evidence/incident updates remain allowed with identical immutable fields. Audit-log retries on an existing id are rejected (append-only); confirm this is acceptable for the sync queue.
- Android evidence path `evidence/$uid/$deviceId/$fileName` matches the new rule. Android audit payload keys match the new allow-list.
- The dashboard only writes `owners` (merge). It never writes devices, incidents, evidence or audit logs.
- **Behavior change to confirm:** evidence delete is now denied for all clients. No client currently deletes evidence.
- Cloud Functions use the Admin SDK and bypass rules, so they are unaffected.

## Remaining security gaps

1. Evidence upload ordering: Storage upload occurs before the Firestore doc; orphaned files are possible. Storage rules were not modified or tested in this phase (no Storage emulator tests).
2. Incident `type`, `severity`, `summary`, status and evidence refs remain owner-mutable after creation. A thief holding the owner's credentials can rewrite history.
3. `auditLogs` are client-writable, so they are not tamper-proof evidence. Audit `deviceId` is not checked for ownership. Authoritative audit entries should come only from Cloud Functions.
4. `deviceId` squatting: any signed-in user can pre-create an unused `deviceId` and its `registrationNonce`. IDs should be high-entropy; consider validating format.
5. Owner-mutable device fields (`fcmToken`, `armed`, `registrationNonce`, etc.) are not individually validated; `registrationNonce` is not used by server enrollment logic.
6. `owners.alertEmail` is owner-writable with no verification of address ownership.
7. Tests cover the emulator-evaluated rules only once CI runs; `get()`/`exists()` limits and rule-evaluation edge cases (for example null `resource` reads) rely on emulator behavior not yet observed.
