import assert from "node:assert/strict";
import { generateKeyPairSync, sign } from "node:crypto";
import test from "node:test";
import {
  AuthError,
  claimCommandLogic,
  claimMessage,
  completeCommandLogic,
  completeMessage,
  enrollDeviceKeyLogic,
  enrollMessage,
  revokeDeviceKeyLogic,
  type DeviceAuthTx,
  type StoredCommand,
  type StoredDeviceKey,
} from "../src/deviceAuth.ts";

const NOW = 1_800_000_000_000;
const OWNER = "owner-1";
const OTHER = "owner-2";
const DEVICE = "device-1";

function newKey() {
  const { publicKey, privateKey } = generateKeyPairSync("ec", { namedCurve: "P-256" });
  const spki = publicKey.export({ type: "spki", format: "der" }).toString("base64");
  // Node's default ECDSA output is DER, identical to Android's SHA256withECDSA.
  const signMsg = (m: string) => sign("sha256", Buffer.from(m, "utf8"), privateKey).toString("base64");
  return { spki, signMsg };
}

class FakeStore {
  commands = new Map<string, StoredCommand>();
  keys = new Map<string, StoredDeviceKey>();
  deviceOwners = new Map<string, string>([[DEVICE, OWNER]]);
  audits: Array<Record<string, unknown>> = [];
  private lock: Promise<unknown> = Promise.resolve();

  /** Serialises transactions, like Firestore retrying conflicting transactions. */
  run<T>(fn: (tx: DeviceAuthTx) => Promise<T>): Promise<T> {
    const result = this.lock.then(async () => {
      const staged: Array<() => void> = [];
      const tx: DeviceAuthTx = {
        getCommand: async (id) => {
          const c = this.commands.get(id);
          return c ? structuredClone(c) : undefined;
        },
        updateCommand: (id, patch) => staged.push(() => Object.assign(this.commands.get(id)!, patch)),
        getDeviceKey: async (id) => {
          const k = this.keys.get(id);
          return k ? structuredClone(k) : undefined;
        },
        setDeviceKey: (id, k) => staged.push(() => this.keys.set(id, k)),
        deviceOwnerUid: async (id) => this.deviceOwners.get(id),
        audit: (e) => staged.push(() => this.audits.push(e)),
      };
      const out = await fn(tx);
      staged.forEach((s) => s());
      return out;
    });
    this.lock = result.catch(() => undefined);
    return result;
  }
}

function seedCommand(store: FakeStore, over: Partial<StoredCommand> = {}): StoredCommand {
  const cmd: StoredCommand = {
    commandId: "cmd-1",
    ownerUid: OWNER,
    deviceId: DEVICE,
    commandType: "ALARM_START",
    status: "DELIVERED",
    nonce: "n".repeat(32),
    issuedAtEpochMs: NOW - 1000,
    expiresAtEpochMs: NOW + 300_000,
    ...over,
  };
  store.commands.set(cmd.commandId, cmd);
  return cmd;
}

async function enrolled(store: FakeStore) {
  const k = newKey();
  const reg = "r".repeat(32);
  const res = await store.run((tx) =>
    enrollDeviceKeyLogic(tx, {
      callerUid: OWNER,
      deviceId: DEVICE,
      publicKeySpkiB64: k.spki,
      registrationNonce: reg,
      signedAtEpochMs: NOW,
      signatureB64: k.signMsg(
        enrollMessage({ deviceId: DEVICE, ownerUid: OWNER, registrationNonce: reg, signedAtEpochMs: NOW }),
      ),
      nowEpochMs: NOW,
    }),
  );
  assert.equal(res.outcome, "ENROLLED");
  return k;
}

