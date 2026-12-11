import type { CommandType, RemoteCommandRecord } from "../types/droidshield.ts";

export function generateCommandNonce(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

export function buildRemoteCommandPayload(params: {
  deviceId: string;
  ownerUid: string;
  commandType: CommandType;
  ttlMs?: number;
  nowMs?: number;
  nonce?: string;
}): Omit<RemoteCommandRecord, "commandId"> & { ownerUid: string } {
  const now = params.nowMs ?? Date.now();
  const ttl = Math.min(Math.max(params.ttlMs ?? 300_000, 30_000), 900_000);
  const nonce = params.nonce ?? generateCommandNonce();
  if (nonce.length < 16) {
    throw new Error("Command nonce must be at least 16 characters.");
  }
  return {
    ownerUid: params.ownerUid,
    deviceId: params.deviceId,
    commandType: params.commandType,
    status: "PENDING",
    nonce,
    issuedAtEpochMs: now,
    expiresAtEpochMs: now + ttl,
  };
}

export function isCommandExpired(cmd: Pick<RemoteCommandRecord, "expiresAtEpochMs">, nowMs = Date.now()): boolean {
  return nowMs > cmd.expiresAtEpochMs;
}
