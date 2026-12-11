package com.droidshield.core.compat

import com.droidshield.core.models.CapabilityStatus
import com.droidshield.core.models.ProtectionAssessment
import com.droidshield.core.models.ProtectionCapability
import com.droidshield.core.models.ProtectionPosture

data class DeviceCompatSnapshot(
    val manufacturer: String,
    val model: String,
    val sdkInt: Int,
    val funtouchVersion: String,
    val deviceAdminEnabled: Boolean,
    val batteryUnrestricted: Boolean,
    val notificationsGranted: Boolean,
    val fineLocationGranted: Boolean,
    val backgroundLocationGranted: Boolean,
    val cameraGranted: Boolean,
    val overlayGranted: Boolean = false,
    val isDeviceOwner: Boolean = false,
    val batteryLevelPercent: Int = -1,
    val isCharging: Boolean = false,
    val batteryTemperatureCelsius: Float = 0f,
    val hasAccelerometer: Boolean = true,
) {
    val isVivoOrIqoo: Boolean
        get() = manufacturer.contains("vivo", ignoreCase = true) ||
            manufacturer.contains("iqoo", ignoreCase = true) ||
            model.contains("iqoo", ignoreCase = true) ||
            model.startsWith("I22", ignoreCase = true)
}

object FuntouchCompatibility {

    fun assessProtectionPosture(
        snapshot: DeviceCompatSnapshot,
        armedRequested: Boolean,
        monitorServiceRunning: Boolean,
        deviceAvailable: Boolean = true,
    ): ProtectionAssessment {
        if (!deviceAvailable) {
            return ProtectionAssessment(
                posture = ProtectionPosture.DEVICE_UNAVAILABLE,
                readinessPercent = 0,
                label = "DEVICE UNAVAILABLE",
                summary = "Device hardware or protection context is currently unavailable.",
                missingRequirements = listOf("Active device telemetry"),
                isOperational = false,
            )
        }

        val missing = mutableListOf<String>()
        var score = 0
        if (snapshot.deviceAdminEnabled) score += 25 else missing += "Device Administrator"
        if (snapshot.fineLocationGranted) score += 20 else missing += "Fine Location"
        if (snapshot.backgroundLocationGranted) score += 15 else missing += "Background Location"
        if (snapshot.notificationsGranted) score += 15 else missing += "Notifications"
        if (snapshot.batteryUnrestricted) score += 15 else missing += "Battery Unrestricted"
        if (snapshot.cameraGranted) score += 10 else missing += "Camera Access"

        val coreOperational = snapshot.deviceAdminEnabled &&
            snapshot.fineLocationGranted &&
            snapshot.notificationsGranted &&
            snapshot.batteryUnrestricted

        val anyProtectionConfigured = snapshot.deviceAdminEnabled ||
            snapshot.fineLocationGranted ||
            snapshot.notificationsGranted ||
            snapshot.batteryUnrestricted ||
            snapshot.cameraGranted

        return when {
            armedRequested && monitorServiceRunning && coreOperational -> ProtectionAssessment(
                posture = ProtectionPosture.MONITORING,
                readinessPercent = score,
                label = "MONITORING",
                summary = if (missing.isEmpty()) {
                    "Foreground monitor, Device Admin, location, and battery exemptions are active."
                } else {
                    "Monitoring active; optional setup remaining: ${missing.joinToString(", ")}."
                },
                missingRequirements = missing,
                isOperational = true,
            )

            armedRequested && !monitorServiceRunning -> ProtectionAssessment(
                posture = ProtectionPosture.DEVICE_UNAVAILABLE,
                readinessPercent = score,
                label = "DEVICE UNAVAILABLE",
                summary = "Monitoring was requested, but AntiTheftMonitorService is not running. Missing: ${missing.ifEmpty { listOf("Active foreground service") }.joinToString(", ")}.",
                missingRequirements = missing + "Active foreground service",
                isOperational = false,
            )

            !anyProtectionConfigured -> ProtectionAssessment(
                posture = ProtectionPosture.NOT_PROTECTED,
                readinessPercent = score,
                label = "NOT PROTECTED",
                summary = "Core protections are inactive. Enable Device Admin, Location, Notifications, and Battery Unrestricted.",
                missingRequirements = missing,
                isOperational = false,
            )

            coreOperational && missing.isEmpty() -> ProtectionAssessment(
                posture = ProtectionPosture.FULLY_CONFIGURED,
                readinessPercent = 100,
                label = "FULLY CONFIGURED",
                summary = "All Android & Funtouch prerequisites are verified. Arm Shield to start live monitoring.",
                missingRequirements = emptyList(),
                isOperational = false,
            )

            else -> ProtectionAssessment(
                posture = ProtectionPosture.PARTIALLY_CONFIGURED,
                readinessPercent = score,
                label = "PARTIALLY CONFIGURED",
                summary = if (monitorServiceRunning) {
                    "Foreground service running with reduced coverage. Missing: ${missing.joinToString(", ")}."
                } else {
                    "Missing required setup: ${missing.joinToString(", ")}."
                },
                missingRequirements = missing,
                isOperational = monitorServiceRunning && coreOperational,
            )
        }
    }

