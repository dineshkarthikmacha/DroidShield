package com.droidshield.security.compat

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.droidshield.core.compat.DeviceCompatSnapshot
import com.droidshield.security.admin.DroidShieldDeviceAdminReceiver

object FuntouchCompatibilityInspector {

    fun inspect(context: Context): DeviceCompatSnapshot {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

        val batteryUnrestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else {
            true
        }

        val fineGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

        val bgLocationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            fineGranted
        }

        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }

        val cameraGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED

        val overlayGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }

        val rawOs = readSystemProp("ro.vivo.os.version")
            .ifBlank { readSystemProp("ro.vivo.rom.version") }
            .ifBlank { Build.DISPLAY }

        val funtouchVersion = when {
            rawOs.isBlank() -> "Android ${Build.VERSION.RELEASE}"
            rawOs == "5.0" && Build.VERSION.SDK_INT >= 34 -> "Funtouch OS 14 (5.0)"
            rawOs.startsWith("Funtouch", ignoreCase = true) -> rawOs
            else -> "Funtouch OS ($rawOs)"
        }

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

        return DeviceCompatSnapshot(
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            sdkInt = Build.VERSION.SDK_INT,
            funtouchVersion = funtouchVersion,
            deviceAdminEnabled = DroidShieldDeviceAdminReceiver.isAdminActive(context),
            batteryUnrestricted = batteryUnrestricted,
            notificationsGranted = notificationsGranted,
            fineLocationGranted = fineGranted,
            backgroundLocationGranted = bgLocationGranted,
            cameraGranted = cameraGranted,
            overlayGranted = overlayGranted,
            isDeviceOwner = dpm.isDeviceOwnerApp(context.packageName),
            batteryLevelPercent = pct,
            isCharging = charging,
            batteryTemperatureCelsius = tempTenths / 10f,
            hasAccelerometer = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null,
        )
    }

    fun requestDeviceAdminIntent(context: Context): Intent {
        return Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(
                DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                DroidShieldDeviceAdminReceiver.componentName(context),
            )
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Enables failed lock-screen PIN attempt detection and owner-authorized remote locking.",
            )
        }
    }

    fun requestIgnoreBatteryOptimizationsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
    }

    fun appDetailsSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
    }

    fun requestOverlayPermissionIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
    }

    fun systemSecuritySettingsIntent(): Intent {
        return Intent(Settings.ACTION_SECURITY_SETTINGS)
    }

    fun openVivoAutostartOrFallback(context: Context): Intent {
        val candidates = listOf(
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        )
        for (cn in candidates) {
            val candidate = Intent().setComponent(cn)
            if (context.packageManager.resolveActivity(candidate, 0) != null) {
                return candidate
            }
        }
        return appDetailsSettingsIntent(context)
    }

    private fun readSystemProp(propName: String): String {
        return runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val getMethod = clazz.getMethod("get", String::class.java, String::class.java)
            getMethod.invoke(null, propName, "") as String
        }.getOrDefault("")
    }
}
