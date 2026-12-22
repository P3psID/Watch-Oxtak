package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

internal class BotMark(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width, height) / 64f
        val saved = canvas.save()
        canvas.translate((width - 64f * scale) / 2, (height - 64f * scale) / 2)
        canvas.scale(scale, scale)
        paint.color = 0xfff4f2fc.toInt()
        canvas.drawCircle(32f, 32f, 31f, paint)
        paint.color = Color.BLACK
        paint.strokeWidth = 7.4f
        canvas.drawLine(43f, 15f, 49f, 21f, paint)
        canvas.drawLine(32f, 24f, 38f, 30f, paint)
        canvas.restoreToCount(saved)
    }
}
