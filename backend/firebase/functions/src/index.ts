import { initializeApp, getApps } from "firebase-admin/app";
import { getFirestore } from "firebase-admin/firestore";
import { onDocumentCreated } from "firebase-functions/v2/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { validateCommandRequest } from "./validation";
import {
  sendHighPriorityCommandPush,
  sendOwnerAlertPush,
  sendVerifiedOwnerEmailIfConfigured,
} from "./notifications";

import {
  AuthError,
  claimCommandLogic,
  completeCommandLogic,
  enrollDeviceKeyLogic,
  revokeDeviceKeyLogic,
  type DeviceAuthTx,
  type StoredCommand,
  type StoredDeviceKey,
} from "./deviceAuth";

if (!getApps().length) { initializeApp(); };
const db = getFirestore();

/** Adapts the pure device-auth logic to a Firestore transaction (reads first, writes staged). */
async function runDeviceAuth<T>(fn: (tx: DeviceAuthTx) => Promise<T>): Promise<T> {
  try {
    return await db.runTransaction(async (t) => {
      const staged: Array<() => void> = [];
      const adapter: DeviceAuthTx = {
        getCommand: async (id) => {
          const snap = await t.get(db.collection("commands").doc(id));
          return snap.exists ? (snap.data() as StoredCommand) : undefined;
        },
        updateCommand: (id, patch) => staged.push(() => t.update(db.collection("commands").doc(id), patch)),
        getDeviceKey: async (id) => {
          const snap = await t.get(db.collection("deviceKeys").doc(id));
          return snap.exists ? (snap.data() as StoredDeviceKey) : undefined;
        },
        setDeviceKey: (id, key) => staged.push(() => t.set(db.collection("deviceKeys").doc(id), key)),
        deviceOwnerUid: async (id) => {
          const snap = await t.get(db.collection("devices").doc(id));
          return snap.data()?.ownerUid as string | undefined;
        },
        audit: (e) => staged.push(() => t.create(db.collection("auditLogs").doc(), { ...e, timestampEpochMs: Date.now() })),
      };
      const result = await fn(adapter);
      staged.forEach((write) => write());
      return result;
    });
  } catch (err) {
    if (err instanceof AuthError) throw new HttpsError(err.code, err.message);
    throw err;
  }
}

function str(v: unknown): string {
  return typeof v === "string" ? v : "";
}

export const enrollDeviceKey = onCall(async (request) => {
  const d = (request.data ?? {}) as Record<string, unknown>;
  return runDeviceAuth((tx) =>
    enrollDeviceKeyLogic(tx, {
      callerUid: request.auth?.uid,
      deviceId: str(d.deviceId),
      publicKeySpkiB64: str(d.publicKey),
      registrationNonce: str(d.registrationNonce),
      signedAtEpochMs: Number(d.signedAtEpochMs),
      signatureB64: str(d.signature),
      nowEpochMs: Date.now(),
    }),
  );
});

export const claimRemoteCommand = onCall(async (request) => {
  const d = (request.data ?? {}) as Record<string, unknown>;
  return runDeviceAuth((tx) =>
    claimCommandLogic(tx, {
      callerUid: request.auth?.uid,
      commandId: str(d.commandId),
      deviceId: str(d.deviceId),
      signedAtEpochMs: Number(d.signedAtEpochMs),
      signatureB64: str(d.signature),
      nowEpochMs: Date.now(),
    }),
  );
});

export const completeRemoteCommand = onCall(async (request) => {
  const d = (request.data ?? {}) as Record<string, unknown>;
  return runDeviceAuth((tx) =>
    completeCommandLogic(tx, {
      callerUid: request.auth?.uid,
      commandId: str(d.commandId),
      deviceId: str(d.deviceId),
      status: str(d.status),
      resultMessage: typeof d.resultMessage === "string" ? d.resultMessage : "",
      signedAtEpochMs: Number(d.signedAtEpochMs),
      signatureB64: str(d.signature),
      nowEpochMs: Date.now(),
    }),
  );
});

export const revokeDeviceKey = onCall(async (request) => {
  const d = (request.data ?? {}) as Record<string, unknown>;
  return runDeviceAuth((tx) =>
    revokeDeviceKeyLogic(tx, {
      callerUid: request.auth?.uid,
      deviceId: str(d.deviceId),
      nowEpochMs: Date.now(),
    }),
  );
});

