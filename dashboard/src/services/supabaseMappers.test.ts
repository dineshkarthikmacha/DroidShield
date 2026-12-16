import assert from "node:assert/strict";
import test from "node:test";
import {
  mapCommandRow,
  mapCommandStatus,
  mapDeviceRow,
  mapEvidenceRow,
  mapIncidentRow,
  mapSecurityEventRow,
  upsertById,
} from "./supabaseMappers.ts";
import type { CommandRow, DeviceRow, IncidentRow } from "./supabaseMappers.ts";
import { describeCommandStatus } from "./commandLifecycle.ts";

const device = (over: Partial<DeviceRow> = {}): DeviceRow => ({
  id: "dev-1", owner_id: "own-1", model: "vivo i2202", os_version: "Android 14", public_key: "abc",
  battery: 80, latitude: 17.385, longitude: 78.4867, service_status: "RUNNING",
  last_seen: "2026-12-16T10:00:00.000Z", stolen_mode: false, ...over,
});
const command = (over: Partial<CommandRow> = {}): CommandRow => ({
  id: "c-1", device_id: "dev-1", type: "remote_alarm", status: "PENDING", nonce: "n".repeat(32),
  created_at: "2026-12-16T10:00:00.000Z", executed_at: null, expires_at: "2026-12-16T10:05:00.000Z",
  result_message: null, ...over,
});

test("device row maps real fields and reports key enrollment", () => {
  const d = mapDeviceRow(device());
  assert.equal(d.deviceId, "dev-1");
  assert.equal(d.keyEnrolled, true);
  assert.equal(d.battery, 80);
  assert.equal(d.lastKnownLocation?.latitude, 17.385);
  assert.equal(d.lastSeenEpochMs, Date.parse("2026-12-16T10:00:00.000Z"));
  assert.equal(mapDeviceRow(device({ public_key: null })).keyEnrolled, false);
  assert.equal(mapDeviceRow(device()).serviceStatus, "RUNNING");
});

test("missing, out-of-range or 0,0 coordinates never become a map position", () => {
  for (const bad of [{ latitude: null, longitude: null }, { latitude: 0, longitude: 0 }, { latitude: 91, longitude: 10 }, { latitude: 10, longitude: 181 }]) {
    assert.equal(mapDeviceRow(device(bad)).lastKnownLocation, undefined);
  }
});

test("each new fix gets a distinct id so the session track grows", () => {
  const a = mapDeviceRow(device({ last_seen: "2026-12-16T10:00:00.000Z" })).lastKnownLocation!;
  const b = mapDeviceRow(device({ last_seen: "2026-12-16T10:01:00.000Z" })).lastKnownLocation!;
  assert.notEqual(a.locationId, b.locationId);
});

test("backend CLAIMED is shown as ACKNOWLEDGED, other statuses pass through", () => {
  assert.equal(mapCommandStatus("CLAIMED"), "ACKNOWLEDGED");
  assert.equal(mapCommandStatus("PENDING"), "PENDING");
  assert.equal(mapCommandStatus("EXECUTED"), "EXECUTED");
  assert.equal(mapCommandStatus("FAILED"), "FAILED");
});

test("only a stored EXECUTED is marked verified, and a pending row is never success", () => {
  const exec = mapCommandRow(command({ status: "EXECUTED", result_message: "Alarm started." }), "own-1");
  assert.equal(exec.resultVerified, true);
  assert.equal(exec.resultMessage, "Alarm started.");
  assert.match(describeCommandStatus(exec).label, /verified/);

  const pending = mapCommandRow(command(), "own-1");
  assert.equal(pending.resultVerified, undefined);
  assert.notEqual(describeCommandStatus(pending, Date.parse("2026-12-16T10:01:00.000Z")).tone, "success");
});

test("an unclaimed command past expires_at is displayed as expired", () => {
  const c = mapCommandRow(command(), "own-1");
  assert.match(describeCommandStatus(c, Date.parse("2026-12-16T10:06:00.000Z")).label, /Expired/);
});

test("all backend command types survive mapping unchanged", () => {
  for (const type of [
    "remote_alarm", "alarm_stop", "remote_lock", "remote_power_off", "capture_evidence",
    "auto_capture_on", "auto_capture_off", "mark_stolen", "clear_stolen", "sync_location",
    "location_tracking_on", "location_tracking_off",
  ] as const) {
    assert.equal(mapCommandRow(command({ type }), "own-1").commandType, type);
  }
});

test("device mapper exposes remote tracking, capture and alarm state", () => {
  const d = mapDeviceRow(device({
    location_tracking_enabled: true,
    auto_capture_enabled: true,
    alarm_active: true,
  }));
  assert.equal(d.locationTrackingEnabled, true);
  assert.equal(d.autoCaptureEnabled, true);
  assert.equal(d.alarmActive, true);
});

const incident = (over: Partial<IncidentRow> = {}): IncidentRow => ({
  id: "i-1", device_id: "dev-1", event_type: "FAILED_UNLOCK", evidence_path: null, metadata: {},
  created_at: "2026-12-16T10:00:00.000Z", ...over,
});

test("incident severity is UNSPECIFIED unless the device supplied one", () => {
  assert.equal(mapIncidentRow(incident()).severity, "UNSPECIFIED");
  assert.equal(mapIncidentRow(incident({ metadata: { severity: "high", summary: "3 failed unlocks" } })).severity, "HIGH");
  assert.equal(mapIncidentRow(incident({ metadata: { severity: "bogus" } })).severity, "UNSPECIFIED");
  assert.equal(mapIncidentRow(incident({ metadata: { summary: "x" } })).summary, "x");
});

test("evidence exists only for incidents with an uploaded file", () => {
  assert.equal(mapEvidenceRow(incident()), null);
  const ev = mapEvidenceRow(incident({ evidence_path: "own-1/dev-1/photo.jpg" }), "https://signed");
  assert.equal(ev?.downloadUrl, "https://signed");
  assert.equal(ev?.mimeType, "image/jpeg");
  assert.equal(mapEvidenceRow(incident({ evidence_path: "own-1/dev-1/clip.mp4" }))?.mimeType, "video/mp4");
});

test("security events become readable audit rows", () => {
  const e = mapSecurityEventRow({
    id: "e-1", device_id: null, event_type: "command_claimed",
    details: { commandId: "c-1", type: "remote_alarm" }, created_at: "2026-12-16T10:00:00.000Z",
  });
  assert.equal(e.action, "command_claimed");
  assert.equal(e.deviceId, undefined);
  assert.match(e.detail ?? "", /commandId=c-1/);
  assert.equal(mapSecurityEventRow({ id: "e-2", device_id: "d", event_type: "x", details: {}, created_at: "2026-12-16T10:00:00.000Z" }).detail, undefined);
});

test("realtime merge replaces by id, sorts newest first and caps the list", () => {
  type R = { id: string; ts: number; v: string };
  const id = (r: R) => r.id, ts = (r: R) => r.ts;
  let list: R[] = [];
  list = upsertById(list, { id: "a", ts: 1, v: "old" }, id, ts, 2);
  list = upsertById(list, { id: "b", ts: 3, v: "b" }, id, ts, 2);
  list = upsertById(list, { id: "a", ts: 1, v: "new" }, id, ts, 2);
  assert.deepEqual(list.map((r) => `${r.id}:${r.v}`), ["b:b", "a:new"]);
  list = upsertById(list, { id: "c", ts: 9, v: "c" }, id, ts, 2);
  assert.deepEqual(list.map((r) => r.id), ["c", "b"]);
});