function claimReq(k: ReturnType<typeof newKey>, cmd: StoredCommand, over: Record<string, unknown> = {}) {
  const signedAtEpochMs = (over.signedAtEpochMs as number) ?? NOW;
  return {
    callerUid: OWNER,
    commandId: cmd.commandId,
    deviceId: DEVICE,
    signedAtEpochMs,
    signatureB64: k.signMsg(
      claimMessage({ commandId: cmd.commandId, deviceId: DEVICE, nonce: cmd.nonce, signedAtEpochMs }),
    ),
    nowEpochMs: NOW,
    ...over,
  };
}

async function rejectsWith(p: Promise<unknown>, message: string) {
  await assert.rejects(p, (e: unknown) => e instanceof AuthError && e.message === message, message);
}

// ------------------------------------------------------------ enrollment

test("enrollment requires proof of possession of the private key", async () => {
  const store = new FakeStore();
  const real = newKey();
  const attacker = newKey();
  const reg = "r".repeat(32);
  await rejectsWith(
    store.run((tx) =>
      enrollDeviceKeyLogic(tx, {
        callerUid: OWNER,
        deviceId: DEVICE,
        publicKeySpkiB64: real.spki,
        registrationNonce: reg,
        signedAtEpochMs: NOW,
        signatureB64: attacker.signMsg(
          enrollMessage({ deviceId: DEVICE, ownerUid: OWNER, registrationNonce: reg, signedAtEpochMs: NOW }),
        ),
        nowEpochMs: NOW,
      }),
    ),
    "ENROLLMENT_SIGNATURE_INVALID",
  );
});

test("enrollment is refused for a device owned by a different account", async () => {
  const store = new FakeStore();
  const k = newKey();
  const reg = "r".repeat(32);
  await rejectsWith(
    store.run((tx) =>
      enrollDeviceKeyLogic(tx, {
        callerUid: OTHER,
        deviceId: DEVICE,
        publicKeySpkiB64: k.spki,
        registrationNonce: reg,
        signedAtEpochMs: NOW,
        signatureB64: k.signMsg(
          enrollMessage({ deviceId: DEVICE, ownerUid: OTHER, registrationNonce: reg, signedAtEpochMs: NOW }),
        ),
        nowEpochMs: NOW,
      }),
    ),
    "DEVICE_NOT_OWNED_BY_CALLER",
  );
});

test("an active key cannot be silently replaced; re-enrollment works only after revocation", async () => {
  const store = new FakeStore();
  await enrolled(store);
  const replacement = newKey();
  const reg = "q".repeat(32);
  const enrollReplacement = () =>
    store.run((tx) =>
      enrollDeviceKeyLogic(tx, {
        callerUid: OWNER,
        deviceId: DEVICE,
        publicKeySpkiB64: replacement.spki,
        registrationNonce: reg,
        signedAtEpochMs: NOW,
        signatureB64: replacement.signMsg(
          enrollMessage({ deviceId: DEVICE, ownerUid: OWNER, registrationNonce: reg, signedAtEpochMs: NOW }),
        ),
        nowEpochMs: NOW,
      }),
    );
  await rejectsWith(enrollReplacement(), "KEY_ALREADY_ENROLLED_REVOKE_FIRST");
  await store.run((tx) => revokeDeviceKeyLogic(tx, { callerUid: OWNER, deviceId: DEVICE, nowEpochMs: NOW }));
  assert.equal((await enrollReplacement()).outcome, "ENROLLED");
});

test("malformed or non-P-256 public keys are rejected", async () => {
  const store = new FakeStore();
  const rsa = generateKeyPairSync("rsa", { modulusLength: 2048 }).publicKey
    .export({ type: "spki", format: "der" })
    .toString("base64")
    .slice(0, 380);
  for (const bad of ["", "not-base64!!", rsa]) {
    await assert.rejects(
      store.run((tx) =>
        enrollDeviceKeyLogic(tx, {
          callerUid: OWNER,
          deviceId: DEVICE,
          publicKeySpkiB64: bad,
          registrationNonce: "r".repeat(32),
          signedAtEpochMs: NOW,
          signatureB64: "AAAA",
          nowEpochMs: NOW,
        }),
      ),
      AuthError,
    );
  }
});

