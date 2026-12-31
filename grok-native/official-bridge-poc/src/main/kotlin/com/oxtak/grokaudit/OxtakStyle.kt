package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.widget.TextView
import android.graphics.Typeface
import kotlin.math.roundToInt

internal val ink = 0xfff8f8f8.toInt()
internal val dim = 0xffa6a7ab.toInt()
internal val night = 0xff1d1c1c.toInt()
internal val nearBlack = 0xff0d0e10.toInt()
internal val surface = 0xff222326.toInt()
internal val blue = 0xff178dff.toInt()
internal val blueFill = 0xff006dd4.toInt()
internal val line = 0xff414145.toInt()

internal fun Context.dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

internal fun Context.shape(color: Int, radius: Int, border: Int? = null, borderWidth: Int = 1) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
    if (border != null) setStroke(dp(borderWidth), border)
}

internal fun Context.text(value: String, size: Float, color: Int = ink) = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    includeFontPadding = false
}

internal enum class Glyph {
    PANEL, MIC, MUTED, WAVE, SEND, CLOSE, CHECK, PHONE, CALL, SPEAKER, PLUS, SEARCH, PROFILE, SETTINGS, EDIT, LOGOUT, EXIT,
}

internal class Symbol(
    context: Context, var glyph: Glyph, description: String, private val color: Int = ink,
    fill: Int = Color.TRANSPARENT, private val glyphSize: Int = 24,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = this@Symbol.color
        strokeWidth = 1.85f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    private val path = Path()
    init {
        contentDescription = description
        isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(0x28ffffff), context.shape(fill, 99), context.shape(-1, 99))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width, height, context.dp(glyphSize)) / 24f
        canvas.save()
        canvas.translate((width - scale * 24f) / 2f, (height - scale * 24f) / 2f)
        canvas.scale(scale, scale)
        fun segment(x: Float, y: Float, x2: Float, y2: Float) = canvas.drawLine(x, y, x2, y2, paint)
        fun trace(vararg xy: Float) {
            path.reset()
            path.moveTo(xy[0], xy[1])
            for (i in 2 until xy.size step 2) path.lineTo(xy[i], xy[i + 1])
            canvas.drawPath(path, paint)
        }
        when (glyph) {
            Glyph.PANEL -> {
                canvas.drawRoundRect(2f, 5f, 22f, 19f, 2.4f, 2.4f, paint)
                segment(8f, 5f, 8f, 19f)
            }
            Glyph.MIC, Glyph.MUTED -> {
                canvas.drawRoundRect(8.6f, 1.5f, 15.4f, 15f, 3.4f, 3.4f, paint)
                canvas.drawArc(4.6f, 5.9f, 19.4f, 19.5f, 0f, 180f, false, paint)
                segment(12f, 19.6f, 12f, 23f)
                segment(6f, 23f, 18f, 23f)
                if (glyph == Glyph.MUTED) segment(3f, 3f, 21f, 21f)
            }
            Glyph.WAVE -> {
                segment(2f, 9f, 2f, 15f)
                segment(7f, 3f, 7f, 21f)
                segment(12f, 7f, 12f, 17f)
                segment(17f, 2f, 17f, 22f)
                segment(22f, 8f, 22f, 16f)
            }
            Glyph.SEND -> {
                segment(12f, 21f, 12f, 4f)
                trace(5f, 11f, 12f, 4f, 19f, 11f)
            }
            Glyph.CLOSE -> {
                segment(5f, 5f, 19f, 19f)
                segment(19f, 5f, 5f, 19f)
            }
            Glyph.CHECK -> trace(3.5f, 12.5f, 9f, 18f, 21f, 6f)
            Glyph.EXIT -> {
                path.reset()
                path.moveTo(17f, 6.8f)
                path.lineTo(17f, 4.7f)
                path.quadTo(17f, 2.6f, 14.9f, 2.6f)
                path.lineTo(6.1f, 2.6f)
                path.quadTo(4f, 2.6f, 4f, 4.7f)
                path.lineTo(4f, 19.3f)
                path.quadTo(4f, 21.4f, 6.1f, 21.4f)
                path.lineTo(14.9f, 21.4f)
                path.quadTo(17f, 21.4f, 17f, 19.3f)
                path.lineTo(17f, 17.2f)
                canvas.drawPath(path, paint)
                segment(12f, 12f, 21f, 12f)
                trace(18f, 9f, 21f, 12f, 18f, 15f)
            }
            Glyph.LOGOUT -> {
                trace(7f, 9f, 7f, 4f, 21f, 1f, 21f, 23f, 7f, 20f, 7f, 15f)
                segment(1.5f, 12f, 15.5f, 12f)
                trace(12f, 8.5f, 15.5f, 12f, 12f, 15.5f)
            }
            Glyph.CALL -> {
                canvas.rotate(90f, 12f, 12f)
                path.reset()
                path.moveTo(20.8f, 4.5f)
                path.lineTo(17.6f, 2.4f)
                path.quadTo(16.5f, 1.7f, 15.7f, 2.8f)
                path.lineTo(13.3f, 6f)
                path.quadTo(12.6f, 7f, 13.4f, 7.9f)
                path.lineTo(15f, 9.5f)
                path.quadTo(13.5f, 13.2f, 9.4f, 15f)
                path.lineTo(7.7f, 13.3f)
                path.quadTo(6.7f, 12.5f, 5.8f, 13.3f)
                path.lineTo(2.5f, 15.8f)
                path.quadTo(1.5f, 16.7f, 2.3f, 17.8f)
                path.lineTo(4.4f, 21f)
                path.quadTo(5.2f, 22.1f, 6.7f, 21.8f)
                path.cubicTo(14.4f, 20.3f, 20.4f, 14.3f, 21.9f, 6.7f)
                path.quadTo(22.1f, 5.4f, 20.8f, 4.5f)
                path.close()
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.STROKE
            }
            Glyph.PHONE -> {
                path.reset()
                path.moveTo(1f, 15f)
                path.cubicTo(1f, 7f, 23f, 7f, 23f, 15f)
                path.lineTo(23f, 17f)
                path.quadTo(23f, 19f, 17f, 17f)
                path.lineTo(17f, 13.5f)
                path.quadTo(12f, 11.7f, 7f, 13.5f)
                path.lineTo(7f, 17f)
                path.quadTo(1f, 19f, 1f, 17f)
                path.close()
                paint.style = Paint.Style.FILL
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.STROKE
            }
            Glyph.SPEAKER -> {
                trace(2f, 9f, 6f, 9f, 12f, 4f, 12f, 20f, 6f, 15f, 2f, 15f, 2f, 9f)
                canvas.drawArc(9f, 6f, 20f, 18f, -45f, 90f, false, paint)
                canvas.drawArc(8f, 2f, 24f, 22f, -45f, 90f, false, paint)
            }
            Glyph.PLUS -> {
                segment(4f, 12f, 20f, 12f)
                segment(12f, 4f, 12f, 20f)
            }
            Glyph.SEARCH -> {
                canvas.drawCircle(10f, 10f, 6.2f, paint)
                segment(14.5f, 14.5f, 21f, 21f)
            }
            Glyph.PROFILE -> {
                canvas.drawCircle(12f, 12f, 10f, paint)
                canvas.drawCircle(12f, 9f, 3f, paint)
                canvas.drawArc(5f, 14f, 19f, 23f, 192f, 156f, false, paint)
            }
            Glyph.SETTINGS -> {
                canvas.drawCircle(12f, 12f, 8f, paint)
                canvas.drawCircle(12f, 12f, 3.2f, paint)
                for (i in 0 until 8) {
                    canvas.save()
                    canvas.rotate(i * 45f, 12f, 12f)
                    segment(12f, 1f, 12f, 4f)
                    canvas.restore()
                }
            }
            Glyph.EDIT -> {
                trace(16f, 3f, 3f, 3f, 3f, 21f, 21f, 21f, 21f, 12f)
                trace(9f, 15f, 10f, 10f, 19f, 1f, 23f, 5f, 14f, 14f, 9f, 15f)
            }
        }
        canvas.restore()
    }
}

internal class Waveform(context: Context, private val solidColor: Int? = null) : View(context) {
    private val heights = intArrayOf(3, 4, 7, 12, 18, 24, 16, 12, 22, 35, 46, 35, 22, 12, 16, 24, 18, 12, 7, 4, 3)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private var level = 0f
    private var restingLevel = 0f

    fun setRestingLevel(value: Float) {
        if (restingLevel == value) return
        restingLevel = value
        invalidate()
    }

    fun update(value: Float) {
        if (kotlin.math.abs(level - value) < .035f && value != 0f) return
        if (level == value) return
        level = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val step = width.toFloat() / (heights.size + 1)
        val center = height * .5f
        paint.strokeWidth = (step * .42f).coerceIn(1f, context.dp(4).toFloat())
        val amplitude = maxOf(level, restingLevel)
        for (i in heights.indices) {
            val magnitude = 1f + heights[i] * amplitude * .01f * height
            paint.color = solidColor ?: if (i in 6..14) blue else 0xffcbe8ff.toInt()
            val x = (i + 1) * step
            canvas.drawLine(x, center - magnitude, x, center + magnitude, paint)
        }
    }
}


