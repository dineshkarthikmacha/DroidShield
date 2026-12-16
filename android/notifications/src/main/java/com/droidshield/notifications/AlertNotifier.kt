package com.droidshield.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object AlertNotifier {
    const val CHANNEL_PROTECTION = "droidshield_protection_status"
    const val CHANNEL_ALERTS = "droidshield_security_alerts"
    const val CHANNEL_COMMANDS = "droidshield_remote_commands"

    const val FOREGROUND_SERVICE_NOTIFICATION_ID = 1001

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val channels = listOf(
            NotificationChannel(
                CHANNEL_PROTECTION,
                "Protection Status",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Persistent status for DroidShield background anti-theft monitor."
            },
            NotificationChannel(
                CHANNEL_ALERTS,
                "Security Alerts",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Suspicious activity, failed unlock, and theft alerts."
            },
            NotificationChannel(
                CHANNEL_COMMANDS,
                "Remote Commands",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Remote lock, alarm, and recovery command notifications."
            },
        )
        channels.forEach { nm.createNotificationChannel(it) }
    }

    fun buildProtectionNotification(
        context: Context,
        title: String,
        text: String,
    ): Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, CHANNEL_PROTECTION)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    fun postSecurityAlert(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        channelId: String = CHANNEL_ALERTS,
    ) {
        ensureChannels(context)
        if (!canPostNotifications(context)) return
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(context).notify(notificationId, notification)
    }

    fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED

    fun cancelSecurityAlert(context: Context, notificationId: Int) {
        NotificationManagerCompat.from(context).cancel(notificationId)
    }
}
