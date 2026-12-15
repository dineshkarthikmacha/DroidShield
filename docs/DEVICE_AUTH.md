# Device-bound command authorization (ECDSA P-256)

The earlier ECDSA work was not present in any branch of this repository (searched `main`,
`audit/engineering-completion`, `fix/remote-command-idempotent-claim` and the file system), so it was
re-implemented here. If you still have the original locally, diff it against this design.

## Flow
1. Dashboard -> `issueRemoteCommand` (callable, authenticated, owner+device checked, nonce reserved in a
   transaction) -> `commands/{id}` status `PENDING`. **Clients cannot create or update commands (rules).**
2. `onCommandDocumentCreated` sends a high-priority FCM data message (wake-up only) and marks `DELIVERED`.
3. Android listener sees the command -> `claimRemoteCommand` callable with an ECDSA signature
   over `DROIDSHIELD-CLAIM-V1\ncommandId\ndeviceId\nnonce\nsignedAt`. The server verifies it against the enrolled
   public key in a transaction and moves `PENDING|DELIVERED -> ACKNOWLEDGED` exactly once.
   Duplicates return `ALREADY_CLAIMED` (ignored, not a security rejection). Expired commands become `REJECTED`.
4. Only after `CLAIMED` does the phone execute (alarm, lock, ...).
5. Phone -> `completeRemoteCommand` with a signature over status + SHA-256(result text). The server verifies it
   and only then records `EXECUTED | FAILED | REJECTED` with `resultVerified: true`.

## Enrollment and revocation
- Key: EC P-256 in the AndroidKeystore (StrongBox when available), non-exportable.
- `enrollDeviceKey`: owner-authenticated, device must belong to caller, proof-of-possession signature required.
  Same key again = idempotent. A different key is refused until the owner calls `revokeDeviceKey`.
- `revokeDeviceKey`: owner only. Revoked keys can no longer claim or complete; a fresh key can then be enrolled.
- `deviceKeys/*` is server-only (rules deny all client access).

## Known limits
- At-most-once execution: if the app dies after claiming but before completing, the command stays `ACKNOWLEDGED`
  (the dashboard shows "no result reported" after 2 min). It is never silently re-run.
- Signature timestamp window is 5 minutes.
- The dashboard has no "revoke key" button yet; call the `revokeDeviceKey` callable (Firebase console / script).
