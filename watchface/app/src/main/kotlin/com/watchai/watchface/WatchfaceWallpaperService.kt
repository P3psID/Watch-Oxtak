package com.watchai.watchface

import android.graphics.Canvas
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder

/**
 * Fond d'écran animé (option A) : Android nous prête une surface (une toile) derrière l'écran d'accueil
 * et l'écran de verrouillage, et c'est nous qui y dessinons la watchface.
 *
 * Pour économiser la batterie, on ne dessine que quand l'écran est visible, et seulement quand
 * quelque chose change (voir [FaceUpdates]).
 */
class WatchfaceWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = WatchfaceEngine()

    private inner class WatchfaceEngine : Engine() {

        private val renderer = WatchfaceRenderer(this@WatchfaceWallpaperService)
        private var surfaceW = 0
        private var surfaceH = 0
        private val updates = FaceUpdates(this@WatchfaceWallpaperService) { drawFrame() }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceW = width
            surfaceH = height
            drawFrame()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) {
                updates.start()
                drawFrame() // l'heure a pu changer pendant que l'écran était éteint
            } else {
                updates.stop()
            }
        }

        override fun onDestroy() {
            updates.stop()
            super.onDestroy()
        }

        private fun drawFrame() {
            if (surfaceW == 0 || surfaceH == 0) return
            val holder = surfaceHolder
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                if (canvas != null) {
                    renderer.draw(canvas, surfaceW, surfaceH, SystemState.read(this@WatchfaceWallpaperService))
                }
            } catch (e: IllegalStateException) {
                // La surface a été détruite entre-temps : rien à dessiner.
            } finally {
                if (canvas != null) {
                    try {
                        holder.unlockCanvasAndPost(canvas)
                    } catch (e: IllegalStateException) {
                        // idem
                    }
                }
            }
        }
    }
}
