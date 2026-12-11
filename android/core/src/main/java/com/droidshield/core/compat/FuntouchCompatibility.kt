package com.droidshield.core.compat

import com.droidshield.core.models.CapabilityStatus
import com.droidshield.core.models.ProtectionCapability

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
    val isDeviceOwner: Boolean = false,
) {
    val isVivoOrIqoo: Boolean
        get() = manufacturer.contains("vivo", ignoreCase = true) ||
            manufacturer.contains("iqoo", ignoreCase = true) ||
            model.contains("iqoo", ignoreCase = true)
}

object FuntouchCompatibility {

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
                snapshot.fineLocationGranted -> CapabilityStatus.REQUIRES_SETUP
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
            status = if (snapshot.cameraGranted) CapabilityStatus.SUPPORTED else CapabilityStatus.REQUIRES_SETUP,
            detail = "Android 13 permits capture only while foreground-eligible (privacy indicator shown). Silent background camera start is blocked by OS.",
        )

        list += ProtectionCapability(
            id = "funtouch_background",
            title = if (snapshot.isVivoOrIqoo) "Funtouch OS 13 Background Survival" else "Battery Optimization Exemption",
            status = if (snapshot.batteryUnrestricted) CapabilityStatus.SUPPORTED else CapabilityStatus.REQUIRES_SETUP,
            detail = if (snapshot.isVivoOrIqoo) {
                "On iQOO / Funtouch OS 13: enable Battery Unrestricted, Settings > Apps > Autostart, Battery > High background power consumption, and lock DroidShield in Recents."
            } else {
                "Set Battery usage to Unrestricted to prevent Doze termination."
            },
        )

        list += ProtectionCapability(
            id = "shutdown_menu_block",
            title = "Shutdown Menu Interception",
            status = if (snapshot.isDeviceOwner) CapabilityStatus.SUPPORTED else CapabilityStatus.UNSUPPORTED_BY_OS,
            detail = "Normal Android 13 apps cannot intercept hardware power-off menus. DroidShield logs best-effort ACTION_SHUTDOWN timestamps; true power-menu restriction requires Device Owner / OEM provisioning.",
        )

        return list
    }
}