// ------------------------------------------------------------ claim

test("a correctly signed claim moves the command to ACKNOWLEDGED", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  const res = await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  assert.deepEqual(res, { outcome: "CLAIMED", commandType: "ALARM_START" });
  assert.equal(store.commands.get(cmd.commandId)!.status, "ACKNOWLEDGED");
});

test("duplicate delivery is ALREADY_CLAIMED, not a rejection, and does not re-execute", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  const second = await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  assert.equal(second.outcome, "ALREADY_CLAIMED");
  assert.equal(store.commands.get(cmd.commandId)!.status, "ACKNOWLEDGED");
});

test("concurrent claims: exactly one caller wins", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  const results = await Promise.all(
    Array.from({ length: 10 }, () => store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)))),
  );
  assert.equal(results.filter((r) => r.outcome === "CLAIMED").length, 1);
  assert.equal(results.filter((r) => r.outcome === "ALREADY_CLAIMED").length, 9);
});

test("expired commands are rejected server-side and never claimed", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store, { expiresAtEpochMs: NOW - 1 });
  const res = await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  assert.equal(res.outcome, "EXPIRED");
  const stored = store.commands.get(cmd.commandId)!;
  assert.equal(stored.status, "REJECTED");
  assert.equal(stored.resultMessage, "COMMAND_EXPIRED");
});

test("a claim signed by a different key is rejected (forged device)", async () => {
  const store = new FakeStore();
  await enrolled(store);
  const forger = newKey();
  const cmd = seedCommand(store);
  await rejectsWith(store.run((tx) => claimCommandLogic(tx, claimReq(forger, cmd))), "CLAIM_SIGNATURE_INVALID");
  assert.equal(store.commands.get(cmd.commandId)!.status, "DELIVERED");
});

test("a signature for one command cannot be replayed on another", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const a = seedCommand(store, { commandId: "cmd-a", nonce: "a".repeat(32) });
  const b = seedCommand(store, { commandId: "cmd-b", nonce: "b".repeat(32) });
  const sigForA = claimReq(k, a).signatureB64;
  await rejectsWith(
    store.run((tx) => claimCommandLogic(tx, { ...claimReq(k, b), signatureB64: sigForA })),
    "CLAIM_SIGNATURE_INVALID",
  );
});

test("another account cannot claim the owner's command", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await rejectsWith(
    store.run((tx) => claimCommandLogic(tx, { ...claimReq(k, cmd), callerUid: OTHER })),
    "COMMAND_NOT_OWNED_BY_CALLER",
  );
});

test("claims from a revoked or never-enrolled device are rejected", async () => {
  const store = new FakeStore();
  const cmd = seedCommand(store);
  const unenrolled = newKey();
  await rejectsWith(store.run((tx) => claimCommandLogic(tx, claimReq(unenrolled, cmd))), "DEVICE_NOT_ENROLLED");

  const k = await enrolled(store);
  await store.run((tx) => revokeDeviceKeyLogic(tx, { callerUid: OWNER, deviceId: DEVICE, nowEpochMs: NOW }));
  await rejectsWith(store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd))), "DEVICE_KEY_REVOKED");
  assert.equal(store.commands.get(cmd.commandId)!.status, "DELIVERED");
});

test("claims with a stale or future signature timestamp are rejected", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  for (const skew of [-10 * 60_000, 10 * 60_000]) {
    await rejectsWith(
      store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd, { signedAtEpochMs: NOW + skew }))),
      "SIGNATURE_TIMESTAMP_OUT_OF_RANGE",
    );
  }
});

test("unauthenticated claims are rejected", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await assert.rejects(
    store.run((tx) => claimCommandLogic(tx, { ...claimReq(k, cmd), callerUid: undefined })),
    (e: unknown) => e instanceof AuthError && e.code === "unauthenticated",
  );
});

