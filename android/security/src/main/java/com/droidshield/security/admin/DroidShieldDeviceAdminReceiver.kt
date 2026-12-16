package com.droidshield.security.admin

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.droidshield.core.models.IncidentType
import com.droidshield.core.models.Severity
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.droidshield.location.LocationCollector
import com.droidshield.notifications.AlertNotifier
import com.droidshield.security.camera.AuthorizedEvidenceCaptureActivity
import com.droidshield.security.service.AntiTheftMonitorService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DroidShieldDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        ShieldRepositoryProvider.get(context)
            .recordAudit("DEVICE_ADMIN_ENABLED", "Owner enabled DroidShield Device Admin")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        val repo = ShieldRepositoryProvider.get(context)
        repo.recordIncident(
            type = IncidentType.PROTECTION_DISABLED,
            severity = Severity.CRITICAL,
            summary = "DroidShield Device Admin was disabled on this device.",
        )
        AlertNotifier.postSecurityAlert(
            context = context,
            notificationId = 3001,
            title = "DroidShield Protection Disabled",
            body = "Device Admin privileges were removed. Failed-unlock monitoring and remote lock are inactive.",
        )
    }

    override fun onPasswordFailed(context: Context, intent: Intent) {
        super.onPasswordFailed(context, intent)
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val component = ComponentName(context, DroidShieldDeviceAdminReceiver::class.java)
        val failedCount = if (dpm.isAdminActive(component)) {
            runCatching { dpm.currentFailedPasswordAttempts }.getOrDefault(1)
        } else {
            1
        }

        val repo = ShieldRepositoryProvider.get(context)
        repo.setFailedUnlockCount(failedCount)
        val settings = repo.settings.value

        if (failedCount >= settings.failedUnlockThreshold) {
            val incident = repo.recordIncident(
                type = IncidentType.FAILED_UNLOCK,
                severity = Severity.HIGH,
                summary = "$failedCount failed lock-screen unlock attempts detected (threshold ${settings.failedUnlockThreshold}).",
            )
            AlertNotifier.postSecurityAlert(
                context = context,
                notificationId = 3002,
                title = "Suspicious Unlock Attempts",
                body = "$failedCount failed lock-screen attempts detected.",
            )
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { LocationCollector(context.applicationContext).captureCurrentLocation() }
            }
            if (settings.autoCaptureOnThreshold || settings.autoCaptureEnabled) {
                val launched = AuthorizedEvidenceCaptureActivity.launchFromBackgroundIfPermitted(
                    context = context,
                    note = "Auto-capture after $failedCount failed lock-screen attempts",
                    incidentId = incident.incidentId,
                )
                if (!launched) {
                    repo.recordAudit(
                        "AUTO_CAPTURE_BLOCKED",
                        "Camera, notification, or Display-over-other-apps permission required for visible lock-screen capture.",
                    )
                }
            }
            if (settings.armed) {
                AntiTheftMonitorService.triggerAlarm(context, "Failed unlock threshold reached ($failedCount)")
            }
        }
    }

    override fun onPasswordSucceeded(context: Context, intent: Intent) {
        super.onPasswordSucceeded(context, intent)
        ShieldRepositoryProvider.get(context).setFailedUnlockCount(0)
    }

    companion object {
        fun componentName(context: Context): ComponentName {
            return ComponentName(context, DroidShieldDeviceAdminReceiver::class.java)
        }

        fun isAdminActive(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            return dpm.isAdminActive(componentName(context))
        }

        fun lockNow(context: Context): Boolean {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (!dpm.isAdminActive(componentName(context))) return false
            dpm.lockNow()
            return true
        }
    }
}
