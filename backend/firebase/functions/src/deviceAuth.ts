/**
 * Device-bound command authorization (ECDSA P-256 / SHA-256).
 *
 * The Android app holds a non-exportable key in the AndroidKeystore. The server stores only the
 * public key. A command can only be claimed and completed by a request whose signature verifies
 * against the enrolled, non-revoked public key of the target device.
 *
 * All decision logic lives here behind the DeviceAuthStore interface so it can be unit-tested
 * (including concurrent claims) without Firebase. index.ts adapts it to Firestore transactions.
 */
import { createHash, createPublicKey, verify as cryptoVerify } from "crypto";

export const CLAIM_PREFIX = "DROIDSHIELD-CLAIM-V1";
export const COMPLETE_PREFIX = "DROIDSHIELD-COMPLETE-V1";
export const ENROLL_PREFIX = "DROIDSHIELD-ENROLL-V1";
export const MAX_SIGNATURE_SKEW_MS = 5 * 60_000;
export const MAX_RESULT_MESSAGE_CHARS = 500;

export type CommandState =
  | "PENDING"
  | "DELIVERED"
  | "ACKNOWLEDGED"
  | "EXECUTED"
  | "REJECTED"
  | "FAILED";

export interface StoredCommand {
  commandId: string;
  ownerUid: string;
  deviceId: string;
  commandType: string;
  status: CommandState;
  nonce: string;
  issuedAtEpochMs: number;
  expiresAtEpochMs: number;
  [key: string]: unknown;
}

export interface StoredDeviceKey {
  deviceId: string;
  ownerUid: string;
  publicKeySpkiB64: string;
  fingerprint: string;
  enrolledAtEpochMs: number;
  revoked: boolean;
  revokedAtEpochMs?: number;
}

/** Everything the logic needs from storage. index.ts runs these inside one Firestore transaction. */
export interface DeviceAuthTx {
  getCommand(commandId: string): Promise<StoredCommand | undefined>;
  updateCommand(commandId: string, patch: Record<string, unknown>): void;
  getDeviceKey(deviceId: string): Promise<StoredDeviceKey | undefined>;
  setDeviceKey(deviceId: string, key: StoredDeviceKey): void;
  deviceOwnerUid(deviceId: string): Promise<string | undefined>;
  audit(entry: { ownerUid: string; deviceId: string; action: string; commandId?: string; detail?: string }): void;
}

export type AuthErrorCode =
  | "unauthenticated"
  | "permission-denied"
  | "not-found"
  | "invalid-argument"
  | "failed-precondition"
  | "already-exists";

export class AuthError extends Error {
  readonly code: AuthErrorCode;
  constructor(code: AuthErrorCode, message: string) {
    super(message);
    this.code = code;
  }
}

export function sha256Hex(input: string): string {
  return createHash("sha256").update(input, "utf8").digest("hex");
}

export function claimMessage(p: { commandId: string; deviceId: string; nonce: string; signedAtEpochMs: number }): string {
  return [CLAIM_PREFIX, p.commandId, p.deviceId, p.nonce, String(p.signedAtEpochMs)].join("\n");
}

export function completeMessage(p: {
  commandId: string;
  deviceId: string;
  nonce: string;
  status: string;
  resultMessage: string;
  signedAtEpochMs: number;
}): string {
  return [
    COMPLETE_PREFIX,
    p.commandId,
    p.deviceId,
    p.nonce,
    p.status,
    sha256Hex(p.resultMessage),
    String(p.signedAtEpochMs),
  ].join("\n");
}

export function enrollMessage(p: {
  deviceId: string;
  ownerUid: string;
  registrationNonce: string;
  signedAtEpochMs: number;
}): string {
  return [ENROLL_PREFIX, p.deviceId, p.ownerUid, p.registrationNonce, String(p.signedAtEpochMs)].join("\n");
}

