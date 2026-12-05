package com.michael.myandroidai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.max

/** Small native robot face with a lightweight blink animation. */
class RobotFaceView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val face = RectF()
    private val leftEye = RectF()
    private val rightEye = RectF()
    private val startedAt = SystemClock.uptimeMillis()
    private var attached = false

    init {
        contentDescription = "Animated My Android AI robot companion"
        isClickable = true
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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val unit = max(1f, minOf(w, h))
        val cx = w / 2f
        val cy = h / 2f

        paint.color = 0xFF111326.toInt()
        face.set(w * 0.08f, h * 0.08f, w * 0.92f, h * 0.92f)
        canvas.drawRoundRect(face, unit * 0.28f, unit * 0.28f, paint)

        paint.color = 0xFF8B5CF6.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = max(1.5f, unit * 0.035f)
        canvas.drawRoundRect(face, unit * 0.28f, unit * 0.28f, paint)
        paint.style = Paint.Style.FILL

        val elapsed = (SystemClock.uptimeMillis() - startedAt) % 3600L
        val blinking = elapsed in 3150L..3270L
        val eyeHeight = if (blinking) unit * 0.025f else unit * 0.13f
        leftEye.set(cx - unit * 0.25f, cy - eyeHeight / 2f, cx - unit * 0.08f, cy + eyeHeight / 2f)
        rightEye.set(cx + unit * 0.08f, cy - eyeHeight / 2f, cx + unit * 0.25f, cy + eyeHeight / 2f)
        paint.color = 0xFF6EE7FF.toInt()
        canvas.drawRoundRect(leftEye, unit * 0.08f, unit * 0.08f, paint)
        canvas.drawRoundRect(rightEye, unit * 0.08f, unit * 0.08f, paint)

        paint.color = 0xFFA78BFA.toInt()
        canvas.drawRoundRect(
            cx - unit * 0.13f, cy + unit * 0.22f,
            cx + unit * 0.13f, cy + unit * 0.27f,
            unit * 0.03f, unit * 0.03f, paint
        )
        if (attached) postInvalidateDelayed(90L)
    }
}
