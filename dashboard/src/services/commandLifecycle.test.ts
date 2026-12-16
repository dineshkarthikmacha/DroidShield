import assert from "node:assert/strict";
import test from "node:test";
import {
  ACK_STALL_MS,
  DEVICE_ONLINE_WINDOW_MS,
  describeCommandStatus,
  findPossibleDuplicateDeviceIds,
  getCommandUnavailableReason,
  isDeviceOnline,
} from "./commandLifecycle.ts";

const NOW = 1_800_000_000_000;

test("a pending or delivered command is never shown as executed, and expires truthfully", () => {
  const pending = describeCommandStatus({ status: "PENDING", expiresAtEpochMs: NOW + 1000 }, NOW);
  assert.equal(pending.tone, "neutral");
  assert.match(pending.label, /active monitor/);
  assert.equal(describeCommandStatus({ status: "DELIVERED", expiresAtEpochMs: NOW + 1000 }, NOW).final, false);
  const expired = describeCommandStatus({ status: "DELIVERED", expiresAtEpochMs: NOW - 1 }, NOW);
  assert.equal(expired.final, true);
  assert.match(expired.label, /Expired/);
});

test("delivered commands are described as waiting, not success", () => {
  const v = describeCommandStatus({ status: "DELIVERED", expiresAtEpochMs: NOW + 1000 }, NOW);
  assert.match(v.label, /waiting for device/);
  assert.notEqual(v.tone, "success");
});

test("commands require a fresh heartbeat, enrolled key, and active monitor", () => {
  const device = {
    deviceId: "dev-1",
    ownerUid: "owner-1",
    deviceName: "Phone",
    model: "I2202",
    osVersion: "Android",
    stolenMode: false,
    lastSeenEpochMs: NOW,
    keyEnrolled: true,
    serviceStatus: "RUNNING",
  };
  assert.equal(getCommandUnavailableReason(device, NOW), undefined);
  assert.match(getCommandUnavailableReason({ ...device, lastSeenEpochMs: NOW - DEVICE_ONLINE_WINDOW_MS - 1 }, NOW)!, /offline/);
  assert.match(getCommandUnavailableReason({ ...device, keyEnrolled: false }, NOW)!, /security key/);
  assert.match(getCommandUnavailableReason({ ...device, serviceStatus: "STOPPED" }, NOW)!, /monitor is not running/);
  assert.match(getCommandUnavailableReason(undefined, NOW)!, /No registered device/);
});

test("an acknowledged command that stops reporting is shown as stalled", () => {
  const running = describeCommandStatus(
    { status: "ACKNOWLEDGED", expiresAtEpochMs: NOW + 1000, acknowledgedAtEpochMs: NOW - 1000 },
    NOW,
  );
  assert.match(running.label, /running/);
  const stalled = describeCommandStatus(
    { status: "ACKNOWLEDGED", expiresAtEpochMs: NOW + 1000, acknowledgedAtEpochMs: NOW - ACK_STALL_MS - 1 },
    NOW,
  );
  assert.match(stalled.label, /no result reported/);
  assert.equal(stalled.tone, "warning");
});

test("executed is only 'verified' when the server verified the device signature", () => {
  assert.match(
    describeCommandStatus({ status: "EXECUTED", expiresAtEpochMs: NOW, resultVerified: true }, NOW).label,
    /verified/,
  );
  assert.match(
    describeCommandStatus({ status: "EXECUTED", expiresAtEpochMs: NOW, resultVerified: false }, NOW).label,
    /unverified/,
  );
});

test("online status follows last-seen, not a stored flag", () => {
  assert.equal(isDeviceOnline(NOW - 1000, NOW), true);
  assert.equal(isDeviceOnline(NOW - DEVICE_ONLINE_WINDOW_MS - 1, NOW), false);
  assert.equal(isDeviceOnline(undefined, NOW), false);
});

test("older records for the same phone model are flagged as possible duplicates, newest kept", () => {
  const stale = findPossibleDuplicateDeviceIds([
    { deviceId: "old", manufacturer: "vivo", model: "I2202", lastSeenEpochMs: NOW - 86_400_000 },
    { deviceId: "new", manufacturer: "vivo", model: "I2202", lastSeenEpochMs: NOW },
    { deviceId: "other", manufacturer: "samsung", model: "S1", lastSeenEpochMs: NOW - 5 },
  ]);
  assert.deepEqual([...stale], ["old"]);
});
