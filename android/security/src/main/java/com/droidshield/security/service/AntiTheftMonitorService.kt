package com.droidshield.security.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.droidshield.core.models.CommandStatus
import com.droidshield.core.models.CommandType
import com.droidshield.core.models.IncidentType
import com.droidshield.core.models.Severity
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.droidshield.location.LocationCaptureResult
import com.droidshield.location.LocationCollector
import com.droidshield.notifications.AlertNotifier
import com.droidshield.security.admin.DroidShieldDeviceAdminReceiver
import com.droidshield.security.alarm.AntiTheftAlarmPlayer
import com.droidshield.security.camera.AuthorizedEvidenceCaptureActivity
import com.droidshield.security.compat.FuntouchCompatibilityInspector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sqrt

object MotionDetectionMath {
    fun linearAccelerationDelta(x: Float, y: Float, z: Float): Float {
        val magnitude = sqrt((x * x + y * y + z * z).toDouble()).toFloat()
        return abs(magnitude - SensorManager.GRAVITY_EARTH)
    }
}

class AntiTheftMonitorService : Service(), SensorEventListener {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var alarmPlayer: AntiTheftAlarmPlayer
    private lateinit var locationCollector: LocationCollector
    private var sensorManager: SensorManager? = null
    private var heartbeatJob: Job? = null
    private var lastMotionAlertMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        alarmPlayer = AntiTheftAlarmPlayer(this)
        locationCollector = LocationCollector(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val repo = ShieldRepositoryProvider.get(this)
        if (!startForegroundCompat() && repo.settings.value.locationTrackingEnabled) {
            repo.updateSettings { it.copy(locationTrackingEnabled = false) }
            repo.recordAudit("LOCATION_TRACKING_PAUSED", "Android did not grant location foreground-service access.")
        }
        repo.setMonitorServiceRunning(true)
        registerSensors()
        startHeartbeatAndCommandListener()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = ShieldRepositoryProvider.get(this)
        if (!startForegroundCompat() && repo.settings.value.locationTrackingEnabled) {
            repo.updateSettings { it.copy(locationTrackingEnabled = false) }
            repo.recordAudit("LOCATION_TRACKING_PAUSED", "Android did not grant location foreground-service access.")
        }

        when (intent?.action) {
            ACTION_START_MONITOR -> {
                repo.updateSettings { it.copy(armed = true, locationTrackingEnabled = true) }
                if (!startForegroundCompat()) {
                    repo.updateSettings { it.copy(locationTrackingEnabled = false) }
                    repo.recordAudit("LOCATION_TRACKING_PAUSED", "Android did not grant location foreground-service access.")
                }
                updateNotification("DroidShield Armed", "Movement, unlock, and remote protection active.")
            }
            ACTION_STOP_MONITOR -> {
                alarmPlayer.stopAlarm()
                repo.setAlarmActive(false)
                AlertNotifier.cancelSecurityAlert(this, 3012)
                repo.updateSettings { it.copy(armed = false, locationTrackingEnabled = false) }
                repo.setMonitorServiceRunning(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_ALARM -> {
                val reason = intent.getStringExtra(EXTRA_REASON) ?: "Anti-theft alarm activated."
                if (!alarmPlayer.startAlarm()) {
                    updateNotification("Alarm Unavailable", "Android could not start the alarm audio.")
                    return START_STICKY
                }
                repo.setAlarmActive(true)
                repo.recordIncident(IncidentType.ALARM_TRIGGERED, Severity.CRITICAL, reason)
                updateNotification("ALARM ACTIVE", reason)
                AlertNotifier.postSecurityAlert(this, 3012, "DroidShield Alarm Active", reason)
            }
            ACTION_STOP_ALARM -> {
                alarmPlayer.stopAlarm()
                repo.setAlarmActive(false)
                AlertNotifier.cancelSecurityAlert(this, 3012)
                updateNotification("DroidShield Armed", "Alarm silenced by owner.")
            }
            ACTION_WAKE_COMMAND_STREAM -> {
                repo.startCommandStream { command ->
                    serviceScope.launch(Dispatchers.Main) {
                        executeRemoteCommand(command.commandId, command.commandType)
                    }
                }
                updateNotification("DroidShield Protection Active", "Checking pending owner commands.")
            }
            ACTION_EXECUTE_COMMAND -> {
                val cmdId = intent.getStringExtra(EXTRA_COMMAND_ID) ?: ""
                val cmdType = intent.getStringExtra(EXTRA_COMMAND_TYPE)
                    ?.let { runCatching { CommandType.valueOf(it) }.getOrNull() }
                if (cmdType != null) {
                    executeRemoteCommand(cmdId, cmdType)
                }
            }
        }
        return START_STICKY
    }

    private fun executeRemoteCommand(commandId: String, type: CommandType) {
        val repo = ShieldRepositoryProvider.get(this)
        when (type) {
            CommandType.ALARM_START -> {
                if (!alarmPlayer.startAlarm()) {
                    repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Android could not start alarm audio.")
                    return
                }
                repo.setAlarmActive(true)
                repo.recordIncident(IncidentType.ALARM_TRIGGERED, Severity.CRITICAL, "Remote alarm triggered by owner.")
                updateNotification("ALARM ACTIVE", "Remote alarm triggered by the verified owner.")
                AlertNotifier.postSecurityAlert(
                    this,
                    3012,
                    "DroidShield Alarm Active",
                    "A remote alarm was triggered by the verified owner.",
                )
                syncDeviceState(repo)
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Alarm started.")
            }
            CommandType.ALARM_STOP -> {
                alarmPlayer.stopAlarm()
                repo.setAlarmActive(false)
                AlertNotifier.cancelSecurityAlert(this, 3012)
                updateNotification("DroidShield Protection Active", "Alarm silenced by the verified owner.")
                syncDeviceState(repo)
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Alarm stopped.")
            }
            CommandType.LOCK_DEVICE -> {
                val locked = try {
                    DroidShieldDeviceAdminReceiver.lockNow(this)
                } catch (_: SecurityException) {
                    false
                }
                if (locked) {
                    repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Device locked via DevicePolicyManager.")
                } else {
                    repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Device Admin not active.")
                }
            }
            CommandType.MARK_STOLEN -> {
                repo.updateSettings { it.copy(armed = true, stolenMode = true, locationTrackingEnabled = true) }
                val locationEnabled = startForegroundCompat()
                if (!locationEnabled) {
                    repo.updateSettings { it.copy(locationTrackingEnabled = false) }
                }
                repo.recordIncident(IncidentType.STOLEN_MODE, Severity.CRITICAL, "Device marked as stolen by owner.")
                serviceScope.launch {
                    if (locationEnabled) locationCollector.captureCurrentLocation()
                    syncDeviceStateNow(repo)
                }
                repo.reportCommandOutcome(
                    commandId,
                    CommandStatus.EXECUTED,
                    if (locationEnabled) "Stolen mode activated with location tracking."
                    else "Stolen mode activated; location tracking requires Android location access.",
                )
            }
            CommandType.CLEAR_STOLEN -> {
                alarmPlayer.stopAlarm()
                repo.setAlarmActive(false)
                AlertNotifier.cancelSecurityAlert(this, 3012)
                repo.updateSettings { it.copy(stolenMode = false) }
                syncDeviceState(repo)
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Stolen mode cleared.")
            }
            CommandType.SYNC_LOCATION -> {
                if (!startForegroundCompat(forceLocation = true)) {
                    repo.reportCommandOutcome(
                        commandId,
                        CommandStatus.FAILED,
                        "Android did not grant location foreground-service access. Enable background location access and retry.",
                    )
                    return
                }
                serviceScope.launch {
                    try {
                        val result = locationCollector.captureCurrentLocation()
                        val sync = syncDeviceStateNow(repo)
                        when {
                            result is LocationCaptureResult.Captured &&
                                sync is com.droidshield.data.cloud.CloudSyncResult.Success ->
                                repo.reportCommandOutcome(
                                    commandId,
                                    CommandStatus.EXECUTED,
                                    "Location fix captured at ${result.sample.recordedAtEpochMs} and uploaded.",
                                )
                            result is LocationCaptureResult.Captured ->
                                repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Location fix captured, but Supabase telemetry sync failed.")
                            result is LocationCaptureResult.PermissionMissing ->
                                repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Location permission is not granted.")
                            result is LocationCaptureResult.SystemLocationDisabled ->
                                repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "System location services are disabled.")
                            result is LocationCaptureResult.Unavailable ->
                                repo.reportCommandOutcome(commandId, CommandStatus.FAILED, result.reason)
                        }
                    } finally {
                        withContext(Dispatchers.Main) {
                            startForegroundCompat()
                        }
                    }
                }
            }
            CommandType.LOCATION_TRACKING_ON -> {
                if (!locationCollector.hasForegroundLocationPermission()) {
                    repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Location permission is not granted.")
                    return
                }
                repo.updateSettings { it.copy(locationTrackingEnabled = true) }
                if (!startForegroundCompat()) {
                    repo.updateSettings { it.copy(locationTrackingEnabled = false) }
                    repo.reportCommandOutcome(
                        commandId,
                        CommandStatus.FAILED,
                        "Android did not grant location foreground-service access. Enable background location access and retry.",
                    )
                    return
                }
                serviceScope.launch {
                    val result = locationCollector.captureCurrentLocation()
                    val sync = syncDeviceStateNow(repo)
                    when {
                        result is LocationCaptureResult.Captured &&
                            sync is com.droidshield.data.cloud.CloudSyncResult.Success ->
                            repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Location tracking enabled; fresh location uploaded.")
                        result is LocationCaptureResult.Captured ->
                            repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Location tracking enabled locally, but Supabase telemetry sync failed.")
                        result is LocationCaptureResult.PermissionMissing ->
                            repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Location permission was revoked.")
                        result is LocationCaptureResult.SystemLocationDisabled ->
                            repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "System location services are disabled.")
                        result is LocationCaptureResult.Unavailable ->
                            repo.reportCommandOutcome(commandId, CommandStatus.FAILED, result.reason)
                    }
                }
            }
            CommandType.LOCATION_TRACKING_OFF -> {
                repo.updateSettings { it.copy(locationTrackingEnabled = false) }
                startForegroundCompat()
                syncDeviceState(repo)
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Periodic location tracking disabled.")
            }
            CommandType.AUTO_CAPTURE_ON -> {
                if (!AuthorizedEvidenceCaptureActivity.canCaptureRemotely(this)) {
                    repo.reportCommandOutcome(
                        commandId,
                        CommandStatus.FAILED,
                        "Auto-capture requires camera, notification, and display-over-other-apps permissions.",
                    )
                    return
                }
                repo.updateSettings { it.copy(autoCaptureEnabled = true) }
                syncDeviceState(repo)
                repo.recordAudit("REMOTE_AUTO_CAPTURE_ENABLED", "Owner enabled permission-gated capture mode.")
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Auto-capture mode enabled; camera permission and a visible capture prompt are required.")
            }
            CommandType.AUTO_CAPTURE_OFF -> {
                repo.updateSettings { it.copy(autoCaptureEnabled = false) }
                syncDeviceState(repo)
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Auto-capture mode disabled.")
            }
            CommandType.REMOTE_POWER_OFF -> {
                val locked = try {
                    DroidShieldDeviceAdminReceiver.lockNow(this)
                } catch (_: SecurityException) {
                    false
                }
                if (locked) {
                    repo.updateSettings { it.copy(armed = true, stolenMode = true, locationTrackingEnabled = true) }
                    updateNotification("Emergency Lockdown", "Phone locked by the verified owner; Android does not permit silent power-off.")
                    repo.recordIncident(
                        IncidentType.STOLEN_MODE,
                        Severity.CRITICAL,
                        "Emergency Lockdown requested by verified owner; device locked without power-off.",
                    )
                    AlertNotifier.postSecurityAlert(
                        this,
                        notificationId = 3010,
                        title = "DroidShield Emergency Lockdown",
                        body = "The phone was locked by the verified owner. Android does not permit third-party silent power-off.",
                    )
                    serviceScope.launch {
                        val locationForegroundEnabled = withContext(Dispatchers.Main) {
                            startForegroundCompat()
                        }
                        if (!locationForegroundEnabled) {
                            repo.updateSettings { it.copy(locationTrackingEnabled = false) }
                        }
                        val location = if (locationForegroundEnabled) {
                            locationCollector.captureCurrentLocation()
                        } else {
                            LocationCaptureResult.PermissionMissing
                        }
                        val sync = syncDeviceStateNow(repo)
                        repo.reportCommandOutcome(
                            commandId,
                            CommandStatus.EXECUTED,
                            if (location is LocationCaptureResult.Captured &&
                                sync is com.droidshield.data.cloud.CloudSyncResult.Success) {
                                "Device locked; final location uploaded. Silent power-off is blocked by Android."
                            } else if (location is LocationCaptureResult.Captured) {
                                "Device locked; location captured but telemetry sync failed. Silent power-off is blocked by Android."
                            } else {
                                "Device locked; location unavailable. Silent power-off is blocked by Android."
                            },
                        )
                    }
                } else {
                    AlertNotifier.postSecurityAlert(
                        this,
                        notificationId = 3010,
                        title = "Emergency Lockdown Not Completed",
                        body = "Enable DroidShield Device Admin on the phone before requesting Emergency Lockdown.",
                    )
                    repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Android denied the lock request because Device Admin is not active.")
                }
            }
            CommandType.CAPTURE_EVIDENCE -> {
                val started = AuthorizedEvidenceCaptureActivity.launchFromBackgroundIfPermitted(
                    context = this,
                    note = "Remote owner-requested authorized evidence capture",
                    commandId = commandId,
                )
                if (!started) {
                    repo.reportCommandOutcome(
                        commandId,
                        CommandStatus.FAILED,
                        "Remote capture requires Camera, notification, and Display-over-other-apps permissions.",
                    )
                }
            }
        }
    }

