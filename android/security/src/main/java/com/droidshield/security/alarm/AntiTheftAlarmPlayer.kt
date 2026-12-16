package com.droidshield.security.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import com.droidshield.data.repository.ShieldRepositoryProvider

class AntiTheftAlarmPlayer(private val context: Context) {

    private var mediaPlayer: MediaPlayer? = null
    private var toneGenerator: ToneGenerator? = null
    private val handler = Handler(Looper.getMainLooper())
    private var previousAlarmVolume: Int? = null
    private var pulsing = false

    private val tonePulseRunnable = object : Runnable {
        override fun run() {
            if (!pulsing) return
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 700)
            handler.postDelayed(this, 900)
        }
    }

    @Synchronized
    fun startAlarm(): Boolean {
        if (pulsing) return true
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        previousAlarmVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        runCatching {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
        }

        val startedMedia = runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
            mediaPlayer = mp
            true
        }.getOrDefault(false)

        if (!startedMedia) {
            toneGenerator = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
            if (toneGenerator == null) {
                previousAlarmVolume?.let { previous ->
                    runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, previous, 0) }
                }
                previousAlarmVolume = null
                return false
            }
            handler.post(tonePulseRunnable)
        }

        pulsing = true
        ShieldRepositoryProvider.get(context).setAlarmActive(true)
        return true
    }

    @Synchronized
    fun stopAlarm() {
        pulsing = false
        handler.removeCallbacks(tonePulseRunnable)

        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null

        runCatching {
            toneGenerator?.stopTone()
            toneGenerator?.release()
        }
        toneGenerator = null

        previousAlarmVolume?.let { prev ->
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            runCatching { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0) }
        }
        previousAlarmVolume = null
        ShieldRepositoryProvider.get(context).setAlarmActive(false)
    }
}
