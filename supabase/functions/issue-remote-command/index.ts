import { AuthError, DEFAULT_COMMAND_TTL_MS, logEvent, MAX_COMMAND_TTL_MS, MIN_COMMAND_TTL_MS, normalizeCommandType, requireId, serveJson, str } from "./shared.ts";

serveJson(async (d, { admin, uid, now }) => {
  const deviceId = requireId(str(d.deviceId), "deviceId");
  const commandType = normalizeCommandType(str(d.commandType));
  const nonce = str(d.nonce);
  if (!commandType) throw new AuthError("invalid-argument", "UNSUPPORTED_COMMAND");
  if (nonce.trim().length < 16 || nonce.length > 256) throw new AuthError("invalid-argument", "INVALID_NONCE");
  let ttlMs = DEFAULT_COMMAND_TTL_MS;
  if (d.ttlMs !== undefined) {
    ttlMs = Number(d.ttlMs);
    if (!Number.isFinite(ttlMs) || ttlMs < MIN_COMMAND_TTL_MS || ttlMs > MAX_COMMAND_TTL_MS) throw new AuthError("invalid-argument", "ttlMs must be between 30 seconds and 15 minutes.");
  }

  const { data: device, error: devErr } = await admin.from("devices").select("id, owner_id, public_key").eq("id", deviceId).maybeSingle();
  if (devErr) throw new Error(devErr.message);
  if (!device || device.owner_id !== uid) throw new AuthError("permission-denied", "OWNERSHIP_MISMATCH");
  if (!device.public_key) throw new AuthError("failed-precondition", "DEVICE_NOT_ENROLLED");

  // The unique index on commands.nonce is the replay guard: a reused nonce cannot create a second command.
  const expiresAt = new Date(now + ttlMs).toISOString();
  const { data, error } = await admin.from("commands")
    .insert({ device_id: deviceId, owner_id: uid, type: commandType, nonce, status: "PENDING", expires_at: expiresAt })
    .select("id, created_at").single();
  if (error) {
    if (error.code === "23505") throw new AuthError("permission-denied", "REPLAY_DETECTED");
    throw new Error(error.message);
  }
  await logEvent(admin, { owner_id: uid, device_id: deviceId, event_type: "command_issued", details: { commandId: data.id, type: commandType } });
  return { commandId: data.id, nonce, status: "PENDING" as const, type: commandType, expiresAt };
});