    fun evaluateCapabilities(snapshot: DeviceCompatSnapshot): List<ProtectionCapability> {
        val list = mutableListOf<ProtectionCapability>()

        list += ProtectionCapability(
            id = "failed_unlock_detection",
            title = "Failed Lock-Screen PIN Detection",
            status = if (snapshot.deviceAdminEnabled) CapabilityStatus.SUPPORTED else CapabilityStatus.REQUIRES_SETUP,
            detail = if (snapshot.deviceAdminEnabled) {
                "Active via DeviceAdminReceiver (watch-login policy)."
            } else {
                "Enable DroidShield Device Admin so Android reports failed unlock attempts."
            },
        )

        list += ProtectionCapability(
            id = "remote_lock",
            title = "Supported Remote Lock",
            status = if (snapshot.deviceAdminEnabled) CapabilityStatus.SUPPORTED else CapabilityStatus.REQUIRES_SETUP,
            detail = if (snapshot.deviceAdminEnabled) {
                "Supported via DevicePolicyManager.lockNow()."
            } else {
                "Requires Device Admin activation."
            },
        )

        list += ProtectionCapability(
            id = "audible_alarm",
            title = "Audible Anti-Theft Siren",
            status = if (snapshot.notificationsGranted) CapabilityStatus.SUPPORTED else CapabilityStatus.REQUIRES_SETUP,
            detail = "Uses foreground service + USAGE_ALARM stream to override media/ringer silence.",
        )

        list += ProtectionCapability(
            id = "location_tracking",
            title = "Last-Known & Background Location",
            status = when {
                snapshot.fineLocationGranted && snapshot.backgroundLocationGranted -> CapabilityStatus.SUPPORTED
                else -> CapabilityStatus.REQUIRES_SETUP
            },
            detail = when {
                snapshot.fineLocationGranted && snapshot.backgroundLocationGranted ->
                    "Foreground and background location granted."
                snapshot.fineLocationGranted ->
                    "Foreground location granted; set 'Allow all the time' for theft recovery tracking."
                else ->
                    "Grant Fine Location permission."
            },
        )

        list += ProtectionCapability(
            id = "camera_evidence",
            title = "Authorized Camera Evidence",
            status = when {
                snapshot.cameraGranted && snapshot.overlayGranted -> CapabilityStatus.SUPPORTED
                else -> CapabilityStatus.REQUIRES_SETUP
            },
            detail = when {
                snapshot.cameraGranted && snapshot.overlayGranted ->
                    "Camera and Display-over-other-apps granted; authorized foreground capture activity can launch on failed-PIN threshold or owner command (Android shows green privacy dot)."
                snapshot.cameraGranted ->
                    "Camera granted for in-app capture. Grant 'Display over other apps' in Device tab to allow automatic capture on wrong lock-screen PIN."
                else ->
                    "Grant Camera permission. Android 14 always shows a green privacy dot during capture."
            },
        )

        list += ProtectionCapability(
            id = "funtouch_background",
            title = if (snapshot.isVivoOrIqoo) "Funtouch OS Background Survival" else "Battery Optimization Exemption",
            status = if (snapshot.batteryUnrestricted) CapabilityStatus.SUPPORTED else CapabilityStatus.REQUIRES_SETUP,
            detail = if (snapshot.isVivoOrIqoo) {
                "On iQOO / Funtouch OS: enable Battery Unrestricted, Settings > Apps > Autostart, High background power consumption, and lock DroidShield in Recents."
            } else {
                "Set Battery usage to Unrestricted to prevent Doze termination."
            },
        )

        list += ProtectionCapability(
            id = "shutdown_menu_block",
            title = "Shutdown Menu Interception",
            status = if (snapshot.isDeviceOwner) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED_BY_OS,
            detail = "Standard Android apps cannot intercept hardware power-off menus. DroidShield logs best-effort ACTION_SHUTDOWN timestamps; true power-menu restriction requires Device Owner / OEM provisioning.",
        )

        return list
    }
}
