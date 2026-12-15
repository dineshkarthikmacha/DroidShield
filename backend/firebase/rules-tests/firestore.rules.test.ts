// Firestore security rules tests. Payload shapes mirror what the Android client
// (FirebaseShieldClient.kt) and the dashboard (services/firebase.ts) actually write.
import { after, before, beforeEach, describe, it as nodeIt } from "node:test";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
  type RulesTestEnvironment,
} from "@firebase/rules-unit-testing";
import { collectionGroup, deleteDoc, doc, getDoc, getDocs, query, setDoc, updateDoc, collection, where } from "firebase/firestore";

const here = dirname(fileURLToPath(import.meta.url));
let env: RulesTestEnvironment;

// Wrap so assertion helpers that resolve to a value still satisfy node:test's Promise<void>.
const it = (name: string, fn: () => Promise<unknown>) => nodeIt(name, async () => { await fn(); });

const NONCE = "0123456789abcdef0123"; // >= 16 chars

before(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-droidshield",
    firestore: { rules: readFileSync(join(here, "..", "firestore.rules"), "utf8") },
  });
});
after(async () => {
  await env.cleanup();
});

const alice = () => env.authenticatedContext("alice").firestore();
const bob = () => env.authenticatedContext("bob").firestore();
const anon = () => env.unauthenticatedContext().firestore();

function deviceDoc(ownerUid: string, deviceId: string) {
  return {
    deviceId, ownerUid, ownerEmail: `${ownerUid}@example.com`, deviceName: "Phone", manufacturer: "vivo",
    model: "iQOO Neo 6", osVersion: "14", funtouchVersion: "15", armed: true, stolenMode: false,
    alarmActive: false, deviceAdminEnabled: true, batteryUnrestricted: true, failedUnlockCount: 0,
    fcmToken: "tok", registrationNonce: NONCE, capabilities: { camera: "ACTIVE" }, lastSeenEpochMs: 1,
  };
}
function incidentDoc(ownerUid: string, deviceId: string, id = "inc-1") {
  return {
    incidentId: id, deviceId, ownerUid, type: "WRONG_PIN", severity: "HIGH", summary: "s",
    occurredAtEpochMs: 1000, latitude: null, longitude: null, evidenceId: null, evidenceRefs: [],
    processingStatus: "NEW",
  };
}
function evidenceDoc(ownerUid: string, deviceId: string, id = "ev-1", path?: string) {
  return {
    evidenceId: id, deviceId, ownerUid, incidentId: null,
    storagePath: path ?? `evidence/${ownerUid}/${deviceId}/photo.jpg`,
    mimeType: "image/jpeg", capturedAtEpochMs: 5000, authorizationNote: "owner authorized",
  };
}
function auditDoc(ownerUid: string, deviceId: string) {
  return { ownerUid, deviceId, action: "ARMED", detail: "d", timestampEpochMs: 42 };
}
function locationDoc(ownerUid: string, deviceId: string, id = "loc-1") {
  return {
    locationId: id, deviceId, ownerUid, latitude: 17.4, longitude: 78.4, accuracyMeters: 5,
    provider: "gps", recordedAtEpochMs: 10,
  };
}

beforeEach(async () => {
  await env.clearFirestore();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await setDoc(doc(db, "owners/alice"), { uid: "alice", email: "a@example.com" });
    await setDoc(doc(db, "owners/bob"), { uid: "bob", email: "b@example.com" });
    await setDoc(doc(db, "devices/dev-a"), deviceDoc("alice", "dev-a"));
    await setDoc(doc(db, "devices/dev-b"), deviceDoc("bob", "dev-b"));
    await setDoc(doc(db, "devices/dev-a/locations/loc-seed"), locationDoc("alice", "dev-a", "loc-seed"));
    await setDoc(doc(db, "incidents/inc-seed"), incidentDoc("alice", "dev-a", "inc-seed"));
    await setDoc(doc(db, "evidence/ev-seed"), evidenceDoc("alice", "dev-a", "ev-seed"));
    await setDoc(doc(db, "auditLogs/log-seed"), auditDoc("alice", "dev-a"));
    await setDoc(doc(db, "commands/cmd-seed"), { ownerUid: "alice", deviceId: "dev-a", status: "PENDING" });
    await setDoc(doc(db, "commandNonces/n-seed"), { ownerUid: "alice" });
    await setDoc(doc(db, "deviceKeys/dev-a"), { ownerUid: "alice", publicKeySpkiB64: "x", revoked: false });
  });
});

