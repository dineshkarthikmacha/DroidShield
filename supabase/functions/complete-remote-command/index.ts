import { AuthError, completeMessage, logEvent, MAX_RESULT_MESSAGE_CHARS, requireFreshSignature, requireId, requireUuid, serveJson, str, verifyDeviceSignature } from "./shared.ts";

// Device-reported statuses. The schema has no REJECTED state, so REJECTED is stored as FAILED
// (the device still signs the status string it actually sent).
const REPORTED = new Set(["EXECUTED", "FAILED", "REJECTED"]);

serveJson(async (d, { admin, uid, now }) => {
  const commandId = requireUuid(str(d.commandId), "commandId");
  const deviceId = requireId(str(d.deviceId), "deviceId");
  const status = str(d.status);
  const signedAt = Number(d.signedAtEpochMs);
  const signature = str(d.signature);
  if (!REPORTED.has(status)) throw new AuthError("invalid-argument", "status must be EXECUTED, FAILED or REJECTED.");
  if (typeof d.resultMessage !== "string" || d.resultMessage.length > 2000) throw new AuthError("invalid-argument", "resultMessage must be a string up to 2000 characters.");
  const resultMessage = d.resultMessage;

  const { data: command, error } = await admin.from("commands").select("id, owner_id, device_id, status, nonce").eq("id", commandId).maybeSingle();
  if (error) throw new Error(error.message);
  if (!command) throw new AuthError("not-found", "COMMAND_NOT_FOUND");
  if (command.owner_id !== uid) throw new AuthError("permission-denied", "COMMAND_NOT_OWNED_BY_CALLER");
  if (command.device_id !== deviceId) throw new AuthError("permission-denied", "DEVICE_ID_MISMATCH");
  const { data: device, error: devErr } = await admin.from("devices").select("owner_id, public_key").eq("id", deviceId).maybeSingle();
  if (devErr) throw new Error(devErr.message);
  if (!device?.public_key) throw new AuthError("permission-denied", "DEVICE_NOT_ENROLLED");
  if (device.owner_id !== uid) throw new AuthError("permission-denied", "DEVICE_KEY_OWNER_MISMATCH");
  requireFreshSignature(signedAt, now);

  // The signature covers the exact result message hash, so it cannot be altered in flight.
  const ok = await verifyDeviceSignature(device.public_key, await completeMessage({ commandId, deviceId, nonce: command.nonce, status, resultMessage, signedAtEpochMs: signedAt }), signature);
  if (!ok) {
    console.warn("complete signature invalid", { commandId, deviceId });
    await logEvent(admin, { owner_id: uid, device_id: deviceId, event_type: "command_complete_signature_invalid", details: { commandId } });
    throw new AuthError("permission-denied", "COMPLETE_SIGNATURE_INVALID");
  }

  if (command.status === "EXECUTED" || command.status === "FAILED") return { outcome: "ALREADY_COMPLETED" as const };
  if (command.status !== "CLAIMED") throw new AuthError("failed-precondition", "COMMAND_NOT_CLAIMED");

  const final = status === "EXECUTED" ? "EXECUTED" : "FAILED";
  const { data: won, error: upErr } = await admin.from("commands")
    .update({ status: final, signature, result_message: resultMessage.slice(0, MAX_RESULT_MESSAGE_CHARS), executed_at: final === "EXECUTED" ? new Date(now).toISOString() : null })
    .eq("id", commandId).eq("status", "CLAIMED").select("id");
  if (upErr) throw new Error(upErr.message);
  if (!won?.length) return { outcome: "ALREADY_COMPLETED" as const };
  await logEvent(admin, { owner_id: uid, device_id: deviceId, event_type: `command_${final.toLowerCase()}`, details: { commandId, reported: status } });
  return { outcome: "COMPLETED" as const };
});