/** Parses a base64 X.509 SPKI public key and requires it to be an EC P-256 key. */
export function parseP256PublicKey(spkiB64: string) {
  if (typeof spkiB64 !== "string" || spkiB64.length < 60 || spkiB64.length > 400) {
    throw new AuthError("invalid-argument", "Public key is missing or has an invalid size.");
  }
  try {
    const key = createPublicKey({ key: Buffer.from(spkiB64, "base64"), format: "der", type: "spki" });
    const curve = key.asymmetricKeyDetails?.namedCurve;
    if (key.asymmetricKeyType !== "ec" || (curve !== "prime256v1" && curve !== "P-256")) {
      throw new AuthError("invalid-argument", "Device key must be an EC P-256 key.");
    }
    return key;
  } catch (err) {
    if (err instanceof AuthError) throw err;
    throw new AuthError("invalid-argument", "Public key is not a valid SPKI key.");
  }
}

/** Verifies a DER-encoded ECDSA/SHA-256 signature (the format produced by Android's Signature). */
export function verifyDeviceSignature(publicKeySpkiB64: string, message: string, signatureB64: string): boolean {
  try {
    const key = parseP256PublicKey(publicKeySpkiB64);
    return cryptoVerify("sha256", Buffer.from(message, "utf8"), key, Buffer.from(signatureB64, "base64"));
  } catch {
    return false;
  }
}

export function keyFingerprint(spkiB64: string): string {
  return createHash("sha256").update(Buffer.from(spkiB64, "base64")).digest("hex").slice(0, 32);
}

function requireFreshSignature(signedAt: number, now: number) {
  if (!Number.isFinite(signedAt) || Math.abs(now - signedAt) > MAX_SIGNATURE_SKEW_MS) {
    throw new AuthError("permission-denied", "SIGNATURE_TIMESTAMP_OUT_OF_RANGE");
  }
}

// ---------------------------------------------------------------- enrollment

export async function enrollDeviceKeyLogic(
  tx: DeviceAuthTx,
  req: {
    callerUid?: string;
    deviceId: string;
    publicKeySpkiB64: string;
    registrationNonce: string;
    signedAtEpochMs: number;
    signatureB64: string;
    nowEpochMs: number;
  },
): Promise<{ outcome: "ENROLLED" | "ALREADY_ENROLLED"; fingerprint: string }> {
  if (!req.callerUid) throw new AuthError("unauthenticated", "Sign in before enrolling a device key.");
  if (!req.deviceId || !req.registrationNonce || req.registrationNonce.length < 16) {
    throw new AuthError("invalid-argument", "deviceId and registrationNonce are required.");
  }
  requireFreshSignature(req.signedAtEpochMs, req.nowEpochMs);
  parseP256PublicKey(req.publicKeySpkiB64);

  // Proof of possession: the enrolling device must sign with the private key it is registering.
  const ok = verifyDeviceSignature(
    req.publicKeySpkiB64,
    enrollMessage({
      deviceId: req.deviceId,
      ownerUid: req.callerUid,
      registrationNonce: req.registrationNonce,
      signedAtEpochMs: req.signedAtEpochMs,
    }),
    req.signatureB64,
  );
  if (!ok) throw new AuthError("permission-denied", "ENROLLMENT_SIGNATURE_INVALID");

  const deviceOwner = await tx.deviceOwnerUid(req.deviceId);
  if (deviceOwner !== req.callerUid) {
    throw new AuthError("permission-denied", "DEVICE_NOT_OWNED_BY_CALLER");
  }

  const fingerprint = keyFingerprint(req.publicKeySpkiB64);
  const existing = await tx.getDeviceKey(req.deviceId);
  if (existing) {
    if (existing.ownerUid !== req.callerUid) {
      throw new AuthError("permission-denied", "DEVICE_KEY_OWNED_BY_ANOTHER_ACCOUNT");
    }
    if (!existing.revoked) {
      if (existing.publicKeySpkiB64 === req.publicKeySpkiB64) {
        return { outcome: "ALREADY_ENROLLED", fingerprint };
      }
      // Never silently replace an active key: the owner must revoke it first.
      throw new AuthError("already-exists", "KEY_ALREADY_ENROLLED_REVOKE_FIRST");
    }
    if (existing.publicKeySpkiB64 === req.publicKeySpkiB64) {
      throw new AuthError("permission-denied", "REVOKED_KEY_CANNOT_BE_REENROLLED");
    }
  }

  tx.setDeviceKey(req.deviceId, {
    deviceId: req.deviceId,
    ownerUid: req.callerUid,
    publicKeySpkiB64: req.publicKeySpkiB64,
    fingerprint,
    enrolledAtEpochMs: req.nowEpochMs,
    revoked: false,
  });
  tx.audit({
    ownerUid: req.callerUid,
    deviceId: req.deviceId,
    action: "DEVICE_KEY_ENROLLED",
    detail: `fingerprint ${fingerprint}`,
  });
  return { outcome: "ENROLLED", fingerprint };
}

