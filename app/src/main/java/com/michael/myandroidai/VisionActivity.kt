package com.michael.myandroidai

import android.Manifest
import androidx.activity.ComponentActivity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Foreground-only live vision. Frames stay local until a spoken or typed question
 * asks the assistant to analyze the most recent snapshot.
 */
class VisionActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val lastFrameAt = AtomicLong(0L)
    @Volatile private var latestFrame: ByteArray? = null

    private var cameraProvider: ProcessCameraProvider? = null
    private var previewView: PreviewView? = null
    private var statusView: TextView? = null
    private var answerView: TextView? = null
    private var questionInput: EditText? = null
    private var voiceButton: Button? = null
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var sessionActive = false
    private var resumed = false
    private var listening = false
    private var voiceEnabled = true
    private var speaking = false
    private var analyzing = false
    private var frontCamera = true

    companion object {
        private const val PERMISSION_REQUEST = 610
        private const val FRAME_INTERVAL_MS = 900L
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF030816.toInt()
        window.navigationBarColor = 0xFF030816.toInt()
        buildUi()
        initializeSpeech()
        requestPermissionsOrStart()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundColor(0xFF030816.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val heading = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(label("J.A.R.V.I.S.  /  LIVE VISION", 17f, -1, true))
        statusView = label("Waiting for camera permission", 11f, 0xFF9FC8F5.toInt())
        heading.addView(statusView)
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(button("Close") { finish() })
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val cameraFrame = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        cameraFrame.addView(previewView, FrameLayout.LayoutParams(-1, -1))
        val liveBadge = label("● LIVE CAMERA", 10f, -1, true).apply {
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(0xCC071B35.toInt())
                setStroke(dp(1), 0xFF3288E8.toInt())
            }
        }
        cameraFrame.addView(liveBadge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
            .apply { setMargins(dp(10), dp(10), dp(10), dp(10)) })
        root.addView(cameraFrame, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(10) })

        answerView = label(
            "Your camera preview stays on this device. Ask a question to let J.A.R.V.I.S. analyze the latest frame.",
            13f, 0xFFEAF3FF.toInt()
        ).apply {
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = panelBackground()
        }
        root.addView(ScrollView(this).apply { addView(answerView) },
            LinearLayout.LayoutParams(-1, dp(104)).apply { bottomMargin = dp(9) })

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        questionInput = EditText(this).apply {
            hint = "Ask what you can see…"
            setHintTextColor(0xFF8EA9CB.toInt())
            setTextColor(-1)
            textSize = 14f
            maxLines = 2
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = panelBackground()
        }
        composer.addView(questionInput, LinearLayout.LayoutParams(0, -2, 1f))
        composer.addView(button("Ask") {
            val question = questionInput?.text?.toString().orEmpty().trim()
            if (question.isNotBlank()) {
                questionInput?.setText("")
                analyzeFrame(question)
            }
        }, LinearLayout.LayoutParams(dp(68), dp(48)).apply { leftMargin = dp(8) })
        root.addView(composer, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        voiceButton = button("Pause voice") { toggleVoice() }
        controls.addView(voiceButton, LinearLayout.LayoutParams(0, dp(46), 1f))
        controls.addView(button("Switch camera") { switchCamera() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(6) })
        controls.addView(button("Stop session") { stopSession() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(6) })
        root.addView(controls)
        setContentView(root)
    }

    private fun initializeSpeech() {
        tts = TextToSpeech(this) { result ->
            ttsReady = result == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { handler.post { speaking = true } }
                    override fun onDone(id: String?) {
                        handler.post {
                            speaking = false
                            scheduleListening()
                        }
                    }
                    @Deprecated("Deprecated by Android")
                    override fun onError(id: String?) {
                        handler.post {
                            speaking = false
                            scheduleListening()
                        }
                    }
                })
            }
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    listening = true
                    updateStatus("Live vision active • listening")
                }
                override fun onBeginningOfSpeech() { updateStatus("Listening to your question…") }
                override fun onRmsChanged(value: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { listening = false }
                override fun onError(error: Int) {
                    listening = false
                    if (sessionActive && voiceEnabled && resumed && !analyzing && !speaking) scheduleListening()
                }
                override fun onResults(results: Bundle?) {
                    listening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty().trim()
                    if (spoken.isNotBlank() && sessionActive) analyzeFrame(spoken)
                    else scheduleListening()
                }
                override fun onPartialResults(results: Bundle?) = Unit
                override fun onEvent(type: Int, params: Bundle?) = Unit
            })
        }
    }

    private fun requestPermissionsOrStart() {
        val missing = mutableListOf<String>()
        if (!hasPermission(Manifest.permission.CAMERA)) missing += Manifest.permission.CAMERA
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) missing += Manifest.permission.RECORD_AUDIO
        if (missing.isEmpty()) startSession()
        else requestPermissions(missing.toTypedArray(), PERMISSION_REQUEST)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code != PERMISSION_REQUEST) return
        if (!hasPermission(Manifest.permission.CAMERA)) {
            updateStatus("Camera permission is required for Live Vision")
            Toast.makeText(this, "Allow camera access to start Live Vision.", Toast.LENGTH_LONG).show()
            return
        }
        startSession()
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            updateStatus("Camera live • microphone unavailable; use the text box")
        }
    }

    private fun startSession() {
        if (!hasPermission(Manifest.permission.CAMERA)) {
            requestPermissionsOrStart()
            return
        }
        sessionActive = true
        voiceEnabled = hasPermission(Manifest.permission.RECORD_AUDIO)
        voiceButton?.text = if (voiceEnabled) "Pause voice" else "Start voice"
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        updateStatus("Starting live camera…")
        bindCamera()
        startListening()
    }

    private fun bindCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!sessionActive || isFinishing) return@addListener
            try {
                val provider = future.get()
                cameraProvider = provider
                val preview = Preview.Builder().build().also {
                    previewView?.surfaceProvider?.let(it::setSurfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(android.util.Size(640, 480))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(cameraExecutor, ::captureFrame)
                val selector = if (frontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
                    else CameraSelector.DEFAULT_BACK_CAMERA
                provider.unbindAll()
                provider.bindToLifecycle(this, selector, preview, analysis)
                updateStatus("Live vision active • camera ready")
                startListening()
            } catch (error: Exception) {
                updateStatus("Camera could not start: " + (error.message ?: "camera unavailable"))
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureFrame(image: ImageProxy) {
        try {
            val now = android.os.SystemClock.elapsedRealtime()
            val previous = lastFrameAt.get()
            if (!sessionActive || now - previous < FRAME_INTERVAL_MS ||
                !lastFrameAt.compareAndSet(previous, now)) return

            val source = image.toBitmap()
            val rotation = image.imageInfo.rotationDegrees
            val upright = if (rotation != 0) {
                Bitmap.createBitmap(source, 0, 0, source.width, source.height,
                    Matrix().apply { postRotate(rotation.toFloat()) }, true).also {
                    if (it !== source) source.recycle()
                }
            } else source
            val scale = minOf(1f, 768f / maxOf(upright.width, upright.height).coerceAtLeast(1))
            val scaled = if (scale < 1f) {
                Bitmap.createScaledBitmap(upright,
                    (upright.width * scale).toInt().coerceAtLeast(1),
                    (upright.height * scale).toInt().coerceAtLeast(1), true).also {
                    if (it !== upright) upright.recycle()
                }
            } else upright
            val output = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 68, output)
            scaled.recycle()
            val bytes = output.toByteArray()
            if (bytes.isNotEmpty() && sessionActive) latestFrame = bytes
        } catch (_: Exception) {
            // A bad frame is skipped; the CameraX session remains active.
        } finally {
            image.close()
        }
    }

    private fun analyzeFrame(question: String) {
        if (!sessionActive) {
            updateStatus("Start the vision session before asking a question.")
            return
        }
        if (analyzing) {
            updateStatus("J.A.R.V.I.S. is still analyzing the previous question.")
            return
        }
        val frame = latestFrame
        if (frame == null) {
            updateStatus("Waiting for the first camera frame. Try again in a moment.")
            scheduleListening()
            return
        }
        analyzing = true
        stopListening()
        updateStatus("Analyzing what the camera sees…")
        answerView?.text = "You: " + question + "\n\nJ.A.R.V.I.S. is analyzing the latest camera frame…"
        VisionAiClient.ask(this, question, frame) { result ->
            runOnUiThread {
                analyzing = false
                val answer = result.getOrElse { it.message ?: "The vision request failed." }
                answerView?.text = "You: " + question + "\n\nJ.A.R.V.I.S.: " + answer
                updateStatus(if (result.isSuccess) "Live vision active • ready for your next question"
                    else "Live vision active • check Gemini configuration or connection")
                if (result.isSuccess && ttsReady) {
                    tts?.speak(SpeechTextSanitizer.clean(answer), TextToSpeech.QUEUE_FLUSH, null, "vision-answer")
                } else scheduleListening()
            }
        }
    }

    private fun toggleVoice() {
        if (!sessionActive) {
            startSession()
            return
        }
        if (voiceEnabled) {
            voiceEnabled = false
            stopListening()
            voiceButton?.text = "Start voice"
            updateStatus("Live vision active • voice paused")
        } else {
            if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), PERMISSION_REQUEST)
                return
            }
            voiceEnabled = true
            voiceButton?.text = "Pause voice"
            startListening()
        }
    }

    private fun startListening() {
        if (!sessionActive || !voiceEnabled || !resumed || analyzing || speaking || listening) return
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            voiceEnabled = false
            voiceButton?.text = "Start voice"
            updateStatus("Live vision active • allow microphone for voice questions")
            return
        }
        val speech = recognizer ?: run {
            voiceEnabled = false
            voiceButton?.text = "Start voice"
            updateStatus("Speech recognition unavailable • use the text box")
            return
        }
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            listening = true
            speech.startListening(intent)
            voiceButton?.text = "Pause voice"
        } catch (_: Exception) {
            listening = false
            updateStatus("Couldn't start voice recognition • tap Start voice to retry")
        }
    }

    private fun scheduleListening() {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            if (sessionActive && voiceEnabled && resumed && !analyzing && !speaking) startListening()
        }, 650L)
    }

    private fun stopListening() {
        listening = false
        try { recognizer?.cancel() } catch (_: Exception) { }
    }

    private fun switchCamera() {
        if (!sessionActive) return
        frontCamera = !frontCamera
        latestFrame = null
        updateStatus("Switching camera…")
        bindCamera()
    }

    private fun stopSession() {
        sessionActive = false
        voiceEnabled = false
        latestFrame = null
        analyzing = false
        stopListening()
        tts?.stop()
        speaking = false
        cameraProvider?.unbindAll()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        voiceButton?.text = "Start voice"
        updateStatus("Vision session stopped • camera and microphone are inactive")
        answerView?.text = "The camera session has ended. Start a new session whenever you're ready."
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun updateStatus(message: String) { statusView?.text = message }

    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

    private fun button(value: String, action: () -> Unit) =
        Button(this).apply {
            text = value
            textSize = 11f
            isAllCaps = false
            setTextColor(-1)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(0xFF123B70.toInt())
                setStroke(dp(1), 0xFF3288E8.toInt())
            }
            setOnClickListener { action() }
        }

    private fun panelBackground() = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(15).toFloat()
        setColor(0xDD08172D.toInt())
        setStroke(dp(1), 0xFF24568D.toInt())
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onResume() {
        super.onResume()
        resumed = true
        if (sessionActive) startListening()
    }

    override fun onPause() {
        resumed = false
        stopListening()
        tts?.stop()
        speaking = false
        super.onPause()
    }

    override fun onDestroy() {
        stopSession()
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        tts?.shutdown()
        tts = null
        cameraExecutor.shutdown()
        super.onDestroy()
    }
}
