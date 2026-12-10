package com.michael.myandroidai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.max
import kotlin.math.sin

/**
 * Lightweight native-canvas humanoid mascot for the floating assistant panel.
 * Its pose, eyes and ambient effects react to the assistant's current state.
 */
class RobotFaceView(context: Context) : View(context) {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING, SUCCESS, ERROR, HAPPY, CURIOUS, CONFUSED, SAD, CELEBRATING }
    enum class Gesture { NONE, WAVE, GREET, SALUTE, THUMBS_UP, SHRUG, NOD, SHAKE_HEAD, FAREWELL, CURIOUS, CONFUSED, CELEBRATING }

    private var gesture = Gesture.NONE
    private var gestureEndsAt = 0L

    /** Play a short, visible body-language animation, then return to the current expression. */
    fun performGesture(action: Gesture, durationMs: Long = 1800L) {
        gesture = action
        gestureEndsAt = SystemClock.uptimeMillis() + durationMs.coerceIn(400L, 5000L)
        contentDescription = "Android assistant companion, ${action.name.lowercase().replace('_', ' ')}"
        invalidate()
        postDelayed({
            if (SystemClock.uptimeMillis() >= gestureEndsAt) {
                gesture = Gesture.NONE
                contentDescription = "Android assistant companion, ${state.name.lowercase()}"
                invalidate()
            }
        }, durationMs.coerceIn(400L, 5000L))
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = RectF()
    private val startedAt = SystemClock.uptimeMillis()
    private var attached = false
    private var visible = true
    private var reducedMotion = false
    private var state = State.IDLE
    private var speed = 1f

    init {
        contentDescription = "Android assistant companion, idle"
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            reducedMotion = (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)
                ?.isEnabled == true && android.provider.Settings.Global.getFloat(
                    context.contentResolver, "animator_duration_scale", 1f
                ) == 0f
        }
    }

    fun setState(next: State) {
        if (state == next) return
        state = next
        contentDescription = "Android assistant companion, ${next.name.lowercase()}"
        invalidate()
    }

    fun setAnimationSpeed(multiplier: Float) {
        speed = multiplier.coerceIn(0.35f, 1.8f)
        invalidate()
    }

    fun setReducedMotion(enabled: Boolean) {
        reducedMotion = enabled
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        invalidate()
    }

    override fun onDetachedFromWindow() {
        attached = false
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        visible = visibility == VISIBLE
        if (visible) invalidate()
    }

    private fun line(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, color: Int, width: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = width
        paint.color = color
        canvas.drawLine(x1, y1, x2, y2, paint)
        paint.style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val unit = max(1f, minOf(w, h))
        val elapsed = (SystemClock.uptimeMillis() - startedAt) / 1000f
        val t = if (reducedMotion) 0f else elapsed * speed
        val cx = w / 2f
        val cy = h / 2f
        val idleBob = if (state == State.IDLE && !reducedMotion) sin(t * 1.7f) * unit * 0.025f else 0f
        val bodyBob = idleBob + if (state == State.LISTENING && !reducedMotion) sin(t * 4f) * unit * 0.012f else 0f
        val pulse = if (!reducedMotion && state == State.LISTENING) 0.035f * (0.5f + 0.5f * sin(t * 4f)) else 0f
        val accent = when (state) {
            State.ERROR -> 0xFFFF929D.toInt()
            State.SUCCESS -> 0xFF8DE8C0.toInt()
            else -> 0xFFBDA7FF.toInt()
        }

        // Ambient glow and orbiting particles.
        paint.style = Paint.Style.FILL
        paint.color = 0x263B16A8
        canvas.drawCircle(cx, cy, unit * (0.47f + pulse), paint)
        if (!reducedMotion && state == State.THINKING) {
            repeat(3) { i ->
                val angle = t * 2.1f + i * 2.094f
                paint.color = 0xFFD2C4FF.toInt()
                canvas.drawCircle(
                    cx + kotlin.math.cos(angle) * unit * 0.39f,
                    cy + kotlin.math.sin(angle) * unit * 0.37f,
                    unit * 0.035f,
                    paint
                )
            }
        }

        canvas.save()
        val scale = if (state == State.SUCCESS && !reducedMotion) 1f + 0.025f * sin(t * 5f) else 1f
        canvas.scale(scale, scale, cx, cy)

        if (gesture != Gesture.NONE && SystemClock.uptimeMillis() >= gestureEndsAt) gesture = Gesture.NONE
        val gestureWave = if (!reducedMotion && (gesture == Gesture.WAVE || gesture == Gesture.FAREWELL))
            sin(t * 9f) * unit * 0.11f else 0f
        val y = bodyBob
        val stroke = unit * 0.055f

        // Legs and feet, drawn behind the torso.
        line(canvas, cx - unit * 0.075f, cy + unit * 0.22f + y, cx - unit * 0.105f, cy + unit * 0.39f + y, 0xFF8B79B7.toInt(), stroke)
        line(canvas, cx + unit * 0.075f, cy + unit * 0.22f + y, cx + unit * 0.105f, cy + unit * 0.39f + y, 0xFF8B79B7.toInt(), stroke)
        line(canvas, cx - unit * 0.105f, cy + unit * 0.39f + y, cx - unit * 0.035f, cy + unit * 0.39f + y, 0xFFC5B4FF.toInt(), stroke * 0.82f)
        line(canvas, cx + unit * 0.105f, cy + unit * 0.39f + y, cx + unit * 0.175f, cy + unit * 0.39f + y, 0xFFC5B4FF.toInt(), stroke * 0.82f)

        // Arms: the right arm gives a small wave on success.
        val wave = if (!reducedMotion && state == State.SUCCESS) sin(t * 7f) * unit * 0.09f else 0f
        val leftHandX = if (gesture == Gesture.CELEBRATING || gesture == Gesture.SHRUG) cx - unit * 0.25f else cx - unit * 0.23f
        val leftHandY = if (gesture == Gesture.CELEBRATING) cy - unit * 0.17f + y else cy + unit * 0.17f + y
        val rightHandX = if (gesture == Gesture.THUMBS_UP || gesture == Gesture.GREET || gesture == Gesture.SALUTE) cx + unit * 0.22f else cx + unit * 0.23f
        val rightHandY = when (gesture) {
            Gesture.CELEBRATING, Gesture.GREET -> cy - unit * 0.18f + y
            Gesture.SALUTE -> cy - unit * 0.30f + y
            Gesture.THUMBS_UP -> cy - unit * 0.10f + y
            Gesture.SHRUG -> cy - unit * 0.08f + y
            else -> cy + unit * 0.13f + y - wave - gestureWave
        }
        line(canvas, cx - unit * 0.13f, cy - unit * 0.005f + y, leftHandX, leftHandY, 0xFF8B79B7.toInt(), stroke)
        line(canvas, cx + unit * 0.13f, cy - unit * 0.005f + y, rightHandX, rightHandY, 0xFF8B79B7.toInt(), stroke)
        paint.color = accent
        canvas.drawCircle(leftHandX, leftHandY, unit * 0.045f, paint)
        canvas.drawCircle(rightHandX, rightHandY, unit * 0.045f, paint)
        if (gesture == Gesture.THUMBS_UP) {
            line(canvas, rightHandX, rightHandY, rightHandX + unit * 0.015f, rightHandY - unit * 0.10f, accent, stroke * 0.7f)
        }

        // Compact chest plate and shoulders.
        shape.set(cx - unit * 0.16f, cy - unit * 0.06f + y, cx + unit * 0.16f, cy + unit * 0.27f + y)
        paint.color = 0xFF211A35.toInt()
        canvas.drawRoundRect(shape, unit * 0.10f, unit * 0.10f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1f, unit * 0.012f)
        paint.color = 0xFF8068B8.toInt()
        canvas.drawRoundRect(shape, unit * 0.10f, unit * 0.10f, paint)
        paint.style = Paint.Style.FILL
        paint.color = accent
        canvas.drawRoundRect(
            cx - unit * 0.055f, cy + unit * 0.035f + y,
            cx + unit * 0.055f, cy + unit * 0.075f + y,
            unit * 0.02f, unit * 0.02f, paint
        )
        paint.color = 0xFF77629F.toInt()
        canvas.drawCircle(cx, cy + unit * 0.17f + y, unit * 0.025f, paint)

        // Neck and rounded humanoid head.
        shape.set(cx - unit * 0.055f, cy - unit * 0.19f + y, cx + unit * 0.055f, cy - unit * 0.08f + y)
        paint.color = 0xFF8B79B7.toInt()
        canvas.drawRoundRect(shape, unit * 0.025f, unit * 0.025f, paint)
        val headY = cy - unit * 0.29f + y
        val headTilt = when (gesture) {
            Gesture.CURIOUS, Gesture.SHRUG -> -10f
            Gesture.CONFUSED -> 9f
            Gesture.SHAKE_HEAD -> if (!reducedMotion) sin(t * 8f) * 12f else 0f
            Gesture.NOD -> if (!reducedMotion) sin(t * 8f) * 8f else 0f
            else -> 0f
        }
        canvas.save()
        canvas.rotate(headTilt, cx, headY)
        paint.color = 0xFF29213F.toInt()
        canvas.drawRoundRect(
            cx - unit * 0.205f, headY - unit * 0.16f,
            cx + unit * 0.205f, headY + unit * 0.14f,
            unit * 0.105f, unit * 0.105f, paint
        )
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1.2f, unit * 0.018f)
        paint.color = 0xFF9B7BFA.toInt()
        canvas.drawRoundRect(
            cx - unit * 0.205f, headY - unit * 0.16f,
            cx + unit * 0.205f, headY + unit * 0.14f,
            unit * 0.105f, unit * 0.105f, paint
        )
        paint.style = Paint.Style.FILL

        // Antenna and status light.
        line(canvas, cx, headY - unit * 0.16f, cx, headY - unit * 0.225f, 0xFF9B7BFA.toInt(), unit * 0.018f)
        paint.color = accent
        canvas.drawCircle(cx, headY - unit * 0.24f, unit * 0.027f, paint)

        // Expressive eyes: wide while listening, glance around while thinking, blink at rest.
        val blink = !reducedMotion && state == State.IDLE && elapsed % 4.3f in 4.02f..4.15f
        val eyeHeight = if (blink) unit * 0.012f else unit * when {
            state == State.LISTENING || state == State.HAPPY || state == State.CELEBRATING -> 0.058f
            state == State.SAD -> 0.025f
            else -> 0.043f
        }
        val gaze = if (!reducedMotion && state == State.THINKING) sin(t * 2.4f) * unit * 0.025f else 0f
        paint.color = accent
        paint.setShadowLayer(if (reducedMotion) 0f else unit * 0.045f, 0f, 0f, 0xAA8B5CF6.toInt())
        canvas.drawRoundRect(
            cx - unit * 0.125f + gaze, headY - eyeHeight / 2f,
            cx - unit * 0.045f + gaze, headY + eyeHeight / 2f,
            unit * 0.025f, unit * 0.025f, paint
        )
        canvas.drawRoundRect(
            cx + unit * 0.045f + gaze, headY - eyeHeight / 2f,
            cx + unit * 0.125f + gaze, headY + eyeHeight / 2f,
            unit * 0.025f, unit * 0.025f, paint
        )
        paint.clearShadowLayer()

        // Mouth animation follows speech state without generating audio.
        val mouthWidth = if (state == State.SPEAKING && !reducedMotion)
            unit * (0.065f + 0.025f * (0.5f + 0.5f * sin(t * 8f))) else unit * 0.075f
        val mouthHeight = when {
            state == State.SPEAKING && !reducedMotion -> unit * 0.035f
            state == State.HAPPY || state == State.SUCCESS || state == State.CELEBRATING -> unit * 0.025f
            state == State.SAD || state == State.CONFUSED || state == State.ERROR -> unit * 0.006f
            else -> unit * 0.012f
        }
        paint.color = accent
        canvas.drawRoundRect(
            cx - mouthWidth / 2f, headY + unit * 0.075f,
            cx + mouthWidth / 2f, headY + unit * 0.075f + mouthHeight,
            unit * 0.018f, unit * 0.018f, paint
        )
        if (gesture == Gesture.THUMBS_UP || state == State.CELEBRATING) {
            paint.color = 0xFFD9C9FF.toInt()
            canvas.drawCircle(cx - unit * 0.28f, cy - unit * 0.18f, unit * 0.018f, paint)
            canvas.drawCircle(cx + unit * 0.29f, cy - unit * 0.25f, unit * 0.018f, paint)
        }

        // Listening ring expands gently around the whole companion.
        if (state == State.LISTENING) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = max(1f, unit * 0.012f)
            paint.color = 0x889B7BFA.toInt()
            canvas.drawCircle(cx, cy, unit * (0.445f + pulse), paint)
            paint.style = Paint.Style.FILL
        }

        canvas.restore() // head expression transform
        if (gesture == Gesture.SALUTE) {
            line(canvas, cx + unit * 0.13f, cy - unit * 0.005f + y, cx + unit * 0.19f, cy - unit * 0.29f + y, 0xFF8B79B7.toInt(), stroke)
        }
        canvas.restore()
        if (attached && visible && !reducedMotion) postInvalidateDelayed(50L)
    }
}
