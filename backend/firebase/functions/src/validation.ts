export const ALLOWED_COMMAND_TYPES = [
  "ALARM_START",
  "ALARM_STOP",
  "LOCK_DEVICE",
  "MARK_STOLEN",
  "CLEAR_STOLEN",
  "SYNC_LOCATION",
  "CAPTURE_EVIDENCE",
] as const;

export type RemoteCommandType = (typeof ALLOWED_COMMAND_TYPES)[number];

export interface CommandValidationInput {
  callerUid: string | null | undefined;
  deviceOwnerUid: string | null | undefined;
  commandType: string;
  nonce: string;
  issuedAtEpochMs: number;
  expiresAtEpochMs: number;
  nowEpochMs: number;
  nonceAlreadyUsed: boolean;
}

export interface ValidationResult {
  valid: boolean;
  reason?: string;
}

export function validateCommandRequest(input: CommandValidationInput): ValidationResult {
  if (!input.callerUid) {
    return { valid: false, reason: "UNAUTHENTICATED" };
  }
  if (!input.deviceOwnerUid || input.callerUid !== input.deviceOwnerUid) {
    return { valid: false, reason: "OWNERSHIP_MISMATCH" };
  }
  if (!ALLOWED_COMMAND_TYPES.includes(input.commandType as RemoteCommandType)) {
    return { valid: false, reason: "UNSUPPORTED_COMMAND" };
  }
  if (!input.nonce || input.nonce.trim().length < 16) {
    return { valid: false, reason: "INVALID_NONCE" };
  }
  if (input.nonceAlreadyUsed) {
    return { valid: false, reason: "REPLAY_DETECTED" };
  }
  if (input.expiresAtEpochMs <= input.issuedAtEpochMs) {
    return { valid: false, reason: "INVALID_TTL" };
  }
  if (input.nowEpochMs > input.expiresAtEpochMs) {
    return { valid: false, reason: "COMMAND_EXPIRED" };
  }
  // Reject commands issued too far in the future (> 2 minutes clock skew)
  if (input.issuedAtEpochMs - input.nowEpochMs > 120_000) {
    return { valid: false, reason: "CLOCK_SKEW_REJECTED" };
  }
  return { valid: true };
}

export interface EmailRecipientPolicyInput {
  ownerEmail: string | null | undefined;
  ownerEmailVerified: boolean;
  targetEmail: string | null | undefined;
  includeEvidenceDetails: boolean;
}

/**
 * Ensures sensitive evidence or security notifications are never sent to
 * unverified recipients or third-party addresses that do not match the verified owner.
 */
export function canSendAlertEmail(input: EmailRecipientPolicyInput): boolean {
  if (!input.ownerEmail || !input.ownerEmailVerified || !input.targetEmail) {
    return false;
  }
  return input.ownerEmail.trim().toLowerCase() === input.targetEmail.trim().toLowerCase();
}

export function buildSanitizedIncidentEmailBody(params: {
  deviceName: string;
  incidentType: string;
  severity: string;
  occurredAtIso: string;
  summary: string;
}): string {
  // Never embed raw storage download tokens or direct evidence media URLs in email bodies.
  return [
    `DroidShield Security Alert`,
    `Device: ${params.deviceName}`,
    `Event: ${params.incidentType} (${params.severity})`,
    `Timestamp: ${params.occurredAtIso}`,
    `Summary: ${params.summary}`,
    ``,
    `Open your authenticated DroidShield Owner Dashboard to inspect any authorized evidence.`,
  ].join("\n");
}
