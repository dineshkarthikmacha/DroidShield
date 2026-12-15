import { getMessaging } from "firebase-admin/messaging";
import { getAuth } from "firebase-admin/auth";
import * as nodemailer from "nodemailer";
import { buildSanitizedIncidentEmailBody, canSendAlertEmail } from "./validation";

export interface PushCommandPayload {
  fcmToken: string;
  commandId: string;
  deviceId: string;
  commandType: string;
  nonce: string;
  issuedAtEpochMs: number;
  expiresAtEpochMs: number;
}

export async function sendHighPriorityCommandPush(payload: PushCommandPayload): Promise<string> {
  return getMessaging().send({
    token: payload.fcmToken,
    android: {
      priority: "high",
      ttl: Math.max(0, payload.expiresAtEpochMs - Date.now()),
    },
    data: {
      kind: "REMOTE_COMMAND",
      commandId: payload.commandId,
      deviceId: payload.deviceId,
      commandType: payload.commandType,
      nonce: payload.nonce,
      issuedAtEpochMs: String(payload.issuedAtEpochMs),
      expiresAtEpochMs: String(payload.expiresAtEpochMs),
    },
  });
}

export async function sendOwnerAlertPush(params: {
  fcmToken: string;
  title: string;
  body: string;
  incidentId: string;
  deviceId: string;
}): Promise<string> {
  return getMessaging().send({
    token: params.fcmToken,
    notification: {
      title: params.title,
      body: params.body,
    },
    android: {
      priority: "high",
    },
    data: {
      kind: "SECURITY_INCIDENT",
      incidentId: params.incidentId,
      deviceId: params.deviceId,
    },
  });
}

export async function sendVerifiedOwnerEmailIfConfigured(params: {
  ownerUid: string;
  targetEmail: string | undefined;
  deviceName: string;
  incidentType: string;
  severity: string;
  occurredAtEpochMs: number;
  summary: string;
}): Promise<{ sent: boolean; reason?: string }> {
  const smtpHost = process.env.DROIDSHIELD_SMTP_HOST;
  const smtpUser = process.env.DROIDSHIELD_SMTP_USER;
  const smtpPass = process.env.DROIDSHIELD_SMTP_PASS;
  const smtpPort = Number(process.env.DROIDSHIELD_SMTP_PORT ?? "587");
  const fromAddress = process.env.DROIDSHIELD_SMTP_FROM ?? smtpUser;

  if (!smtpHost || !smtpUser || !smtpPass || !fromAddress) {
    return { sent: false, reason: "SMTP_NOT_CONFIGURED" };
  }

  const userRecord = await getAuth().getUser(params.ownerUid);
  const allowed = canSendAlertEmail({
    ownerEmail: userRecord.email,
    ownerEmailVerified: userRecord.emailVerified,
    targetEmail: params.targetEmail ?? userRecord.email,
    includeEvidenceDetails: false,
  });

  if (!allowed || !userRecord.email) {
    return { sent: false, reason: "UNVERIFIED_OR_MISMATCHED_RECIPIENT" };
  }

  const transporter = nodemailer.createTransport({
    host: smtpHost,
    port: smtpPort,
    secure: smtpPort === 465,
    auth: { user: smtpUser, pass: smtpPass },
  });

  await transporter.sendMail({
    from: fromAddress,
    to: userRecord.email,
    subject: `[DroidShield][${params.severity}] ${params.incidentType} on ${params.deviceName}`,
    text: buildSanitizedIncidentEmailBody({
      deviceName: params.deviceName,
      incidentType: params.incidentType,
      severity: params.severity,
      occurredAtIso: new Date(params.occurredAtEpochMs).toISOString(),
      summary: params.summary,
    }),
  });

  return { sent: true };
}
