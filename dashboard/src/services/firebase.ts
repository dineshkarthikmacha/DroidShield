import { initializeApp, getApps } from "firebase/app";
import {
  getAuth,
  GoogleAuthProvider,
  signInWithEmailAndPassword,
  signInWithPopup,
  createUserWithEmailAndPassword,
  signOut,
} from "firebase/auth";
import {
  getFirestore,
  collection,
  query,
  where,
  orderBy,
  limit,
  onSnapshot,
  doc,
  setDoc,
  getDocs,
} from "firebase/firestore";
import { getStorage, ref, getDownloadURL } from "firebase/storage";
import { getFunctions, httpsCallable } from "firebase/functions";
import { buildRemoteCommandPayload } from "./commandSecurity";
import type {
  AuditLogEntry,
  CommandType,
  DeviceRecord,
  EvidenceRecord,
  LocationSample,
  OwnerProfile,
  RemoteCommandRecord,
  SecurityIncident,
} from "../types/droidshield";

const firebaseConfig = {
  apiKey: import.meta.env.VITE_FIREBASE_API_KEY,
  authDomain: import.meta.env.VITE_FIREBASE_AUTH_DOMAIN,
  projectId: import.meta.env.VITE_FIREBASE_PROJECT_ID,
  storageBucket: import.meta.env.VITE_FIREBASE_STORAGE_BUCKET,
  messagingSenderId: import.meta.env.VITE_FIREBASE_MESSAGING_SENDER_ID,
  appId: import.meta.env.VITE_FIREBASE_APP_ID,
};

export const isFirebaseWebConfigured = Boolean(
  firebaseConfig.apiKey &&
  firebaseConfig.authDomain &&
  firebaseConfig.projectId &&
  firebaseConfig.storageBucket &&
  firebaseConfig.messagingSenderId &&
  firebaseConfig.appId,
);

const existingDefaultApp = getApps().find((candidate) => candidate.name === "[DEFAULT]") ?? null;
if (
  existingDefaultApp &&
  isFirebaseWebConfigured &&
  existingDefaultApp.options.projectId !== firebaseConfig.projectId
) {
  throw new Error(
    `Firebase project mismatch: existing app targets ${existingDefaultApp.options.projectId}, but dashboard config targets ${firebaseConfig.projectId}.`,
  );
}

const app = isFirebaseWebConfigured
  ? existingDefaultApp ?? initializeApp(firebaseConfig)
  : null;

export const auth = app ? getAuth(app) : null;
export const db = app ? getFirestore(app) : null;
export const storage = app ? getStorage(app) : null;

export async function loginOwner(email: string, password: string) {
  if (!auth) throw new Error("Firebase Web SDK is not configured.");
  return signInWithEmailAndPassword(auth, email.trim(), password);
}

export async function loginOwnerWithGoogle() {
  if (!auth || !db) throw new Error("Firebase Web SDK is not configured.");
  const provider = new GoogleAuthProvider();
  const cred = await signInWithPopup(auth, provider);
  await setDoc(
    doc(db, "owners", cred.user.uid),
    {
      uid: cred.user.uid,
      email: cred.user.email ?? "",
      alertEmail: cred.user.email ?? "",
      pushAlertsEnabled: true,
      updatedAtEpochMs: Date.now(),
    },
    { merge: true },
  );
  return cred;
}

export async function registerOwner(email: string, password: string) {
  if (!auth || !db) throw new Error("Firebase Web SDK is not configured.");
  const cred = await createUserWithEmailAndPassword(auth, email.trim(), password);
  await setDoc(doc(db, "owners", cred.user.uid), {
    uid: cred.user.uid,
    email: cred.user.email ?? email.trim(),
    alertEmail: cred.user.email ?? email.trim(),
    emailAlertsEnabled: false,
    pushAlertsEnabled: true,
    updatedAtEpochMs: Date.now(),
  });
  return cred;
}

export async function logoutOwner() {
  if (!auth) return;
  await signOut(auth);
}

export function subscribeOwnerDevices(
  ownerUid: string,
  onData: (devices: DeviceRecord[]) => void,
) {
  if (!db) return () => {};
  const q = query(collection(db, "devices"), where("ownerUid", "==", ownerUid));
  return onSnapshot(q, (snap) => {
    onData(snap.docs.map((d) => ({ ...(d.data() as DeviceRecord), deviceId: d.id })));
  });
}

