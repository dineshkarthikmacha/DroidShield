import assert from "node:assert/strict";
import test from "node:test";
import { buildRemoteCommandPayload, generateCommandNonce, isCommandExpired } from "./commandSecurity.ts";

test("generates 32-char cryptographic hex nonce", () => {
  const n1 = generateCommandNonce();
  const n2 = generateCommandNonce();
  assert.equal(n1.length, 32);
  assert.notEqual(n1, n2);
});

test("builds pending command with bounded TTL and valid nonce", () => {
  const payload = buildRemoteCommandPayload({
    deviceId: "iqoo-neo6",
    ownerUid: "owner-123",
    commandType: "remote_alarm",
    nowMs: 1000,
    ttlMs: 120_000,
    nonce: "0123456789abcdef0123456789abcdef",
  });
  assert.equal(payload.status, "PENDING");
  assert.equal(payload.expiresAtEpochMs, 121_000);
  assert.equal(isCommandExpired(payload, 120_999), false);
  assert.equal(isCommandExpired(payload, 121_001), true);
});
