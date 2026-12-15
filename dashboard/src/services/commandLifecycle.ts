import type { CommandStatus, DeviceRecord, RemoteCommandRecord } from "../types/droidshield.ts";

export type Tone = "neutral" | "progress" | "success" | "danger" | "warning";

export interface CommandStatusView {
  label: string;
  tone: Tone;
  final: boolean;
}

/** Heartbeat is every 3-5 min; allow some slack before calling a device offline. */
export const DEVICE_ONLINE_WINDOW_MS = 8 * 60_000;
/** A claimed command that reports nothing for this long is shown as stalled, not as running forever. */
export const ACK_STALL_MS = 2 * 60_000;

type CommandLike = Pick<RemoteCommandRecord, "status" | "expiresAtEpochMs"> &
  Partial<Pick<RemoteCommandRecord, "acknowledgedAtEpochMs">> & { resultVerified?: boolean };

/**
 * Maps the backend lifecycle to wording that never claims more than has happened.
 * "Executed" is only shown for results the server verified against the device signature.
 */
export function describeCommandStatus(cmd: CommandLike, nowMs = Date.now()): CommandStatusView {
  const status: CommandStatus = cmd.status;
  switch (status) {
    case "PENDING":
      return nowMs > cmd.expiresAtEpochMs
        ? { label: "Expired - device did not respond", tone: "danger", final: true }
        : { label: "Queued - waiting for push delivery", tone: "neutral", final: false };
    case "DELIVERED":
      return nowMs > cmd.expiresAtEpochMs
        ? { label: "Expired - device did not respond", tone: "danger", final: true }
        : { label: "Push sent - waiting for device", tone: "progress", final: false };
    case "ACKNOWLEDGED":
      return cmd.acknowledgedAtEpochMs && nowMs - cmd.acknowledgedAtEpochMs > ACK_STALL_MS
        ? { label: "Device accepted - no result reported", tone: "warning", final: false }
        : { label: "Device accepted - running", tone: "progress", final: false };
    case "EXECUTED":
      return cmd.resultVerified === false
        ? { label: "Reported executed - unverified", tone: "warning", final: true }
        : { label: "Executed on device (verified)", tone: "success", final: true };
    case "FAILED":
      return { label: "Failed on device", tone: "danger", final: true };
    case "REJECTED":
      return { label: "Rejected", tone: "danger", final: true };
    default:
      return { label: String(status), tone: "neutral", final: false };
  }
}

export function isDeviceOnline(lastSeenEpochMs: number | undefined, nowMs = Date.now()): boolean {
  return typeof lastSeenEpochMs === "number" && nowMs - lastSeenEpochMs <= DEVICE_ONLINE_WINDOW_MS;
}

/** Most recently seen first, so a reinstall's fresh record is the default selection. */
export function sortDevicesByFreshness<T extends Pick<DeviceRecord, "lastSeenEpochMs">>(devices: T[]): T[] {
  return [...devices].sort((a, b) => (b.lastSeenEpochMs ?? 0) - (a.lastSeenEpochMs ?? 0));
}

/**
 * Reinstalling the app creates a new deviceId for the same phone. Returns the ids of older
 * records that share manufacturer+model with a fresher one, so the UI can flag them as possible
 * duplicates (they are never deleted automatically).
 */
export function findPossibleDuplicateDeviceIds(
  devices: Array<Pick<DeviceRecord, "deviceId" | "manufacturer" | "model" | "lastSeenEpochMs">>,
): Set<string> {
  const groups = new Map<string, typeof devices>();
  for (const d of devices) {
    const key = `${(d.manufacturer ?? "").toLowerCase()}|${(d.model ?? "").toLowerCase()}`;
    groups.set(key, [...(groups.get(key) ?? []), d]);
  }
  const stale = new Set<string>();
  for (const group of groups.values()) {
    if (group.length < 2) continue;
    const [, ...older] = sortDevicesByFreshness(group);
    older.forEach((d) => stale.add(d.deviceId));
  }
  return stale;
}