    private fun startForegroundCompat(forceLocation: Boolean = false): Boolean {
        val notification = AlertNotifier.buildProtectionNotification(
            context = this,
            title = "DroidShield Protection Active",
            text = "Monitoring device security and remote recovery commands.",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Location foreground-service type is enabled only while the owner explicitly enables tracking.
            val settings = ShieldRepositoryProvider.get(this).settings.value
            val wantsLocation = settings.locationTrackingEnabled || forceLocation
            val hasLocationPermission = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED

            val baseTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            val withLocation = baseTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            val id = AlertNotifier.FOREGROUND_SERVICE_NOTIFICATION_ID
            if (wantsLocation && hasLocationPermission) {
                try {
                    startForeground(id, notification, withLocation)
                    return true
                } catch (_: SecurityException) {
                    startForeground(id, notification, baseTypes)
                    return false
                }
            } else {
                startForeground(id, notification, baseTypes)
                return !wantsLocation
            }
        } else {
            startForeground(AlertNotifier.FOREGROUND_SERVICE_NOTIFICATION_ID, notification)
            return true
        }
    }

    private fun syncDeviceState(repo: com.droidshield.data.repository.ShieldRepository) {
        serviceScope.launch { syncDeviceStateNow(repo) }
    }

    private suspend fun syncDeviceStateNow(
        repo: com.droidshield.data.repository.ShieldRepository,
    ): com.droidshield.data.cloud.CloudSyncResult<Unit> {
        return repo.registerAndSyncDevice(FuntouchCompatibilityInspector.inspect(this))
    }

