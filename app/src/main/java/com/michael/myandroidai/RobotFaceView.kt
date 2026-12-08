package com.michael.myandroidai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.max
import kotlin.math.sin

/** Reusable, native-canvas mascot. State changes are driven by application events. */
class RobotFaceView(context: Context) : View(context) {
    enum class State { IDLE, LISTENING, THINKING, SPEAKING, SUCCESS, ERROR }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val face = RectF()
    private val eye = RectF()
    private val startedAt = SystemClock.uptimeMillis()
    private var attached = false
    private var visible = true
    private var reducedMotion = false
    private var state = State.IDLE
    private var speed = 1f

    init {
        contentDescription = "Animated JARVIS assistant"
        isClickable = true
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
        contentDescription = "JARVIS assistant, ${next.name.lowercase()}"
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val unit = max(1f, minOf(w, h))
        val elapsed = (SystemClock.uptimeMillis() - startedAt) / 1000f
        val t = if (reducedMotion) 0f else elapsed * speed
        val cx = w / 2f
        val bob = if (state == State.IDLE && !reducedMotion) sin(t * 1.4f) * unit * 0.025f else 0f
        val cy = h / 2f + bob
        val scale = if (state == State.SUCCESS && !reducedMotion) 1f + 0.035f * sin(t * 5f) else 1f

        // Soft ambient halo and two restrained orbital accents.
        paint.style = Paint.Style.FILL
        paint.color = 0x263B16A8
        canvas.drawCircle(cx, cy, unit * (0.48f + if (state == State.LISTENING) 0.04f else 0f), paint)
        if (!reducedMotion) {
            val orbit = t * if (state == State.THINKING) 1.25f else 0.35f
            repeat(3) { i ->
                val a = orbit + i * 2.094f
                val px = cx + kotlin.math.cos(a) * unit * 0.43f
                val py = cy + kotlin.math.sin(a) * unit * 0.34f
                paint.color = if (state == State.THINKING) 0xFFB69CFF.toInt() else 0x777C5CDB
                canvas.drawCircle(px, py, unit * (0.025f + (i % 2) * 0.008f), paint)
            }
        }

        canvas.save()
        canvas.scale(scale, scale, cx, cy)
        face.set(w * 0.09f, h * 0.10f + bob, w * 0.91f, h * 0.90f + bob)
        paint.color = 0xFF171626.toInt()
        canvas.drawRoundRect(face, unit * 0.29f, unit * 0.29f, paint)
        paint.color = 0xFF4B3B70.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1.5f, unit * 0.025f)
        canvas.drawRoundRect(face, unit * 0.29f, unit * 0.29f, paint)
        paint.style = Paint.Style.FILL

        val blinkPhase = (elapsed % 4.1f)
        val blink = !reducedMotion && state == State.IDLE && blinkPhase in 3.82f..3.96f
        val eyeHeight = if (blink) unit * 0.025f else unit * if (state == State.LISTENING) 0.17f else 0.13f
        val gaze = if (!reducedMotion && state == State.THINKING) sin(t * 2.2f) * unit * 0.035f else 0f
        val eyeY = cy - unit * 0.08f
        paint.color = if (state == State.ERROR) 0xFFFFA7A7.toInt() else 0xFFC5B4FF.toInt()
        paint.setShadowLayer(if (reducedMotion) 0f else unit * 0.07f, 0f, 0f, 0xAA8B5CF6.toInt())
        eye.set(cx - unit * 0.27f + gaze, eyeY - eyeHeight / 2f, cx - unit * 0.09f + gaze, eyeY + eyeHeight / 2f)
        canvas.drawRoundRect(eye, unit * 0.08f, unit * 0.08f, paint)
        eye.set(cx + unit * 0.09f + gaze, eyeY - eyeHeight / 2f, cx + unit * 0.27f + gaze, eyeY + eyeHeight / 2f)
        canvas.drawRoundRect(eye, unit * 0.08f, unit * 0.08f, paint)
        paint.clearShadowLayer()

        // Speaking uses a visual mouth pulse only; this view never plays audio.
        val mouthWidth = if (state == State.SPEAKING && !reducedMotion)
            unit * (0.12f + 0.06f * (0.5f + 0.5f * sin(t * 8f))) else unit * 0.19f
        val mouthHeight = if (state == State.SPEAKING && !reducedMotion) unit * 0.055f else unit * 0.025f
        paint.color = if (state == State.ERROR) 0xFFFF8A8A.toInt() else 0xFF9B7BFA.toInt()
        canvas.drawRoundRect(cx - mouthWidth / 2f, cy + unit * 0.20f,
            cx + mouthWidth / 2f, cy + unit * 0.20f + mouthHeight, unit * 0.03f, unit * 0.03f, paint)

        if (state == State.LISTENING) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = unit * 0.018f
            paint.color = 0x889B7BFA.toInt()
            canvas.drawCircle(cx, cy, unit * (0.47f + if (reducedMotion) 0f else 0.025f * sin(t * 3f)), paint)
            paint.style = Paint.Style.FILL
        }
        canvas.restore()

        if (attached && visible && !reducedMotion) postInvalidateDelayed(50L)
    }
}