describe("owners", () => {
  it("owner reads own profile", () => assertSucceeds(getDoc(doc(alice(), "owners/alice"))));
  it("other user cannot read a profile", () => assertFails(getDoc(doc(bob(), "owners/alice"))));
  it("unauthenticated cannot read a profile", () => assertFails(getDoc(doc(anon(), "owners/alice"))));
  it("owner can create own profile (registration payload)", async () => {
    await assertSucceeds(setDoc(doc(env.authenticatedContext("carol").firestore(), "owners/carol"), {
      uid: "carol", email: "c@example.com", alertEmail: "c@example.com", emailAlertsEnabled: false,
      pushAlertsEnabled: true, updatedAtEpochMs: 1,
    }));
  });
  it("cannot create a profile under another uid", () =>
    assertFails(setDoc(doc(bob(), "owners/mallory"), { uid: "mallory" })));
  it("cannot create own profile with spoofed uid field", () =>
    assertFails(setDoc(doc(env.authenticatedContext("carol").firestore(), "owners/carol"), { uid: "alice" })));
  it("owner can merge-update preferences (dashboard payload)", () =>
    assertSucceeds(setDoc(doc(alice(), "owners/alice"), { uid: "alice", pushAlertsEnabled: false, updatedAtEpochMs: 2 }, { merge: true })));
  it("cannot change profile uid field", () => assertFails(updateDoc(doc(alice(), "owners/alice"), { uid: "bob" })));
  it("other user cannot update a profile", () => assertFails(updateDoc(doc(bob(), "owners/alice"), { alertEmail: "evil@example.com" })));
  it("profiles cannot be deleted", () => assertFails(deleteDoc(doc(alice(), "owners/alice"))));
});

describe("devices", () => {
  it("owner reads own device", () => assertSucceeds(getDoc(doc(alice(), "devices/dev-a"))));
  it("other user cannot read a device", () => assertFails(getDoc(doc(bob(), "devices/dev-a"))));
  it("unauthenticated cannot read a device", () => assertFails(getDoc(doc(anon(), "devices/dev-a"))));
  it("owner can list own devices by ownerUid (dashboard query)", () =>
    assertSucceeds(getDocs(query(collection(alice(), "devices"), where("ownerUid", "==", "alice")))));
  it("unfiltered device listing is denied", () => assertFails(getDocs(collection(alice(), "devices"))));
  it("owner registers a new device", () => assertSucceeds(setDoc(doc(alice(), "devices/dev-new"), deviceDoc("alice", "dev-new"))));
  it("registration requires a >=16 char nonce", () =>
    assertFails(setDoc(doc(alice(), "devices/dev-new"), { ...deviceDoc("alice", "dev-new"), registrationNonce: "short" })));
  it("cannot register a device owned by someone else", () =>
    assertFails(setDoc(doc(alice(), "devices/dev-new"), deviceDoc("bob", "dev-new"))));
  it("registration deviceId field must match the document id", () =>
    assertFails(setDoc(doc(alice(), "devices/dev-new"), deviceDoc("alice", "other-id"))));
  it("owner re-registers the same device (Android set() on existing doc)", () =>
    assertSucceeds(setDoc(doc(alice(), "devices/dev-a"), { ...deviceDoc("alice", "dev-a"), lastSeenEpochMs: 99 })));
  it("owner updates lastKnownLocation/lastSeen (Android pushLocation)", () =>
    assertSucceeds(updateDoc(doc(alice(), "devices/dev-a"), { lastKnownLocation: locationDoc("alice", "dev-a"), lastSeenEpochMs: 10 })));
  it("TAKEOVER: other user cannot overwrite an existing device via set()", () =>
    assertFails(setDoc(doc(bob(), "devices/dev-a"), deviceDoc("bob", "dev-a"))));
  it("TAKEOVER: other user cannot update an existing device", () =>
    assertFails(updateDoc(doc(bob(), "devices/dev-a"), { armed: false })));
  it("TAKEOVER: owner cannot transfer a device by changing ownerUid", () =>
    assertFails(updateDoc(doc(alice(), "devices/dev-a"), { ownerUid: "bob" })));
  it("owner cannot change the deviceId field", () =>
    assertFails(updateDoc(doc(alice(), "devices/dev-a"), { deviceId: "dev-x" })));
  it("other user cannot delete a device", () => assertFails(deleteDoc(doc(bob(), "devices/dev-a"))));
  it("owner can delete own device", () => assertSucceeds(deleteDoc(doc(alice(), "devices/dev-a"))));
});

