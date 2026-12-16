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
        startForegroundCompat()
        ShieldRepositoryProvider.get(this).setMonitorServiceRunning(true)
        registerSensors()
        startHeartbeatAndCommandListener()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        val repo = ShieldRepositoryProvider.get(this)

        when (intent?.action) {
            ACTION_START_MONITOR -> {
                repo.updateSettings { it.copy(armed = true) }
                startForegroundCompat()
                updateNotification("DroidShield Armed", "Movement, unlock, and remote protection active.")
            }
            ACTION_STOP_MONITOR -> {
                alarmPlayer.stopAlarm()
                repo.updateSettings { it.copy(armed = false) }
                repo.setMonitorServiceRunning(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TRIGGER_ALARM -> {
                val reason = intent.getStringExtra(EXTRA_REASON) ?: "Anti-theft alarm activated."
                alarmPlayer.startAlarm()
                repo.recordIncident(IncidentType.ALARM_TRIGGERED, Severity.CRITICAL, reason)
                updateNotification("ALARM ACTIVE", reason)
            }
            ACTION_STOP_ALARM -> {
                alarmPlayer.stopAlarm()
                updateNotification("DroidShield Armed", "Alarm silenced by owner.")
            }
            ACTION_WAKE_COMMAND_STREAM -> {
                // onCreate attaches the authenticated device-scoped Supabase Realtime stream.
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
                alarmPlayer.startAlarm()
                repo.recordIncident(IncidentType.ALARM_TRIGGERED, Severity.CRITICAL, "Remote alarm triggered by owner.")
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Alarm started.")
            }
            CommandType.ALARM_STOP -> {
                alarmPlayer.stopAlarm()
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Alarm stopped.")
            }
            CommandType.LOCK_DEVICE -> {
                val locked = DroidShieldDeviceAdminReceiver.lockNow(this)
                if (locked) {
                    repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Device locked via DevicePolicyManager.")
                } else {
                    repo.reportCommandOutcome(commandId, CommandStatus.FAILED, "Device Admin not active.")
                }
            }
            CommandType.MARK_STOLEN -> {
                repo.updateSettings { it.copy(armed = true, stolenMode = true) }
                startForegroundCompat()
                repo.recordIncident(IncidentType.STOLEN_MODE, Severity.CRITICAL, "Device marked as stolen by owner.")
                serviceScope.launch { locationCollector.captureCurrentLocation() }
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Stolen mode activated.")
            }
            CommandType.CLEAR_STOLEN -> {
                alarmPlayer.stopAlarm()
                repo.updateSettings { it.copy(stolenMode = false) }
                repo.reportCommandOutcome(commandId, CommandStatus.EXECUTED, "Stolen mode cleared.")
            }
            CommandType.SYNC_LOCATION -> {
                serviceScope.launch {
                    when (val result = locationCollector.captureCurrentLocation()) {
                        is LocationCaptureResult.Captured -> repo.reportCommandOutcome(
                            commandId,
                            CommandStatus.EXECUTED,
                            "Location fix captured at ${result.sample.recordedAtEpochMs}; cloud synchronization queued.",
                        )
                        LocationCaptureResult.PermissionMissing -> repo.reportCommandOutcome(
                            commandId, CommandStatus.FAILED, "Location permission is not granted.",
                        )
                        LocationCaptureResult.SystemLocationDisabled -> repo.reportCommandOutcome(
                            commandId, CommandStatus.FAILED, "System location services are disabled.",
                        )
                        is LocationCaptureResult.Unavailable -> repo.reportCommandOutcome(
                            commandId, CommandStatus.FAILED, result.reason,
                        )
                    }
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
                        "Android 14 requires Camera + Display-over-other-apps permission for remote capture.",
                    )
                }
            }
        }
    }

    private fun startForegroundCompat() {
        val notification = AlertNotifier.buildProtectionNotification(
            context = this,
            title = "DroidShield Protection Active",
            text = "Monitoring device security and remote recovery commands.",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Alarm / command execution needs only dataSync + mediaPlayback. The location type is
            // added only while the owner has armed protection or stolen mode is on, because Android 14
            // refuses to start a location-type service from the background without while-in-use access.
            val settings = ShieldRepositoryProvider.get(this).settings.value
            val wantsLocation = settings.armed || settings.stolenMode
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
                } catch (_: SecurityException) {
                    startForeground(id, notification, baseTypes)
                }
            } else {
                startForeground(id, notification, baseTypes)
            }
        } else {
            startForeground(AlertNotifier.FOREGROUND_SERVICE_NOTIFICATION_ID, notification)
        }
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
            executeRemoteCommand(command.commandId, command.commandType)
        }

        heartbeatJob?.cancel()
        heartbeatJob = serviceScope.launch {
            while (isActive) {
                val snapshot = FuntouchCompatibilityInspector.inspect(this@AntiTheftMonitorService)
                repo.registerAndSyncDevice(snapshot)
                if (repo.settings.value.stolenMode || repo.settings.value.armed) {
                    locationCollector.captureCurrentLocation()
                }
                val intervalMs = when {
                    repo.settings.value.stolenMode -> 15_000L
                    repo.settings.value.armed -> 180_000L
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
        sensorManager?.unregisterListener(this)
        alarmPlayer.stopAlarm()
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