export function subscribeOwnerIncidents(
  ownerUid: string,
  onData: (incidents: SecurityIncident[]) => void,
) {
  if (!db) return () => {};
  const q = query(
    collection(db, "incidents"),
    where("ownerUid", "==", ownerUid),
    orderBy("occurredAtEpochMs", "desc"),
    limit(100),
  );
  return onSnapshot(q, (snap) => {
    onData(snap.docs.map((d) => ({ ...(d.data() as SecurityIncident), incidentId: d.id })));
  });
}

export function subscribeOwnerCommands(
  ownerUid: string,
  onData: (commands: RemoteCommandRecord[]) => void,
) {
  if (!db) return () => {};
  const q = query(
    collection(db, "commands"),
    where("ownerUid", "==", ownerUid),
    orderBy("issuedAtEpochMs", "desc"),
    limit(50),
  );
  return onSnapshot(q, (snap) => {
    onData(snap.docs.map((d) => ({ ...(d.data() as RemoteCommandRecord), commandId: d.id })));
  });
}

export function subscribeOwnerAuditLogs(
  ownerUid: string,
  onData: (logs: AuditLogEntry[]) => void,
) {
  if (!db) return () => {};
  const q = query(
    collection(db, "auditLogs"),
    where("ownerUid", "==", ownerUid),
    orderBy("timestampEpochMs", "desc"),
    limit(100),
  );
  return onSnapshot(q, (snap) => {
    onData(snap.docs.map((d) => ({ ...(d.data() as AuditLogEntry), id: d.id })));
  });
}

export function subscribeOwnerEvidence(
  ownerUid: string,
  onData: (evidence: EvidenceRecord[]) => void,
) {
  if (!db) return () => {};
  const q = query(collection(db, "evidence"), where("ownerUid", "==", ownerUid), limit(50));
  return onSnapshot(q, async (snap) => {
    const items = await Promise.all(
      snap.docs.map(async (d) => {
        const raw = d.data() as EvidenceRecord;
        let downloadUrl: string | undefined;
        if (storage && raw.storagePath) {
          try {
            downloadUrl = await getDownloadURL(ref(storage, raw.storagePath));
          } catch {
            downloadUrl = undefined;
          }
        }
        return { ...raw, evidenceId: d.id, downloadUrl };
      }),
    );
    onData(items.sort((a, b) => b.capturedAtEpochMs - a.capturedAtEpochMs));
  });
}

export async function fetchDeviceLocationHistory(deviceId: string): Promise<LocationSample[]> {
  if (!db) return [];
  const q = query(
    collection(db, "devices", deviceId, "locations"),
    orderBy("recordedAtEpochMs", "desc"),
    limit(100),
  );
  const snap = await getDocs(q);
  return snap.docs.map((d) => d.data() as LocationSample);
}

export async function dispatchReplayProtectedCommand(params: {
  ownerUid: string;
  deviceId: string;
  commandType: CommandType;
}): Promise<RemoteCommandRecord> {
  if (!app || !auth) throw new Error("Firebase Authentication is not configured.");
  const currentUser = auth.currentUser;
  if (!currentUser) throw new Error("Sign in before issuing a remote command.");
  if (currentUser.uid !== params.ownerUid) {
    throw new Error("The signed-in owner does not match the selected dashboard owner.");
  }

  // All command creation, device ownership validation and nonce reservation
  // are performed by the authenticated callable in a single server transaction.
  const issue = httpsCallable<
    { deviceId: string; commandType: CommandType; nonce: string; ttlMs: number },
    { commandId: string; nonce: string; status: "PENDING" }
  >(getFunctions(app), "issueRemoteCommand");
  const payload = buildRemoteCommandPayload(params);
  const result = await issue({
    deviceId: params.deviceId,
    commandType: params.commandType,
    nonce: payload.nonce,
    ttlMs: payload.expiresAtEpochMs - payload.issuedAtEpochMs,
  });

  return {
    ...payload,
    commandId: result.data.commandId,
    status: result.data.status,
  };
}

export async function updateOwnerPreferences(profile: OwnerProfile) {
  if (!db) throw new Error("Firebase Firestore is not configured.");
  await setDoc(
    doc(db, "owners", profile.uid),
    {
      ...profile,
      updatedAtEpochMs: Date.now(),
    },
    { merge: true },
  );
}
