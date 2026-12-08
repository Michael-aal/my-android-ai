package com.michael.myandroidai

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/**
 * Lightweight, locally rendered space scene. It needs no network, image downloads,
 * or permissions and gently animates stars, nebula clouds, and the planetary horizon.
 */
class SpaceSceneView(context: Context) : View(context) {
    private data class Star(val x: Float, val y: Float, val radius: Float, val phase: Float, val drift: Float)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stars = List(115) {
        val random = Random(2026 + it * 37)
        Star(random.nextFloat(), random.nextFloat(), 0.45f + random.nextFloat() * 1.35f,
            random.nextFloat() * 6.28f, 0.15f + random.nextFloat() * 0.45f)
    }
    private val horizon = Path()
    private var attached = false
    private var animationEnabled = true
    private val startedAt = SystemClock.uptimeMillis()

    init {
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        contentDescription = "Animated deep-space background with stars and a planetary horizon"
    }

    fun setAnimationEnabled(enabled: Boolean) {
        animationEnabled = enabled
        if (enabled && attached) invalidate()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        animationEnabled = visibility == View.VISIBLE
        if (animationEnabled && attached) invalidate()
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
        val seconds = (SystemClock.uptimeMillis() - startedAt) / 1000f

        canvas.drawColor(Color.rgb(2, 5, 19))

        drawNebula(canvas, w * (0.22f + 0.035f * sin(seconds * 0.035f)), h * 0.28f,
            w * 0.58f, Color.argb(48, 26, 67, 190))
        drawNebula(canvas, w * (0.76f + 0.04f * sin(seconds * 0.027f + 1.4f)), h * 0.47f,
            w * 0.48f, Color.argb(42, 87, 35, 190))
        drawNebula(canvas, w * 0.48f, h * (0.64f + 0.025f * sin(seconds * 0.02f)),
            w * 0.7f, Color.argb(30, 0, 115, 220))

        stars.forEach { star ->
            val twinkle = (0.42f + 0.58f * sin(seconds * star.drift + star.phase)).coerceIn(0.12f, 1f)
            val y = ((star.y * h + seconds * star.drift * 2.2f) % h)
            paint.color = Color.argb((twinkle * 220).toInt(), 205, 225, 255)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(star.x * w, y, star.radius, paint)
        }

        // Cinematic moving light trails add a subtle video-like sense of depth.
        val cometProgress = (seconds * 0.075f) % 1f
        repeat(3) { index ->
            val phase = (cometProgress + index * 0.37f) % 1f
            val x = phase * w * 1.25f - w * 0.12f
            val y = h * (0.16f + index * 0.17f) + sin(seconds * 0.18f + index) * h * 0.025f
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = resources.displayMetrics.density * (1.1f + index * 0.35f)
            paint.shader = LinearGradient(x - w * 0.13f, y - h * 0.025f, x, y,
                intArrayOf(Color.TRANSPARENT, Color.argb(25, 95, 170, 255), Color.argb(190, 135, 205, 255)),
                null, Shader.TileMode.CLAMP)
            canvas.drawLine(x - w * 0.13f, y - h * 0.025f, x, y, paint)
            paint.shader = null
            paint.style = Paint.Style.FILL
        }

        // Small distant moon.
        val moonX = w * 0.79f
        val moonY = h * 0.62f
        paint.shader = RadialGradient(moonX - w * 0.018f, moonY - w * 0.018f, w * 0.095f,
            intArrayOf(Color.rgb(43, 82, 154), Color.rgb(8, 18, 48), Color.rgb(2, 5, 18)),
            floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(moonX, moonY, w * 0.095f, paint)
        paint.shader = null

        // Slow-moving blue planetary horizon occupying the lower part of the screen.
        val horizonOffset = sin(seconds * 0.025f) * h * 0.012f
        horizon.reset()
        horizon.moveTo(0f, h * 0.76f + horizonOffset)
        horizon.cubicTo(w * 0.28f, h * 0.68f + horizonOffset,
            w * 0.62f, h * 0.82f + horizonOffset, w, h * 0.59f + horizonOffset)
        horizon.lineTo(w, h)
        horizon.lineTo(0f, h)
        horizon.close()
        paint.shader = LinearGradient(0f, h * 0.64f, w * 0.35f, h,
            intArrayOf(Color.rgb(13, 42, 102), Color.rgb(4, 14, 42), Color.rgb(1, 5, 19)),
            floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP)
        canvas.drawPath(horizon, paint)
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = resources.displayMetrics.density * 1.5f
        paint.color = Color.argb(190, 50, 145, 255)
        canvas.drawPath(horizon, paint)
        paint.style = Paint.Style.FILL

        // Atmospheric blue rim glow.
        paint.shader = RadialGradient(w * 0.54f, h * 0.76f + horizonOffset,
            w * 0.55f, intArrayOf(Color.argb(45, 35, 125, 255), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, h * 0.55f, w, h, paint)
        paint.shader = null

        if (attached && animationEnabled) postInvalidateDelayed(48L)
    }

    private fun drawNebula(canvas: Canvas, cx: Float, cy: Float, radius: Float, color: Int) {
        paint.shader = RadialGradient(cx, cy, radius,
            intArrayOf(color, Color.argb(Color.alpha(color) / 2, 48, 42, 150), Color.TRANSPARENT),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null
    }
}
