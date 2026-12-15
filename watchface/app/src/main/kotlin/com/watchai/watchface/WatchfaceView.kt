package com.watchai.watchface

import android.content.Context
import android.graphics.Canvas
import android.view.View

/**
 * Une vue qui dessine la watchface.
 *
 * Avec [aspectW] et [aspectH], elle garde le format (largeur / hauteur) de l'écran de la montre,
 * ce qui sert à simuler la montre dans une fenêtre. Sans eux, elle remplit tout l'espace.
 */
class WatchfaceView(
    context: Context,
    private val aspectW: Float = 0f,
    private val aspectH: Float = 0f,
    private val stateProvider: () -> WatchfaceState,
) : View(context) {

    private val renderer = WatchfaceRenderer(context)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (aspectW <= 0f || aspectH <= 0f) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val maxW = MeasureSpec.getSize(widthMeasureSpec)
        val maxH = MeasureSpec.getSize(heightMeasureSpec)
        var w = maxW
        var h = (w * aspectH / aspectW).toInt()
        if (h > maxH) {
            h = maxH
            w = (h * aspectW / aspectH).toInt()
        }
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        renderer.draw(canvas, width, height, stateProvider())
    }
}