export const issueRemoteCommand = onCall(async (request) => {
  const callerUid = request.auth?.uid;
  const { deviceId, commandType, nonce, ttlMs } = (request.data ?? {}) as {
    deviceId?: string;
    commandType?: string;
    nonce?: string;
    ttlMs?: number;
  };

  if (!callerUid) {
    throw new HttpsError("unauthenticated", "Sign in before issuing a remote command.");
  }
  if (typeof deviceId !== "string" || !deviceId.trim() ||
      typeof commandType !== "string" || !commandType ||
      typeof nonce !== "string" || nonce.trim().length < 16) {
    throw new HttpsError("invalid-argument", "deviceId, commandType and a fresh nonce are required.");
  }
  if (ttlMs !== undefined && (!Number.isFinite(ttlMs) || ttlMs < 30_000 || ttlMs > 900_000)) {
    throw new HttpsError("invalid-argument", "ttlMs must be between 30 seconds and 15 minutes.");
  }

  const now = Date.now();
  const safeTtlMs = ttlMs ?? 300_000;
  const expiresAtEpochMs = now + safeTtlMs;
  const deviceRef = db.collection("devices").doc(deviceId);
  const nonceRef = db.collection("commandNonces").doc(nonce);
  const commandRef = db.collection("commands").doc();
  const auditRef = db.collection("auditLogs").doc();

  // The ownership check and nonce reservation are in the same transaction.
  // Concurrent calls using the same nonce cannot both create a command.
  await db.runTransaction(async (transaction) => {
    const [deviceSnap, nonceSnap] = await Promise.all([
      transaction.get(deviceRef),
      transaction.get(nonceRef),
    ]);

    const validation = validateCommandRequest({
      callerUid,
      deviceOwnerUid: deviceSnap.data()?.ownerUid as string | undefined,
      commandType,
      nonce,
      issuedAtEpochMs: now,
      expiresAtEpochMs,
      nowEpochMs: now,
      nonceAlreadyUsed: nonceSnap.exists,
    });

    if (!validation.valid) {
      throw new HttpsError("permission-denied", `Command rejected: ${validation.reason}`);
    }

    transaction.create(nonceRef, {
      ownerUid: callerUid,
      deviceId,
      commandId: commandRef.id,
      issuedAtEpochMs: now,
    });
    transaction.create(commandRef, {
      commandId: commandRef.id,
      ownerUid: callerUid,
      deviceId,
      commandType,
      status: "PENDING",
      nonce,
      issuedAtEpochMs: now,
      expiresAtEpochMs,
    });
    transaction.create(auditRef, {
      ownerUid: callerUid,
      deviceId,
      action: `COMMAND_ISSUED:${commandType}`,
      commandId: commandRef.id,
      timestampEpochMs: now,
    });
  });

  // The onDocumentCreated trigger is the single FCM dispatch path.
  // Do not send here as well: doing so races the trigger and duplicates pushes.
  return { commandId: commandRef.id, nonce, status: "PENDING" as const };
});

export const onCommandDocumentCreated = onDocumentCreated("commands/{commandId}", async (event) => {
  const data = event.data?.data();
  if (!data) return;

  const deviceId = data.deviceId as string | undefined;
  const fcmTokenRef = deviceId ? await db.collection("devices").doc(deviceId).get() : null;
  const fcmToken = fcmTokenRef?.data()?.fcmToken as string | undefined;

  if (data.status === "PENDING" && fcmToken) {
    try {
      await sendHighPriorityCommandPush({
        fcmToken,
        commandId: event.params.commandId,
        deviceId: deviceId!,
        commandType: String(data.commandType),
        nonce: String(data.nonce),
        issuedAtEpochMs: Number(data.issuedAtEpochMs),
        expiresAtEpochMs: Number(data.expiresAtEpochMs),
      });
      // A device can acknowledge the command while FCM is in flight.
      // Never let the dispatch trigger overwrite ACKNOWLEDGED or a terminal result.
      await db.runTransaction(async (transaction) => {
        const current = await transaction.get(event.data!.ref);
        if (current.data()?.status === "PENDING") {
          transaction.update(event.data!.ref, {
            status: "DELIVERED",
            deliveredAtEpochMs: Date.now(),
          });
        }
      });
    } catch (err) {
      await db.collection("auditLogs").doc().set({
        ownerUid: data.ownerUid,
        deviceId,
        action: "FCM_TRIGGER_ERROR",
        detail: String(err),
        timestampEpochMs: Date.now(),
      });
    }
  }
});

export const onIncidentDocumentCreated = onDocumentCreated("incidents/{incidentId}", async (event) => {
  const incident = event.data?.data();
  if (!incident) return;

  const ownerUid = String(incident.ownerUid ?? "");
  const deviceId = String(incident.deviceId ?? "");
  if (!ownerUid || !deviceId) return;

  const [ownerSnap, deviceSnap] = await Promise.all([
    db.collection("owners").doc(ownerUid).get(),
    db.collection("devices").doc(deviceId).get(),
  ]);

  const ownerData = ownerSnap.data();
  const deviceName = String(deviceSnap.data()?.deviceName ?? deviceId);
  const ownerAlertToken = ownerData?.alertFcmToken as string | undefined;

  if (ownerAlertToken) {
    await sendOwnerAlertPush({
      fcmToken: ownerAlertToken,
      title: `DroidShield Alert: ${incident.type}`,
      body: `${deviceName} — ${incident.summary ?? "Suspicious activity recorded"}`,
      incidentId: event.params.incidentId,
      deviceId,
    });
  }

  if (ownerData?.emailAlertsEnabled === true) {
    const emailResult = await sendVerifiedOwnerEmailIfConfigured({
      ownerUid,
      targetEmail: ownerData.alertEmail as string | undefined,
      deviceName,
      incidentType: String(incident.type ?? "SECURITY_EVENT"),
      severity: String(incident.severity ?? "HIGH"),
      occurredAtEpochMs: Number(incident.occurredAtEpochMs ?? Date.now()),
      summary: String(incident.summary ?? "Security event recorded."),
    });

    await db.collection("auditLogs").doc().set({
      ownerUid,
      deviceId,
      action: emailResult.sent ? "ALERT_EMAIL_SENT" : "ALERT_EMAIL_SKIPPED",
      detail: emailResult.reason ?? "OK",
      timestampEpochMs: Date.now(),
    });
  }
});