describe("device locations", () => {
  it("owner creates a location (Android pushLocation payload)", () =>
    assertSucceeds(setDoc(doc(alice(), "devices/dev-a/locations/loc-1"), locationDoc("alice", "dev-a"))));
  it("other user cannot write into someone else's device history", () =>
    assertFails(setDoc(doc(bob(), "devices/dev-a/locations/loc-1"), locationDoc("bob", "dev-a"))));
  it("ownerUid must match the caller", () =>
    assertFails(setDoc(doc(alice(), "devices/dev-a/locations/loc-1"), locationDoc("bob", "dev-a"))));
  it("rejects out-of-range coordinates", () =>
    assertFails(setDoc(doc(alice(), "devices/dev-a/locations/loc-1"), { ...locationDoc("alice", "dev-a"), latitude: 91 })));
  it("rejects non-numeric coordinates", () =>
    assertFails(setDoc(doc(alice(), "devices/dev-a/locations/loc-1"), { ...locationDoc("alice", "dev-a"), longitude: "78" })));
  it("owner reads location history", () => assertSucceeds(getDoc(doc(alice(), "devices/dev-a/locations/loc-seed"))));
  it("other user cannot read location history", () => assertFails(getDoc(doc(bob(), "devices/dev-a/locations/loc-seed"))));
  it("locations are immutable", () => assertFails(updateDoc(doc(alice(), "devices/dev-a/locations/loc-seed"), { latitude: 1 })));
  it("locations cannot be deleted", () => assertFails(deleteDoc(doc(alice(), "devices/dev-a/locations/loc-seed"))));
});

describe("incidents", () => {
  it("owner creates an incident (Android payload)", () =>
    assertSucceeds(setDoc(doc(alice(), "incidents/inc-1"), incidentDoc("alice", "dev-a"))));
  it("cannot file an incident against another user's device", () =>
    assertFails(setDoc(doc(alice(), "incidents/inc-1"), incidentDoc("alice", "dev-b"))));
  it("cannot create an incident with spoofed ownerUid", () =>
    assertFails(setDoc(doc(alice(), "incidents/inc-1"), incidentDoc("bob", "dev-a"))));
  it("owner reads own incident", () => assertSucceeds(getDoc(doc(alice(), "incidents/inc-seed"))));
  it("other user cannot read an incident", () => assertFails(getDoc(doc(bob(), "incidents/inc-seed"))));
  it("owner updates processing status (Android retry)", () =>
    assertSucceeds(updateDoc(doc(alice(), "incidents/inc-seed"), { processingStatus: "PROCESSED" })));
  it("other user cannot update an incident", () =>
    assertFails(updateDoc(doc(bob(), "incidents/inc-seed"), { processingStatus: "PROCESSED" })));
  it("cannot reassign an incident to another owner", () =>
    assertFails(updateDoc(doc(alice(), "incidents/inc-seed"), { ownerUid: "bob" })));
  it("cannot re-point an incident at another device", () =>
    assertFails(updateDoc(doc(alice(), "incidents/inc-seed"), { deviceId: "dev-b" })));
  it("cannot rewrite the incident timestamp", () =>
    assertFails(updateDoc(doc(alice(), "incidents/inc-seed"), { occurredAtEpochMs: 1 })));
  it("incidents cannot be deleted", () => assertFails(deleteDoc(doc(alice(), "incidents/inc-seed"))));
});