// ---------------------------------------------------------------- revocation

export async function revokeDeviceKeyLogic(
  tx: DeviceAuthTx,
  req: { callerUid?: string; deviceId: string; nowEpochMs: number },
): Promise<{ outcome: "REVOKED" | "ALREADY_REVOKED" }> {
  if (!req.callerUid) throw new AuthError("unauthenticated", "Sign in first.");
  const key = await tx.getDeviceKey(req.deviceId);
  if (!key) throw new AuthError("not-found", "NO_ENROLLED_KEY");
  if (key.ownerUid !== req.callerUid) throw new AuthError("permission-denied", "NOT_DEVICE_OWNER");
  if (key.revoked) return { outcome: "ALREADY_REVOKED" };
  tx.setDeviceKey(req.deviceId, { ...key, revoked: true, revokedAtEpochMs: req.nowEpochMs });
  tx.audit({
    ownerUid: req.callerUid,
    deviceId: req.deviceId,
    action: "DEVICE_KEY_REVOKED",
    detail: `fingerprint ${key.fingerprint}`,
  });
  return { outcome: "REVOKED" };
}

// ---------------------------------------------------------------- claim

export type ClaimOutcome = "CLAIMED" | "ALREADY_CLAIMED" | "EXPIRED";

async function loadAuthorizedCommandAndKey(
  tx: DeviceAuthTx,
  callerUid: string | undefined,
  commandId: string,
  deviceId: string,
) {
  if (!callerUid) throw new AuthError("unauthenticated", "Sign in before claiming a command.");
  const command = await tx.getCommand(commandId);
  if (!command) throw new AuthError("not-found", "COMMAND_NOT_FOUND");
  if (command.ownerUid !== callerUid) throw new AuthError("permission-denied", "COMMAND_NOT_OWNED_BY_CALLER");
  if (command.deviceId !== deviceId) throw new AuthError("permission-denied", "DEVICE_ID_MISMATCH");
  const key = await tx.getDeviceKey(deviceId);
  if (!key) throw new AuthError("permission-denied", "DEVICE_NOT_ENROLLED");
  if (key.revoked) throw new AuthError("permission-denied", "DEVICE_KEY_REVOKED");
  if (key.ownerUid !== callerUid) throw new AuthError("permission-denied", "DEVICE_KEY_OWNER_MISMATCH");
  return { command, key };
}

export async function claimCommandLogic(
  tx: DeviceAuthTx,
  req: {
    callerUid?: string;
    commandId: string;
    deviceId: string;
    signedAtEpochMs: number;
    signatureB64: string;
    nowEpochMs: number;
  },
): Promise<{ outcome: ClaimOutcome; commandType?: string }> {
  const { command, key } = await loadAuthorizedCommandAndKey(tx, req.callerUid, req.commandId, req.deviceId);
  requireFreshSignature(req.signedAtEpochMs, req.nowEpochMs);

  const ok = verifyDeviceSignature(
    key.publicKeySpkiB64,
    claimMessage({
      commandId: req.commandId,
      deviceId: req.deviceId,
      nonce: command.nonce,
      signedAtEpochMs: req.signedAtEpochMs,
    }),
    req.signatureB64,
  );
  if (!ok) {
    tx.audit({
      ownerUid: command.ownerUid,
      deviceId: command.deviceId,
      action: "COMMAND_CLAIM_SIGNATURE_INVALID",
      commandId: command.commandId,
    });
    throw new AuthError("permission-denied", "CLAIM_SIGNATURE_INVALID");
  }

  if (command.status !== "PENDING" && command.status !== "DELIVERED") {
    // Duplicate delivery (FCM + listener, or a retry). Legitimate and idempotent: tell the caller
    // not to execute, but do not treat it as a security rejection.
    return { outcome: "ALREADY_CLAIMED" };
  }
  if (req.nowEpochMs > command.expiresAtEpochMs) {
    tx.updateCommand(command.commandId, {
      status: "REJECTED",
      resultMessage: "COMMAND_EXPIRED",
      rejectedAtEpochMs: req.nowEpochMs,
    });
    return { outcome: "EXPIRED" };
  }

  tx.updateCommand(command.commandId, {
    status: "ACKNOWLEDGED",
    acknowledgedAtEpochMs: req.nowEpochMs,
    acknowledgedByKey: key.fingerprint,
  });
  return { outcome: "CLAIMED", commandType: command.commandType };
}

