package com.droidshield.notifications

import android.content.Intent
import com.droidshield.core.models.CommandStatus
import com.droidshield.core.models.CommandType
import com.droidshield.core.models.RemoteCommand
import com.droidshield.core.security.RemoteCommandContract
import com.droidshield.data.repository.ShieldRepository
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
        if (data["kind"] != "REMOTE_COMMAND") {
            message.notification?.let { notif ->
                AlertNotifier.postSecurityAlert(
                    context = applicationContext,
                    notificationId = (System.currentTimeMillis() % 100_000).toInt(),
                    title = notif.title ?: "DroidShield Alert",
                    body = notif.body ?: "Security notification received.",
                )
            }
            return
        }

        val commandId = data["commandId"] ?: return
        val deviceId = data["deviceId"] ?: return
        val typeName = data["commandType"] ?: return
        val nonce = data["nonce"] ?: return
        val issuedAt = data["issuedAtEpochMs"]?.toLongOrNull() ?: return
        val expiresAt = data["expiresAtEpochMs"]?.toLongOrNull() ?: return
        val commandType = runCatching { CommandType.valueOf(typeName) }.getOrNull() ?: return

        val repo = ShieldRepositoryProvider.get(applicationContext)
        val command = RemoteCommand(
            commandId = commandId,
            deviceId = deviceId,
            commandType = commandType,
            nonce = nonce,
            issuedAtEpochMs = issuedAt,
            expiresAtEpochMs = expiresAt,
        )

        when (val result = repo.claimCommand(command)) {
            is ShieldRepository.ClaimResult.Duplicate -> Unit // already handled via the other delivery path
            is ShieldRepository.ClaimResult.Rejected -> Unit // already reported to Firestore by claimCommand
            is ShieldRepository.ClaimResult.Execute -> {
                val intent = Intent(RemoteCommandContract.ACTION_EXECUTE_REMOTE_COMMAND).apply {
                    setPackage(packageName)
                    putExtra(RemoteCommandContract.EXTRA_COMMAND_ID, commandId)
                    putExtra(RemoteCommandContract.EXTRA_DEVICE_ID, deviceId)
                    putExtra(RemoteCommandContract.EXTRA_COMMAND_TYPE, commandType.name)
                    putExtra(RemoteCommandContract.EXTRA_NONCE, nonce)
                    putExtra(RemoteCommandContract.EXTRA_ISSUED_AT, issuedAt)
                    putExtra(RemoteCommandContract.EXTRA_EXPIRES_AT, expiresAt)
                }
                sendBroadcast(intent)
                AlertNotifier.postSecurityAlert(
                    context = applicationContext,
                    notificationId = 2002,
                    title = "Remote Command Received",
                    body = "Executing authorized command: ${commandType.name}",
                    channelId = AlertNotifier.CHANNEL_COMMANDS,
                )
            }
        }
    }
}
