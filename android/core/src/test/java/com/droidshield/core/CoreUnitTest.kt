package com.droidshield.core

import com.droidshield.core.compat.DeviceCompatSnapshot
import com.droidshield.core.compat.FuntouchCompatibility
import com.droidshield.core.models.CapabilityStatus
import com.droidshield.core.models.CommandType
import com.droidshield.core.models.ProtectionPosture
import com.droidshield.core.models.RemoteCommand
import com.droidshield.core.security.CommandReplayGuard
import com.droidshield.core.security.ReplayCheckResult
import com.droidshield.core.update.CloudUpdateParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            model = "I2202",
            sdkInt = 34,
            funtouchVersion = "5.0",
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

    @Test
    fun postureNeverReportsMonitoringWhenAdminOrPermissionsMissing() {
        val unconfigured = DeviceCompatSnapshot(
            manufacturer = "vivo",
            model = "I2202",
            sdkInt = 34,
            funtouchVersion = "5.0",
            deviceAdminEnabled = false,
            batteryUnrestricted = false,
            notificationsGranted = false,
            fineLocationGranted = false,
            backgroundLocationGranted = false,
            cameraGranted = false,
        )
        val notProtected = FuntouchCompatibility.assessProtectionPosture(
            snapshot = unconfigured,
            armedRequested = false,
            monitorServiceRunning = false,
        )
        assertEquals(ProtectionPosture.NOT_PROTECTED, notProtected.posture)
        assertEquals(0, notProtected.readinessPercent)
        assertFalse(notProtected.isOperational)

        val partialWhileServiceRunning = FuntouchCompatibility.assessProtectionPosture(
            snapshot = unconfigured.copy(notificationsGranted = true),
            armedRequested = true,
            monitorServiceRunning = true,
        )
        assertEquals(ProtectionPosture.PARTIALLY_CONFIGURED, partialWhileServiceRunning.posture)
        assertFalse(partialWhileServiceRunning.isOperational)
    }

    @Test
    fun postureReportsFullyConfiguredAndMonitoringWhenPrerequisitesMet() {
        val ready = DeviceCompatSnapshot(
            manufacturer = "vivo",
            model = "I2202",
            sdkInt = 34,
            funtouchVersion = "5.0",
            deviceAdminEnabled = true,
            batteryUnrestricted = true,
            notificationsGranted = true,
            fineLocationGranted = true,
            backgroundLocationGranted = true,
            cameraGranted = true,
        )
        val configured = FuntouchCompatibility.assessProtectionPosture(
            snapshot = ready,
            armedRequested = false,
            monitorServiceRunning = false,
        )
        assertEquals(ProtectionPosture.FULLY_CONFIGURED, configured.posture)
        assertEquals(100, configured.readinessPercent)

        val monitoring = FuntouchCompatibility.assessProtectionPosture(
            snapshot = ready,
            armedRequested = true,
            monitorServiceRunning = true,
        )
        assertEquals(ProtectionPosture.MONITORING, monitoring.posture)
        assertTrue(monitoring.isOperational)

        val unavailable = FuntouchCompatibility.assessProtectionPosture(
            snapshot = ready,
            armedRequested = true,
            monitorServiceRunning = false,
        )
        assertEquals(ProtectionPosture.DEVICE_UNAVAILABLE, unavailable.posture)
        assertFalse(unavailable.isOperational)
    }

    @Test
    fun cloudUpdateParserValidatesHttpsAndVersionCode() {
        val valid = CloudUpdateParser.parseManifestJson(
            """{"versionCode": 3, "versionName": "0.3.0", "apkUrl": "https://example.web.app/updates/app.apk", "sha256": "ABCD", "releaseNotes": "OTA fix"}""",
        )
        assertNotNull(valid)
        assertTrue(CloudUpdateParser.isNewerAvailable(2, valid!!))
        assertFalse(CloudUpdateParser.isNewerAvailable(3, valid))

        val insecure = CloudUpdateParser.parseManifestJson(
            """{"versionCode": 3, "versionName": "0.3.0", "apkUrl": "http://example.com/app.apk"}""",
        )
        assertNull(insecure)
    }
}