    private fun updateNotification(title: String, text: String) {
        val notification = AlertNotifier.buildProtectionNotification(this, title, text)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(AlertNotifier.FOREGROUND_SERVICE_NOTIFICATION_ID, notification)
    }

    private fun registerSensors() {
        val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensorManager?.registerListener(this, accel, SensorManager.SENSOR_DELAY_NORMAL)
    }

    private fun startHeartbeatAndCommandListener() {
        val repo = ShieldRepositoryProvider.get(this)
        repo.startCommandStream { command ->
            serviceScope.launch(Dispatchers.Main) {
                executeRemoteCommand(command.commandId, command.commandType)
            }
        }

        heartbeatJob?.cancel()
        heartbeatJob = serviceScope.launch {
            while (isActive) {
                val snapshot = FuntouchCompatibilityInspector.inspect(this@AntiTheftMonitorService)
                repo.registerAndSyncDevice(snapshot)
                if (repo.settings.value.locationTrackingEnabled) {
                    locationCollector.captureCurrentLocation()
                }
                val intervalMs = when {
                    repo.settings.value.locationTrackingEnabled -> 15_000L
                    else -> 300_000L
                }
                delay(intervalMs)
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        val repo = ShieldRepositoryProvider.get(this)
        val settings = repo.settings.value
        if (!settings.armed || !settings.motionAlertEnabled) return

        val delta = MotionDetectionMath.linearAccelerationDelta(
            event.values[0],
            event.values[1],
            event.values[2],
        )
        val now = System.currentTimeMillis()
        if (delta > MOTION_THRESHOLD_MPS2 && now - lastMotionAlertMs > MOTION_COOLDOWN_MS) {
            lastMotionAlertMs = now
            repo.recordIncident(
                type = IncidentType.MOTION_DETECTED,
                severity = Severity.MEDIUM,
                summary = "Significant device movement detected while armed (delta %.2f m/s^2).".format(delta),
            )
            AlertNotifier.postSecurityAlert(
                context = this,
                notificationId = 3003,
                title = "Device Movement Detected",
                body = "DroidShield detected sudden movement while armed.",
            )
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        ShieldRepositoryProvider.get(this).setMonitorServiceRunning(false)
        ShieldRepositoryProvider.get(this).setAlarmActive(false)
        sensorManager?.unregisterListener(this)
        alarmPlayer.stopAlarm()
        AlertNotifier.cancelSecurityAlert(this, 3012)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START_MONITOR = "com.droidshield.action.START_MONITOR"
        const val ACTION_STOP_MONITOR = "com.droidshield.action.STOP_MONITOR"
        const val ACTION_TRIGGER_ALARM = "com.droidshield.action.TRIGGER_ALARM"
        const val ACTION_STOP_ALARM = "com.droidshield.action.STOP_ALARM"
        const val ACTION_EXECUTE_COMMAND = "com.droidshield.action.SERVICE_EXECUTE_COMMAND"
        const val ACTION_WAKE_COMMAND_STREAM = "com.droidshield.action.WAKE_COMMAND_STREAM"
        const val EXTRA_REASON = "extra_reason"
        const val EXTRA_COMMAND_ID = "extra_command_id"
        const val EXTRA_COMMAND_TYPE = "extra_command_type"

        private const val MOTION_THRESHOLD_MPS2 = 4.2f
        private const val MOTION_COOLDOWN_MS = 20_000L

        fun startArmed(context: Context) {
            val intent = Intent(context, AntiTheftMonitorService::class.java).apply {
                action = ACTION_START_MONITOR
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopMonitoring(context: Context) {
            val intent = Intent(context, AntiTheftMonitorService::class.java).apply {
                action = ACTION_STOP_MONITOR
            }
            context.startService(intent)
        }

        fun triggerAlarm(context: Context, reason: String) {
            val intent = Intent(context, AntiTheftMonitorService::class.java).apply {
                action = ACTION_TRIGGER_ALARM
                putExtra(EXTRA_REASON, reason)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopAlarm(context: Context) {
            val intent = Intent(context, AntiTheftMonitorService::class.java).apply {
                action = ACTION_STOP_ALARM
            }
            context.startService(intent)
        }

        fun wakeCommandStream(context: Context) {
            val intent = Intent(context, AntiTheftMonitorService::class.java).apply {
                action = ACTION_WAKE_COMMAND_STREAM
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun forwardRemoteCommand(context: Context, commandId: String, commandType: String) {
            val intent = Intent(context, AntiTheftMonitorService::class.java).apply {
                action = ACTION_EXECUTE_COMMAND
                putExtra(EXTRA_COMMAND_ID, commandId)
                putExtra(EXTRA_COMMAND_TYPE, commandType)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