// ------------------------------------------------------------ completion

function completeReq(
  k: ReturnType<typeof newKey>,
  cmd: StoredCommand,
  over: Record<string, unknown> = {},
) {
  const status = (over.status as string) ?? "EXECUTED";
  const resultMessage = (over.resultMessage as string) ?? "Alarm started.";
  return {
    callerUid: OWNER,
    commandId: cmd.commandId,
    deviceId: DEVICE,
    status,
    resultMessage,
    signedAtEpochMs: NOW,
    signatureB64: k.signMsg(
      completeMessage({
        commandId: cmd.commandId,
        deviceId: DEVICE,
        nonce: cmd.nonce,
        status,
        resultMessage,
        signedAtEpochMs: NOW,
      }),
    ),
    nowEpochMs: NOW,
    ...over,
  };
}

test("a signed completion after a claim records the verified result", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  const res = await store.run((tx) => completeCommandLogic(tx, completeReq(k, cmd)));
  assert.equal(res.outcome, "COMPLETED");
  const stored = store.commands.get(cmd.commandId)!;
  assert.equal(stored.status, "EXECUTED");
  assert.equal(stored.resultVerified, true);
  assert.equal(stored.resultMessage, "Alarm started.");
});

test("a command that was never claimed cannot be reported as executed", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await assert.rejects(
    store.run((tx) => completeCommandLogic(tx, completeReq(k, cmd))),
    (e: unknown) => e instanceof AuthError && e.message === "COMMAND_NOT_CLAIMED",
  );
  assert.equal(store.commands.get(cmd.commandId)!.status, "DELIVERED");
});

test("a tampered result message or status fails signature verification", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  const honest = completeReq(k, cmd, { status: "FAILED", resultMessage: "Device Admin not active." });
  await rejectsWith(
    store.run((tx) => completeCommandLogic(tx, { ...honest, status: "EXECUTED" })),
    "COMPLETE_SIGNATURE_INVALID",
  );
  await rejectsWith(
    store.run((tx) => completeCommandLogic(tx, { ...honest, resultMessage: "Locked successfully." })),
    "COMPLETE_SIGNATURE_INVALID",
  );
  assert.equal(store.commands.get(cmd.commandId)!.status, "ACKNOWLEDGED");
});

test("completion is idempotent and cannot overwrite a terminal result", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  await store.run((tx) => completeCommandLogic(tx, completeReq(k, cmd)));
  const again = await store.run((tx) =>
    completeCommandLogic(tx, completeReq(k, cmd, { status: "FAILED", resultMessage: "late" })),
  );
  assert.equal(again.outcome, "ALREADY_COMPLETED");
  assert.equal(store.commands.get(cmd.commandId)!.status, "EXECUTED");
});

test("completion from a revoked key or another account is rejected", async () => {
  const store = new FakeStore();
  const k = await enrolled(store);
  const cmd = seedCommand(store);
  await store.run((tx) => claimCommandLogic(tx, claimReq(k, cmd)));
  await rejectsWith(
    store.run((tx) => completeCommandLogic(tx, { ...completeReq(k, cmd), callerUid: OTHER })),
    "COMMAND_NOT_OWNED_BY_CALLER",
  );
  await store.run((tx) => revokeDeviceKeyLogic(tx, { callerUid: OWNER, deviceId: DEVICE, nowEpochMs: NOW }));
  await rejectsWith(store.run((tx) => completeCommandLogic(tx, completeReq(k, cmd))), "DEVICE_KEY_REVOKED");
});

test("only the owner can revoke a device key", async () => {
  const store = new FakeStore();
  await enrolled(store);
  await rejectsWith(
    store.run((tx) => revokeDeviceKeyLogic(tx, { callerUid: OTHER, deviceId: DEVICE, nowEpochMs: NOW })),
    "NOT_DEVICE_OWNER",
  );
});
