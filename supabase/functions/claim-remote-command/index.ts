import { AuthError, claimMessage, logEvent, requireFreshSignature, requireId, requireUuid, serveJson, str, verifyDeviceSignature } from "./shared.ts";

serveJson(async (d, { admin, uid, now }) => {
  const commandId = requireUuid(str(d.commandId), "commandId");
  const deviceId = requireId(str(d.deviceId), "deviceId");
  const signedAt = Number(d.signedAtEpochMs);
  const signature = str(d.signature);

  const { data: command, error } = await admin.from("commands").select("id, owner_id, device_id, type, status, nonce, expires_at").eq("id", commandId).maybeSingle();
  if (error) throw new Error(error.message);
  if (!command) throw new AuthError("not-found", "COMMAND_NOT_FOUND");
  if (command.owner_id !== uid) throw new AuthError("permission-denied", "COMMAND_NOT_OWNED_BY_CALLER");
  if (command.device_id !== deviceId) throw new AuthError("permission-denied", "DEVICE_ID_MISMATCH");
  const { data: device, error: devErr } = await admin.from("devices").select("owner_id, public_key").eq("id", deviceId).maybeSingle();
  if (devErr) throw new Error(devErr.message);
  if (!device?.public_key) throw new AuthError("permission-denied", "DEVICE_NOT_ENROLLED");
  if (device.owner_id !== uid) throw new AuthError("permission-denied", "DEVICE_KEY_OWNER_MISMATCH");
  requireFreshSignature(signedAt, now);

  const ok = await verifyDeviceSignature(device.public_key, claimMessage({ commandId, deviceId, nonce: command.nonce, signedAtEpochMs: signedAt }), signature);
  if (!ok) {
    console.warn("claim signature invalid", { commandId, deviceId });
    await logEvent(admin, { owner_id: uid, device_id: deviceId, event_type: "command_claim_signature_invalid", details: { commandId } });
    throw new AuthError("permission-denied", "CLAIM_SIGNATURE_INVALID");
  }

  // Duplicate delivery (push + realtime, or a retry) is legitimate and idempotent: do not execute twice.
  if (command.status !== "PENDING") return { outcome: "ALREADY_CLAIMED" as const };
  if (now > new Date(command.expires_at).getTime()) {
    await admin.from("commands").update({ status: "FAILED", result_message: "COMMAND_EXPIRED" }).eq("id", commandId).eq("status", "PENDING");
    await logEvent(admin, { owner_id: uid, device_id: deviceId, event_type: "command_expired", details: { commandId } });
    return { outcome: "EXPIRED" as const };
  }
  // Atomic compare-and-set: of N concurrent claims exactly one flips PENDING -> CLAIMED.
  const { data: won, error: upErr } = await admin.from("commands").update({ status: "CLAIMED", signature }).eq("id", commandId).eq("status", "PENDING").select("id");
  if (upErr) throw new Error(upErr.message);
  if (!won?.length) return { outcome: "ALREADY_CLAIMED" as const };
  await logEvent(admin, { owner_id: uid, device_id: deviceId, event_type: "command_claimed", details: { commandId, type: command.type } });
  return { outcome: "CLAIMED" as const, commandType: command.type };
});