describe("commands, nonces and device keys (server-only)", () => {
  it("owner reads own command", () => assertSucceeds(getDoc(doc(alice(), "commands/cmd-seed"))));
  it("other user cannot read a command", () => assertFails(getDoc(doc(bob(), "commands/cmd-seed"))));
  it("owner can query own device's commands (Android listener shape)", () =>
    assertSucceeds(getDocs(query(collection(alice(), "commands"), where("ownerUid", "==", "alice"), where("deviceId", "==", "dev-a")))));
  it("clients cannot create commands", () =>
    assertFails(setDoc(doc(alice(), "commands/cmd-new"), { ownerUid: "alice", deviceId: "dev-a", status: "PENDING" })));
  it("clients cannot update commands", () => assertFails(updateDoc(doc(alice(), "commands/cmd-seed"), { status: "COMPLETED" })));
  it("clients cannot delete commands", () => assertFails(deleteDoc(doc(alice(), "commands/cmd-seed"))));
  it("clients cannot write the nonce ledger", () => assertFails(setDoc(doc(alice(), "commandNonces/n-new"), { ownerUid: "alice" })));
  it("other user cannot read the nonce ledger", () => assertFails(getDoc(doc(bob(), "commandNonces/n-seed"))));
  it("device keys are not readable by their owner", () => assertFails(getDoc(doc(alice(), "deviceKeys/dev-a"))));
  it("device keys are not writable by their owner", () =>
    assertFails(setDoc(doc(alice(), "deviceKeys/dev-a"), { ownerUid: "alice", publicKeySpkiB64: "mine", revoked: false })));
  it("device keys cannot be planted for someone else's device", () =>
    assertFails(setDoc(doc(bob(), "deviceKeys/dev-a"), { ownerUid: "bob", publicKeySpkiB64: "evil", revoked: false })));
  it("device keys cannot be deleted by clients", () => assertFails(deleteDoc(doc(alice(), "deviceKeys/dev-a"))));
});

