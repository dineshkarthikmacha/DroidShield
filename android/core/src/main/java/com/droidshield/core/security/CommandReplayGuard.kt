package com.droidshield.core.security

import com.droidshield.core.models.RemoteCommand
import java.security.MessageDigest
import java.security.SecureRandom

sealed class ReplayCheckResult {
    data object Accepted : ReplayCheckResult()
    data class Rejected(val reason: String) : ReplayCheckResult()
}

/**
 * Prevents replay, expired, or misrouted remote commands from executing on the device.
 */
class CommandReplayGuard(
    private val seenNoncesProvider: () -> Set<String>,
    private val recordNonce: (String) -> Unit,
) {
    private val lock = Any()

    fun validateAndConsume(
        command: RemoteCommand,
        expectedDeviceId: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): ReplayCheckResult {
        if (command.deviceId != expectedDeviceId) {
            return ReplayCheckResult.Rejected("DEVICE_ID_MISMATCH")
        }
        if (command.nonce.trim().length < MIN_NONCE_LENGTH) {
            return ReplayCheckResult.Rejected("INVALID_NONCE")
        }
        if (command.expiresAtEpochMs <= command.issuedAtEpochMs) {
            return ReplayCheckResult.Rejected("INVALID_TTL")
        }
        if (nowEpochMs > command.expiresAtEpochMs) {
            return ReplayCheckResult.Rejected("COMMAND_EXPIRED")
        }
        if (command.issuedAtEpochMs - nowEpochMs > MAX_FUTURE_SKEW_MS) {
            return ReplayCheckResult.Rejected("CLOCK_SKEW_EXCEEDED")
        }

        synchronized(lock) {
            val seen = seenNoncesProvider()
            if (seen.contains(command.nonce)) {
                return ReplayCheckResult.Rejected("REPLAY_NONCE_DETECTED")
            }
            recordNonce(command.nonce)
        }
        return ReplayCheckResult.Accepted
    }

    companion object {
        const val MIN_NONCE_LENGTH = 16
        const val MAX_FUTURE_SKEW_MS = 120_000L

        fun generateNonce(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        fun sha256(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
