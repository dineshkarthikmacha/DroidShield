package com.droidshield.data

import com.droidshield.core.models.CommandType
import com.droidshield.core.models.RemoteCommand
import com.droidshield.core.security.CommandReplayGuard
import com.droidshield.core.security.ReplayCheckResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class DataUnitTest {
    @Test
    fun sha256HashesOwnerPinDeterministically() {
        val hash1 = CommandReplayGuard.sha256("2468")
        val hash2 = CommandReplayGuard.sha256("2468")
        val other = CommandReplayGuard.sha256("1357")
        assertEquals(64, hash1.length)
        assertEquals(hash1, hash2)
        assertNotEquals(hash1, other)
    }

    @Test
    fun generatedNonceMeetsMinimumLengthPolicy() {
        val nonce = CommandReplayGuard.generateNonce()
        val guard = CommandReplayGuard({ emptySet() }, {})
        val cmd = RemoteCommand(
            commandId = "cmd-test",
            deviceId = "dev-1",
            commandType = CommandType.SYNC_LOCATION,
            nonce = nonce,
            issuedAtEpochMs = 10_000L,
            expiresAtEpochMs = 70_000L,
        )
        assertEquals(
            ReplayCheckResult.Accepted,
            guard.validateAndConsume(cmd, expectedDeviceId = "dev-1", nowEpochMs = 20_000L),
        )
    }
}
