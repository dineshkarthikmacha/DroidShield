package com.droidshield.security.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.droidshield.core.models.IncidentType
import com.droidshield.core.models.Severity
import com.droidshield.core.security.RemoteCommandContract
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.droidshield.notifications.AlertNotifier
import com.droidshield.security.service.AntiTheftMonitorService

class DeviceEventReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val repo = ShieldRepositoryProvider.get(context)
        val settings = repo.settings.value

        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED -> {
                repo.recordAudit("DEVICE_BOOT", "Device boot broadcast (${intent.action}).")
                if (settings.armed && settings.autoStartOnBoot) {
                    runCatching { AntiTheftMonitorService.startArmed(context) }
                }
            }
            Intent.ACTION_POWER_DISCONNECTED -> {
                if (settings.armed && settings.chargerUnplugAlertEnabled) {
                    repo.recordIncident(
                        type = IncidentType.CHARGER_DISCONNECTED,
                        severity = Severity.HIGH,
                        summary = "Charger disconnected while DroidShield was armed.",
                    )
                    AlertNotifier.postSecurityAlert(
                        context = context,
                        notificationId = 3004,
                        title = "Charger Disconnected",
                        body = "Power cable removed while anti-theft guard is armed.",
                    )
                }
            }
            Intent.ACTION_SHUTDOWN -> {
                repo.recordIncident(
                    type = IncidentType.SHUTDOWN_SIGNAL,
                    severity = Severity.HIGH,
                    summary = "OS shutdown broadcast observed (best-effort timestamp; standard apps cannot block power-off).",
                )
            }
            "android.intent.action.SIM_STATE_CHANGED" -> {
                val state = intent.getStringExtra("ss") ?: return
                if (settings.armed && (state == "ABSENT" || state == "NOT_READY")) {
                    repo.recordIncident(
                        type = IncidentType.SIM_CHANGED,
                        severity = Severity.CRITICAL,
                        summary = "SIM state changed to $state while armed.",
                    )
                }
            }
            RemoteCommandContract.ACTION_EXECUTE_REMOTE_COMMAND -> {
                val cmdId = intent.getStringExtra(RemoteCommandContract.EXTRA_COMMAND_ID) ?: return
                val cmdType = intent.getStringExtra(RemoteCommandContract.EXTRA_COMMAND_TYPE) ?: return
                runCatching {
                    AntiTheftMonitorService.forwardRemoteCommand(context, cmdId, cmdType)
                }
            }
        }
    }
}
