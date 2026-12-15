package com.droidshield.core.security

import java.security.MessageDigest

/**
 * Canonical messages signed by the device key. These strings MUST match
 * backend/firebase/functions/src/deviceAuth.ts byte for byte (UTF-8, "\n"-joined).
 */
object CommandSigning {
    const val CLAIM_PREFIX = "DROIDSHIELD-CLAIM-V1"
    const val COMPLETE_PREFIX = "DROIDSHIELD-COMPLETE-V1"
    const val ENROLL_PREFIX = "DROIDSHIELD-ENROLL-V1"

    fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun claimMessage(commandId: String, deviceId: String, nonce: String, signedAtEpochMs: Long): String =
        listOf(CLAIM_PREFIX, commandId, deviceId, nonce, signedAtEpochMs.toString()).joinToString("\n")

    fun completeMessage(
        commandId: String,
        deviceId: String,
        nonce: String,
        status: String,
        resultMessage: String,
        signedAtEpochMs: Long,
    ): String = listOf(
        COMPLETE_PREFIX, commandId, deviceId, nonce, status, sha256Hex(resultMessage), signedAtEpochMs.toString(),
    ).joinToString("\n")

    fun enrollMessage(deviceId: String, ownerUid: String, registrationNonce: String, signedAtEpochMs: Long): String =
        listOf(ENROLL_PREFIX, deviceId, ownerUid, registrationNonce, signedAtEpochMs.toString()).joinToString("\n")
}
