import assert from "node:assert/strict";
import test from "node:test";
import {
  buildSanitizedIncidentEmailBody,
  canSendAlertEmail,
  validateCommandRequest,
} from "../src/validation.ts";

test("rejects unauthenticated remote command", () => {
  const res = validateCommandRequest({
    callerUid: null,
    deviceOwnerUid: "owner-1",
    commandType: "ALARM_START",
    nonce: "abcdef1234567890",
    issuedAtEpochMs: 1000,
    expiresAtEpochMs: 60000,
    nowEpochMs: 2000,
    nonceAlreadyUsed: false,
  });
  assert.equal(res.valid, false);
  assert.equal(res.reason, "UNAUTHENTICATED");
});

test("rejects command from non-owner", () => {
  const res = validateCommandRequest({
    callerUid: "attacker-uid",
    deviceOwnerUid: "owner-1",
    commandType: "LOCK_DEVICE",
    nonce: "abcdef1234567890",
    issuedAtEpochMs: 1000,
    expiresAtEpochMs: 60000,
    nowEpochMs: 2000,
    nonceAlreadyUsed: false,
  });
  assert.equal(res.valid, false);
  assert.equal(res.reason, "OWNERSHIP_MISMATCH");
});

test("rejects replayed command nonce", () => {
  const res = validateCommandRequest({
    callerUid: "owner-1",
    deviceOwnerUid: "owner-1",
    commandType: "ALARM_START",
    nonce: "abcdef1234567890",
    issuedAtEpochMs: 1000,
    expiresAtEpochMs: 60000,
    nowEpochMs: 2000,
    nonceAlreadyUsed: true,
  });
  assert.equal(res.valid, false);
  assert.equal(res.reason, "REPLAY_DETECTED");
});

test("rejects expired command", () => {
  const res = validateCommandRequest({
    callerUid: "owner-1",
    deviceOwnerUid: "owner-1",
    commandType: "SYNC_LOCATION",
    nonce: "abcdef1234567890",
    issuedAtEpochMs: 1000,
    expiresAtEpochMs: 60000,
    nowEpochMs: 60001,
    nonceAlreadyUsed: false,
  });
  assert.equal(res.valid, false);
  assert.equal(res.reason, "COMMAND_EXPIRED");
});

test("accepts valid owner command with fresh nonce", () => {
  const res = validateCommandRequest({
    callerUid: "owner-1",
    deviceOwnerUid: "owner-1",
    commandType: "MARK_STOLEN",
    nonce: "abcdef1234567890",
    issuedAtEpochMs: 1000,
    expiresAtEpochMs: 60000,
    nowEpochMs: 2000,
    nonceAlreadyUsed: false,
  });
  assert.equal(res.valid, true);
});

test("blocks email alerts to unverified or third-party recipients", () => {
  assert.equal(
    canSendAlertEmail({
      ownerEmail: "owner@example.com",
      ownerEmailVerified: false,
      targetEmail: "owner@example.com",
      includeEvidenceDetails: false,
    }),
    false
  );

  assert.equal(
    canSendAlertEmail({
      ownerEmail: "owner@example.com",
      ownerEmailVerified: true,
      targetEmail: "stranger@example.com",
      includeEvidenceDetails: false,
    }),
    false
  );

  assert.equal(
    canSendAlertEmail({
      ownerEmail: "owner@example.com",
      ownerEmailVerified: true,
      targetEmail: "OWNER@example.com",
      includeEvidenceDetails: false,
    }),
    true
  );
});

test("sanitized incident email omits raw evidence URLs", () => {
  const body = buildSanitizedIncidentEmailBody({
    deviceName: "iQOO Neo 6",
    incidentType: "FAILED_UNLOCK",
    severity: "HIGH",
    occurredAtIso: "2026-12-11T13:00:00.000Z",
    summary: "3 failed lock-screen unlock attempts detected.",
  });
  assert.ok(body.includes("iQOO Neo 6"));
  assert.ok(!body.includes("https://firebasestorage"));
});
