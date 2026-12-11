package com.droidshield.security.camera

import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.droidshield.data.repository.ShieldRepositoryProvider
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        val incidentId = intent.getStringExtra(EXTRA_INCIDENT_ID)
        val note = intent.getStringExtra(EXTRA_NOTE)
            ?: "Owner-authorized foreground security capture"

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
                                ShieldRepositoryProvider.get(applicationContext).recordEvidence(
                                    localPath = outputFile.absolutePath,
                                    mimeType = "image/jpeg",
                                    authorizationNote = note,
                                    incidentId = incidentId,
                                )
                                cameraProvider.unbindAll()
                                setResult(RESULT_OK)
                                finish()
                            }

                            override fun onError(exception: ImageCaptureException) {
                                cameraProvider.unbindAll()
                                setResult(RESULT_CANCELED)
                                finish()
                            }
                        },
                    )
                }.onFailure {
                    setResult(RESULT_CANCELED)
                    finish()
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    companion object {
        const val EXTRA_INCIDENT_ID = "extra_incident_id"
        const val EXTRA_NOTE = "extra_note"

        fun createIntent(context: Context, note: String, incidentId: String? = null): Intent {
            return Intent(context, AuthorizedEvidenceCaptureActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_NOTE, note)
                if (incidentId != null) putExtra(EXTRA_INCIDENT_ID, incidentId)
            }
        }

        fun launchFromBackgroundIfPermitted(
            context: Context,
            note: String,
            incidentId: String? = null,
        ): Boolean {
            val hasCamera = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
            val hasOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
            if (!hasCamera || !hasOverlay) {
                return false
            }
            val intent = createIntent(context, note, incidentId)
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
    }
}