// ---------------------------------------------------------------- completion

export type CompletionOutcome = "COMPLETED" | "ALREADY_COMPLETED";
const COMPLETION_STATUSES = new Set(["EXECUTED", "FAILED", "REJECTED"]);

export async function completeCommandLogic(
  tx: DeviceAuthTx,
  req: {
    callerUid?: string;
    commandId: string;
    deviceId: string;
    status: string;
    resultMessage: string;
    signedAtEpochMs: number;
    signatureB64: string;
    nowEpochMs: number;
  },
): Promise<{ outcome: CompletionOutcome }> {
  if (!COMPLETION_STATUSES.has(req.status)) {
    throw new AuthError("invalid-argument", "status must be EXECUTED, FAILED or REJECTED.");
  }
  if (typeof req.resultMessage !== "string") {
    throw new AuthError("invalid-argument", "resultMessage must be a string.");
  }
  const { command, key } = await loadAuthorizedCommandAndKey(tx, req.callerUid, req.commandId, req.deviceId);
  requireFreshSignature(req.signedAtEpochMs, req.nowEpochMs);

  // The signature covers the exact (untruncated) result message, so it cannot be altered in flight.
  const ok = verifyDeviceSignature(
    key.publicKeySpkiB64,
    completeMessage({
      commandId: req.commandId,
      deviceId: req.deviceId,
      nonce: command.nonce,
      status: req.status,
      resultMessage: req.resultMessage,
      signedAtEpochMs: req.signedAtEpochMs,
    }),
    req.signatureB64,
  );
  if (!ok) {
    tx.audit({
      ownerUid: command.ownerUid,
      deviceId: command.deviceId,
      action: "COMMAND_COMPLETE_SIGNATURE_INVALID",
      commandId: command.commandId,
    });
    throw new AuthError("permission-denied", "COMPLETE_SIGNATURE_INVALID");
  }

  if (command.status !== "ACKNOWLEDGED") {
    if (command.status === "EXECUTED" || command.status === "FAILED" || command.status === "REJECTED") {
      return { outcome: "ALREADY_COMPLETED" };
    }
    // PENDING/DELIVERED: the device never claimed it, so it may not report a result.
    throw new AuthError("failed-precondition", "COMMAND_NOT_CLAIMED");
  }

  const stamp =
    req.status === "EXECUTED"
      ? { executedAtEpochMs: req.nowEpochMs }
      : req.status === "FAILED"
        ? { failedAtEpochMs: req.nowEpochMs }
        : { rejectedAtEpochMs: req.nowEpochMs };
  tx.updateCommand(command.commandId, {
    status: req.status,
    resultMessage: req.resultMessage.slice(0, MAX_RESULT_MESSAGE_CHARS),
    resultVerified: true,
    resultSignedByKey: key.fingerprint,
    ...stamp,
  });
  tx.audit({
    ownerUid: command.ownerUid,
    deviceId: command.deviceId,
    action: `COMMAND_${req.status}`,
    commandId: command.commandId,
    detail: "signed by device key",
  });
  return { outcome: "COMPLETED" };
}
