import { AuthError, enrollMessage, importP256, keyFingerprint, logEvent, requireFreshSignature, requireId, serveJson, str, verifyDeviceSignature } from "./shared.ts";

serveJson(async (d, { admin, uid, now }) => {
  const deviceId = requireId(str(d.deviceId), "deviceId");
  const publicKey = str(d.publicKey);
  const registrationNonce = str(d.registrationNonce);
  const signedAt = Number(d.signedAtEpochMs);
  if (registrationNonce.length < 16 || registrationNonce.length > 256) throw new AuthError("invalid-argument", "registrationNonce must be at least 16 characters.");
  requireFreshSignature(signedAt, now);
  await importP256(publicKey);

  // Proof of possession: the device signs with the private key whose public half it is registering.
  const ok = await verifyDeviceSignature(publicKey, enrollMessage({ deviceId, ownerUid: uid, registrationNonce, signedAtEpochMs: signedAt }), str(d.signature));
  if (!ok) throw new AuthError("permission-denied", "ENROLLMENT_SIGNATURE_INVALID");

  const read = async () => {
    const { data, error } = await admin.from("devices").select("id, owner_id, public_key").eq("id", deviceId).maybeSingle();
    if (error) throw new Error(error.message);
    return data;
  };
  const decide = (existing: string | null | undefined) => {
    if (existing === publicKey) return "ALREADY_ENROLLED" as const;
    // Never silently replace an active key: the owner must remove/re-register the device first.
    throw new AuthError("already-exists", "KEY_ALREADY_ENROLLED_REVOKE_FIRST");
  };

  const device = await read();
  if (!device || device.owner_id !== uid) throw new AuthError("permission-denied", "DEVICE_NOT_OWNED_BY_CALLER");
  const fingerprint = await keyFingerprint(publicKey);
  if (device.public_key) return { outcome: decide(device.public_key), fingerprint };

  // Conditional write: only succeeds while public_key is still NULL, so concurrent enrollments cannot both win.
  const { data: updated, error } = await admin.from("devices").update({ public_key: publicKey })
    .eq("id", deviceId).eq("owner_id", uid).is("public_key", null).select("id");
  if (error) throw new Error(error.message);
  if (!updated?.length) return { outcome: decide((await read())?.public_key), fingerprint };
  await logEvent(admin, { owner_id: uid, device_id: deviceId, event_type: "device_key_enrolled", details: { fingerprint } });
  return { outcome: "ENROLLED" as const, fingerprint };
});
