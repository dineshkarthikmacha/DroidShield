package com.droidshield.security.camera

import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.droidshield.data.cloud.CloudSyncResult
import com.droidshield.data.repository.ShieldRepositoryProvider
import com.droidshield.notifications.AlertNotifier
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Foreground-compliant CameraX evidence capture activity.
 * Android 13 blocks background camera foreground service starts and displays a
 * system privacy indicator; DroidShield therefore performs camera evidence
 * capture only from an authorized foreground context.
 */
class AuthorizedEvidenceCaptureActivity : ComponentActivity() {
    private lateinit var captureStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val note = intent.getStringExtra(EXTRA_NOTE)
            ?: "Owner-authorized foreground security capture"
        showCaptureStatus(
            "DroidShield owner-authorized camera capture\n\n$note\n\nThe camera will be active briefly to record security evidence.",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            intent.getStringExtra(EXTRA_COMMAND_ID)?.let { commandId ->
                ShieldRepositoryProvider.get(applicationContext).reportCommandOutcome(
                    commandId,
                    com.droidshield.core.models.CommandStatus.FAILED,
                    "Camera permission was not granted.",
                )
            }
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val incidentId = intent.getStringExtra(EXTRA_INCIDENT_ID)
        val commandId = intent.getStringExtra(EXTRA_COMMAND_ID)
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener(
            {
                runCatching {
                    val cameraProvider = cameraProviderFuture.get()
                    val imageCapture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()

                    val selector = if (cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }

                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(this, selector, imageCapture)

                    val dir = File(filesDir, "evidence").apply { mkdirs() }
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val outputFile = File(dir, "droidshield_$stamp.jpg")
                    val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()

                    imageCapture.takePicture(
                        outputOptions,
                        ContextCompat.getMainExecutor(this),
                        object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                captureStatus.text = "Photo captured. Uploading security evidence..."
                                val repo = ShieldRepositoryProvider.get(applicationContext)
                                lifecycleScope.launch {
                                    try {
                                        when (val evidence = repo.recordEvidence(
                                            localPath = outputFile.absolutePath,
                                            mimeType = "image/jpeg",
                                            authorizationNote = note,
                                            incidentId = incidentId,
                                        )) {
                                            is CloudSyncResult.Success -> commandId?.let {
                                                repo.reportCommandOutcome(
                                                    it,
                                                    com.droidshield.core.models.CommandStatus.EXECUTED,
                                                    "Evidence photo uploaded to the private owner bucket.",
                                                )
                                            }
                                            is CloudSyncResult.Failure -> commandId?.let {
                                                repo.reportCommandOutcome(
                                                    it,
                                                    com.droidshield.core.models.CommandStatus.FAILED,
                                                    "Photo saved locally, but cloud upload failed: ${evidence.message}",
                                                )
                                            }
                                            CloudSyncResult.NotConfigured, CloudSyncResult.Unauthenticated -> commandId?.let {
                                                repo.reportCommandOutcome(
                                                    it,
                                                    com.droidshield.core.models.CommandStatus.FAILED,
                                                    "Photo saved locally, but no authenticated Supabase session is available.",
                                                )
                                            }
                                        }
                                    } catch (error: Exception) {
                                        captureStatus.text = "Photo saved locally, but evidence upload failed."
                                        commandId?.let {
                                            repo.reportCommandOutcome(
                                                it,
                                                com.droidshield.core.models.CommandStatus.FAILED,
                                                "Evidence upload failed: ${error.message ?: "unknown error"}",
                                            )
                                        }
                                    } finally {
                                        cameraProvider.unbindAll()
                                        setResult(RESULT_OK)
                                        finish()
                                    }
                                }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                commandId?.let {
                                    ShieldRepositoryProvider.get(applicationContext).reportCommandOutcome(
                                        it,
                                        com.droidshield.core.models.CommandStatus.FAILED,
                                        "Camera capture failed: ${exception.message ?: "unknown error"}",
                                    )
                                }
                                cameraProvider.unbindAll()
                                setResult(RESULT_CANCELED)
                                finish()
                            }
                        },
                    )
                }.onFailure { error ->
                    commandId?.let {
                        ShieldRepositoryProvider.get(applicationContext).reportCommandOutcome(
                            it,
                            com.droidshield.core.models.CommandStatus.FAILED,
                            "Camera initialization failed: ${error.message ?: "unknown error"}",
                        )
                    }
                    setResult(RESULT_CANCELED)
                    finish()
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    private fun showCaptureStatus(message: String) {
        captureStatus = TextView(this).apply {
            text = message
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
        }
        setContentView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setBackgroundColor(Color.rgb(12, 20, 32))
                addView(captureStatus)
            },
        )
    }

    companion object {
        const val EXTRA_INCIDENT_ID = "extra_incident_id"
        const val EXTRA_NOTE = "extra_note"
        const val EXTRA_COMMAND_ID = "extra_command_id"

        fun createIntent(context: Context, note: String, incidentId: String? = null, commandId: String? = null): Intent {
            return Intent(context, AuthorizedEvidenceCaptureActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_NOTE, note)
                if (incidentId != null) putExtra(EXTRA_INCIDENT_ID, incidentId)
                if (commandId != null) putExtra(EXTRA_COMMAND_ID, commandId)
            }
        }

        fun launchFromBackgroundIfPermitted(
            context: Context,
            note: String,
            incidentId: String? = null,
            commandId: String? = null,
        ): Boolean {
            val hasCamera = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
            val hasOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
            if (!hasCamera || !hasOverlay || !AlertNotifier.canPostNotifications(context)) {
                return false
            }
            AlertNotifier.postSecurityAlert(
                context,
                notificationId = CAPTURE_NOTIFICATION_ID,
                title = "DroidShield Camera Active",
                body = "An owner-authorized security photo is being captured with a visible camera status on the phone.",
                channelId = AlertNotifier.CHANNEL_COMMANDS,
            )
            val intent = createIntent(context, note, incidentId, commandId)
            return runCatching {
                val pending = PendingIntent.getActivity(
                    context,
                    (System.currentTimeMillis() % 10_000).toInt(),
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val opts = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(
                            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                        )
                        .toBundle()
                    pending.send(context, 0, null, null, null, null, opts)
                } else {
                    context.startActivity(intent)
                }
                true
            }.getOrDefault(false)
        }

        fun canCaptureRemotely(context: Context): Boolean {
            val hasCamera = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            val hasOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
            return hasCamera && hasOverlay && AlertNotifier.canPostNotifications(context)
        }

        private const val CAPTURE_NOTIFICATION_ID = 3011
    }
}
