package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View

internal class CallHalo(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var radius = 0f
    private var glow: RadialGradient? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        radius = minOf(w, h) / 2f
        if (radius <= 0f) return
        glow = RadialGradient(w / 2f, h / 2f, radius,
            intArrayOf(0x00178dff, 0x22178dff, 0xc800a9ff.toInt(), 0x44006fdc, 0x00178dff),
            floatArrayOf(0f, .48f, .64f, .75f, 1f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (radius <= 0f) return
        val x = width / 2f
        val y = height / 2f
        paint.shader = glow
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x, y, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.color = 0xff46c6ff.toInt()
        paint.strokeWidth = context.dp(1).toFloat()
        canvas.drawCircle(x, y, .64f * radius, paint)
    }
}
