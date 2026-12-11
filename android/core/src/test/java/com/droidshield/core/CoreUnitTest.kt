package com.droidshield.core

import com.droidshield.core.compat.DeviceCompatSnapshot
import com.droidshield.core.compat.FuntouchCompatibility
import com.droidshield.core.models.CapabilityStatus
import com.droidshield.core.models.CommandType
import com.droidshield.core.models.RemoteCommand
import com.droidshield.core.security.CommandReplayGuard
import com.droidshield.core.security.ReplayCheckResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreUnitTest {

    @Test
    fun replayGuardAcceptsFreshValidCommandAndBlocksReplay() {
        val seen = mutableSetOf<String>()
        val guard = CommandReplayGuard(
            seenNoncesProvider = { seen.toSet() },
            recordNonce = { seen.add(it) },
        )

        val command = RemoteCommand(
            commandId = "cmd-1",
            deviceId = "iqoo-neo6-001",
            commandType = CommandType.ALARM_START,
            nonce = "0123456789abcdef0123456789abcdef",
            issuedAtEpochMs = 1_000L,
            expiresAtEpochMs = 60_000L,
        )

        val first = guard.validateAndConsume(command, expectedDeviceId = "iqoo-neo6-001", nowEpochMs = 5_000L)
        assertEquals(ReplayCheckResult.Accepted, first)

        val replay = guard.validateAndConsume(command, expectedDeviceId = "iqoo-neo6-001", nowEpochMs = 6_000L)
        assertEquals(ReplayCheckResult.Rejected("REPLAY_NONCE_DETECTED"), replay)
    }

    @Test
    fun replayGuardRejectsExpiredAndMismatchedDevice() {
        val guard = CommandReplayGuard(
            seenNoncesProvider = { emptySet() },
            recordNonce = {},
        )

        val expired = RemoteCommand(
            commandId = "cmd-2",
            deviceId = "iqoo-neo6-001",
            commandType = CommandType.LOCK_DEVICE,
            nonce = "abcdef1234567890abcdef1234567890",
            issuedAtEpochMs = 1_000L,
            expiresAtEpochMs = 10_000L,
        )
        assertEquals(
            ReplayCheckResult.Rejected("COMMAND_EXPIRED"),
            guard.validateAndConsume(expired, expectedDeviceId = "iqoo-neo6-001", nowEpochMs = 10_001L),
        )

        assertEquals(
            ReplayCheckResult.Rejected("DEVICE_ID_MISMATCH"),
            guard.validateAndConsume(expired, expectedDeviceId = "other-device", nowEpochMs = 2_000L),
        )
    }

    @Test
    fun funtouchCompatibilityReportsHonestShutdownLimitation() {
        val snapshot = DeviceCompatSnapshot(
            manufacturer = "vivo",
            model = "iQOO Neo 6",
            sdkInt = 33,
            funtouchVersion = "Funtouch OS 13",
            deviceAdminEnabled = true,
            batteryUnrestricted = false,
            notificationsGranted = true,
            fineLocationGranted = true,
            backgroundLocationGranted = false,
            cameraGranted = true,
            isDeviceOwner = false,
        )
        assertTrue(snapshot.isVivoOrIqoo)

        val caps = FuntouchCompatibility.evaluateCapabilities(snapshot).associateBy { it.id }
        assertEquals(CapabilityStatus.SUPPORTED, caps["failed_unlock_detection"]?.status)
        assertEquals(CapabilityStatus.REQUIRES_SETUP, caps["funtouch_background"]?.status)
        assertEquals(CapabilityStatus.UNSUPPORTED_BY_OS, caps["shutdown_menu_block"]?.status)
    }
}