describe("evidence ownership and path restrictions", () => {
  it("owner creates evidence (Android payload)", () =>
    assertSucceeds(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-a"))));
  it("cannot create evidence for another user's device", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-b"))));
  it("cannot create evidence with spoofed ownerUid", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("bob", "dev-a"))));
  it("storagePath must not point into another user's namespace", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-a", "ev-1", "evidence/bob/dev-b/secret.jpg"))));
  it("storagePath must name the same device", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-a", "ev-1", "evidence/alice/dev-other/photo.jpg"))));
  it("storagePath must not contain extra segments", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-a", "ev-1", "evidence/alice/dev-a/sub/photo.jpg"))));
  it("storagePath must use the evidence/ prefix", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-a", "ev-1", "other/alice/dev-a/photo.jpg"))));
  it("storagePath must include a file name", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-a", "ev-1", "evidence/alice/dev-a/"))));
  it("evidenceId field must match the document id", () =>
    assertFails(setDoc(doc(alice(), "evidence/ev-1"), evidenceDoc("alice", "dev-a", "ev-other"))));
  it("owner reads own evidence", () => assertSucceeds(getDoc(doc(alice(), "evidence/ev-seed"))));
  it("other user cannot read evidence", () => assertFails(getDoc(doc(bob(), "evidence/ev-seed"))));
  it("unauthenticated cannot read evidence", () => assertFails(getDoc(doc(anon(), "evidence/ev-seed"))));
  it("idempotent retry (same immutable fields) still succeeds", () =>
    assertSucceeds(setDoc(doc(alice(), "evidence/ev-seed"), evidenceDoc("alice", "dev-a", "ev-seed"))));
  it("cannot hand evidence to another owner", () =>
    assertFails(updateDoc(doc(alice(), "evidence/ev-seed"), { ownerUid: "bob" })));
  it("cannot re-point evidence at another storage path", () =>
    assertFails(updateDoc(doc(alice(), "evidence/ev-seed"), { storagePath: "evidence/bob/dev-b/secret.jpg" })));
  it("cannot move evidence to another device", () =>
    assertFails(updateDoc(doc(alice(), "evidence/ev-seed"), { deviceId: "dev-b" })));
  it("cannot rewrite the capture timestamp", () =>
    assertFails(updateDoc(doc(alice(), "evidence/ev-seed"), { capturedAtEpochMs: 1 })));
  it("other user cannot update evidence", () =>
    assertFails(updateDoc(doc(bob(), "evidence/ev-seed"), { authorizationNote: "x" })));
  it("evidence cannot be deleted by its owner", () => assertFails(deleteDoc(doc(alice(), "evidence/ev-seed"))));
  it("evidence cannot be deleted by another user", () => assertFails(deleteDoc(doc(bob(), "evidence/ev-seed"))));
});

describe("audit logs", () => {
  it("owner appends an audit entry (Android payload)", () =>
    assertSucceeds(setDoc(doc(alice(), "auditLogs/log-1"), auditDoc("alice", "dev-a"))));
  it("cannot append with spoofed ownerUid", () =>
    assertFails(setDoc(doc(alice(), "auditLogs/log-1"), auditDoc("bob", "dev-a"))));
  it("rejects unexpected fields", () =>
    assertFails(setDoc(doc(alice(), "auditLogs/log-1"), { ...auditDoc("alice", "dev-a"), isAdmin: true })));
  it("requires action", () => {
    const { action: _a, ...rest } = auditDoc("alice", "dev-a");
    return assertFails(setDoc(doc(alice(), "auditLogs/log-1"), rest));
  });
  it("requires an integer timestamp", () =>
    assertFails(setDoc(doc(alice(), "auditLogs/log-1"), { ...auditDoc("alice", "dev-a"), timestampEpochMs: "now" })));
  it("owner reads own audit log", () => assertSucceeds(getDoc(doc(alice(), "auditLogs/log-seed"))));
  it("other user cannot read audit log", () => assertFails(getDoc(doc(bob(), "auditLogs/log-seed"))));
  it("audit entries are immutable", () => assertFails(updateDoc(doc(alice(), "auditLogs/log-seed"), { detail: "edited" })));
  it("audit entries cannot be deleted", () => assertFails(deleteDoc(doc(alice(), "auditLogs/log-seed"))));
  it("Android set() retry on an existing id is rejected (append-only)", () =>
    assertFails(setDoc(doc(alice(), "auditLogs/log-seed"), auditDoc("alice", "dev-a"))));
});

describe("default deny", () => {
  it("unknown top-level collection is unreadable", () => assertFails(getDoc(doc(alice(), "secrets/s1"))));
  it("unknown top-level collection is unwritable", () => assertFails(setDoc(doc(alice(), "secrets/s1"), { a: 1 })));
  it("unknown subcollection under an owned device is denied", () =>
    assertFails(setDoc(doc(alice(), "devices/dev-a/secrets/s1"), { ownerUid: "alice" })));
  it("unknown subcollection under owners is denied", () => assertFails(getDoc(doc(alice(), "owners/alice/private/p1"))));
  it("unauthenticated writes are denied everywhere", () => assertFails(setDoc(doc(anon(), "incidents/inc-x"), incidentDoc("alice", "dev-a", "inc-x"))));
  it("collection-group query across all locations is denied", () => assertFails(getDocs(collectionGroup(alice(), "locations"))));
});
