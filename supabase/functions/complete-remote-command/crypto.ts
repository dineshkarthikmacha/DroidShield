// Pure Web Crypto + validation helpers for DroidShield Edge Functions (runs under Deno and Node).
export const CLAIM_PREFIX = "DROIDSHIELD-CLAIM-V1";
export const COMPLETE_PREFIX = "DROIDSHIELD-COMPLETE-V1";
export const ENROLL_PREFIX = "DROIDSHIELD-ENROLL-V1";
export const MAX_SIGNATURE_SKEW_MS = 5 * 60_000;
export const DEFAULT_COMMAND_TTL_MS = 5 * 60_000;
export const MIN_COMMAND_TTL_MS = 30_000;
export const MAX_COMMAND_TTL_MS = 15 * 60_000;
export const MAX_RESULT_MESSAGE_CHARS = 500;
export const COMMAND_TYPES = [
  "remote_alarm", "alarm_stop", "remote_lock", "remote_power_off", "capture_evidence",
  "auto_capture_on", "auto_capture_off", "mark_stolen", "clear_stolen", "sync_location",
  "location_tracking_on", "location_tracking_off",
] as const;
export type CommandType = (typeof COMMAND_TYPES)[number];
// Firebase-era names are accepted so existing clients keep working.
const LEGACY: Record<string, CommandType> = {
  ALARM_START: "remote_alarm", ALARM_STOP: "alarm_stop", LOCK_DEVICE: "remote_lock", CAPTURE_EVIDENCE: "capture_evidence",
  MARK_STOLEN: "mark_stolen", CLEAR_STOLEN: "clear_stolen", SYNC_LOCATION: "sync_location",
};
export function normalizeCommandType(v: string): CommandType | null {
  if ((COMMAND_TYPES as readonly string[]).includes(v)) return v as CommandType;
  return LEGACY[v] ?? null;
}
const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export type ErrCode = "unauthenticated" | "permission-denied" | "not-found" | "invalid-argument" | "failed-precondition" | "already-exists";
export const HTTP: Record<ErrCode, number> = {
  unauthenticated: 401, "permission-denied": 403, "not-found": 404,
  "invalid-argument": 400, "failed-precondition": 412, "already-exists": 409,
};
export class AuthError extends Error {
  code: ErrCode;
  constructor(code: ErrCode, message: string) { super(message); this.code = code; }
}

// ------------------------------------------------------------------ crypto
export function b64ToBytes(s: string): Uint8Array<ArrayBuffer> {
  const bin = atob(s);
  const out = new Uint8Array(new ArrayBuffer(bin.length));
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}
const hex = (b: ArrayBuffer) => [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, "0")).join("");
export async function sha256Hex(input: string | Uint8Array<ArrayBuffer>): Promise<string> {
  const data: Uint8Array<ArrayBuffer> = typeof input === "string" ? new Uint8Array(new TextEncoder().encode(input)) : input;
  return hex(await crypto.subtle.digest("SHA-256", data));
}

/** Android's Signature emits ASN.1 DER (SEQUENCE{INTEGER r, INTEGER s}); Web Crypto wants raw r||s (64 bytes). */
export function derToRawP256(der: Uint8Array): Uint8Array<ArrayBuffer> | null {
  let i = 0;
  if (der[i++] !== 0x30) return null;
  let len = der[i++];
  if (len & 0x80) { const n = len & 0x7f; if (n < 1 || n > 2) return null; len = 0; for (let k = 0; k < n; k++) len = (len << 8) | der[i++]; }
  if (i + len !== der.length) return null;
  const readInt = (): Uint8Array | null => {
    if (der[i++] !== 0x02) return null;
    const l = der[i++];
    if (l === undefined || l === 0 || i + l > der.length) return null;
    let v = der.slice(i, i + l); i += l;
    while (v.length > 1 && v[0] === 0) v = v.slice(1);
    return v.length > 32 ? null : v;
  };
  const r = readInt(); const s = r && readInt();
  if (!r || !s || i !== der.length) return null;
  const raw = new Uint8Array(new ArrayBuffer(64));
  raw.set(r, 32 - r.length); raw.set(s, 64 - s.length);
  return raw;
}

/** Imports a base64 X.509 SPKI key; Web Crypto rejects anything that is not a valid EC P-256 key. */
export async function importP256(spkiB64: string): Promise<CryptoKey> {
  if (typeof spkiB64 !== "string" || spkiB64.length < 60 || spkiB64.length > 400) {
    throw new AuthError("invalid-argument", "Public key is missing or has an invalid size.");
  }
  try {
    return await crypto.subtle.importKey("spki", b64ToBytes(spkiB64), { name: "ECDSA", namedCurve: "P-256" }, false, ["verify"]);
  } catch {
    throw new AuthError("invalid-argument", "Device key must be a valid EC P-256 SPKI key.");
  }
}
export async function verifyDeviceSignature(spkiB64: string, message: string, signatureB64: string): Promise<boolean> {
  try {
    const key = await importP256(spkiB64);
    const raw = derToRawP256(b64ToBytes(signatureB64));
    if (!raw) return false;
    return await crypto.subtle.verify({ name: "ECDSA", hash: "SHA-256" }, key, raw, new Uint8Array(new TextEncoder().encode(message)));
  } catch { return false; }
}
export async function keyFingerprint(spkiB64: string): Promise<string> {
  return (await sha256Hex(b64ToBytes(spkiB64))).slice(0, 32);
}

// Message formats are identical to backend/firebase/functions/src/deviceAuth.ts so existing device clients keep working.
export const claimMessage = (p: { commandId: string; deviceId: string; nonce: string; signedAtEpochMs: number }) =>
  [CLAIM_PREFIX, p.commandId, p.deviceId, p.nonce, String(p.signedAtEpochMs)].join("\n");
export const enrollMessage = (p: { deviceId: string; ownerUid: string; registrationNonce: string; signedAtEpochMs: number }) =>
  [ENROLL_PREFIX, p.deviceId, p.ownerUid, p.registrationNonce, String(p.signedAtEpochMs)].join("\n");
export async function completeMessage(p: { commandId: string; deviceId: string; nonce: string; status: string; resultMessage: string; signedAtEpochMs: number }) {
  return [COMPLETE_PREFIX, p.commandId, p.deviceId, p.nonce, p.status, await sha256Hex(p.resultMessage), String(p.signedAtEpochMs)].join("\n");
}
export function requireFreshSignature(signedAt: number, now: number) {
  if (!Number.isFinite(signedAt) || Math.abs(now - signedAt) > MAX_SIGNATURE_SKEW_MS) {
    throw new AuthError("permission-denied", "SIGNATURE_TIMESTAMP_OUT_OF_RANGE");
  }
}

// ------------------------------------------------------------------ validation helpers
export const str = (v: unknown) => (typeof v === "string" ? v : "");
export function requireId(v: string, what: string, max = 128) {
  if (!v || v.length > max) throw new AuthError("invalid-argument", `${what} is required.`);
  return v;
}
export function requireUuid(v: string, what: string) {
  if (!UUID_RE.test(v)) throw new AuthError("invalid-argument", `${what} must be a UUID.`);
  return v;
}
