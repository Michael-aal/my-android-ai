package com.michael.myandroidai

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import java.util.Locale

/**
 * Opt-in wake phrase listener. It uses Android's speech recognition service rather than
 * a hidden hotword DSP; the ongoing notification makes microphone use visible.
 * Start only from the foreground UI and stop from the UI or notification action.
 */
class WakeWordService : Service() {
    companion object {
        const val ACTION_START = "com.michael.myandroidai.action.WAKE_START"
        const val ACTION_STOP = "com.michael.myandroidai.action.WAKE_STOP"
        private const val CHANNEL_ID = "wake_word_listener"
        private const val NOTIFICATION_ID = 7410
        private const val PREFS = "wake_word_settings"
        private const val KEY_ENABLED = "enabled"
        val enabledState = androidx.compose.runtime.mutableStateOf(false)
    }

    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var armedUntil = 0L
    private var restarting = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopListening()
            stopSelf()
            return START_NOT_STICKY
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !SpeechRecognizer.isRecognitionAvailable(this)
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply()
        enabledState.value = true
        startRecognition()
        return START_NOT_STICKY
    }

    private fun startRecognition() {
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { speech ->
                speech.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: android.os.Bundle?) { restarting = false }
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() = Unit
                    override fun onError(error: Int) { scheduleRestart() }
                    override fun onResults(results: android.os.Bundle?) {
                        val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        handleTranscript(phrase)
                        scheduleRestart()
                    }
                    override fun onPartialResults(partialResults: android.os.Bundle?) {
                        val phrase = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        val match = WakeWordCommandParser.parse(phrase, System.currentTimeMillis() < armedUntil)
                        if (match.activated && !match.command.isNullOrBlank()) {
                            armedUntil = 0L
                            handleCommand(match.command)
                            scheduleRestart()
                        }
                    }
                    override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
                })
            }
        }
        try {
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            recognizer?.startListening(request)
        } catch (_: Exception) {
            scheduleRestart()
        }
    }

    private fun handleTranscript(transcript: String) {
        val match = WakeWordCommandParser.parse(transcript, System.currentTimeMillis() < armedUntil)
        if (!match.activated) return
        if (match.command.isNullOrBlank()) {
            armedUntil = System.currentTimeMillis() + 10_000L
            AssistantAccessibilityService.activeService?.speakWakeWordPrompt()
        } else {
            armedUntil = 0L
            handleCommand(match.command)
        }
    }

    private fun handleCommand(command: String) {
        val service = AssistantAccessibilityService.activeService
        if (service != null) {
            service.runCommandFromOverlay(command)
        } else {
            val notification = buildNotification("Wake word heard, but Accessibility control is not enabled.")
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun scheduleRestart() {
        if (restarting) return
        restarting = true
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            restarting = false
            if (enabledState.value) startRecognition()
        }, 650L)
    }

    private fun buildNotification(message: String = "Listening for “Hey Jarvis”. Tap to stop."): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 7411, Intent(this, ControlCenterActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 7412, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("J.A.R.V.I.S. voice activation")
            .setContentText(message)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop listening", stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Wake word listening", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun stopListening() {
        handler.removeCallbacksAndMessages(null)
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
        enabledState.value = false
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        stopListening()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
