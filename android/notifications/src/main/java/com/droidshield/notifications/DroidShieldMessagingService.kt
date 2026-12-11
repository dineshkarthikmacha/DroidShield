package com.droidshield.notifications

import android.content.Intent
import com.droidshield.core.security.RemoteCommandContract
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class DroidShieldMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val repo = ShieldRepositoryProvider.get(applicationContext)
        repo.updateFcmToken(token)
        repo.recordAudit("FCM_TOKEN_REFRESHED", "Updated FCM registration token")
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val data = message.data
        if (data["kind"] == "REMOTE_COMMAND") {
            // FCM is a wake-up hint only. It never validates or executes a command.
            // The authenticated Firestore listener is the single execution path.
            sendBroadcast(
                Intent(RemoteCommandContract.ACTION_WAKE_COMMAND_STREAM).setPackage(packageName),
            )
            AlertNotifier.postSecurityAlert(
                context = applicationContext,
                notificationId = 2002,
                title = "Remote Command Pending",
                body = "DroidShield is checking the authenticated command queue.",
                channelId = AlertNotifier.CHANNEL_COMMANDS,
            )
            return
        }

        message.notification?.let { notif ->
            AlertNotifier.postSecurityAlert(
                context = applicationContext,
                notificationId = (System.currentTimeMillis() % 100_000).toInt(),
                title = notif.title ?: "DroidShield Alert",
                body = notif.body ?: "Security notification received.",
            )
        }
    }
}
