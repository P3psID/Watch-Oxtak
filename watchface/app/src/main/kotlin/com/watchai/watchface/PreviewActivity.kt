package com.watchai.watchface

import android.app.Activity
import android.app.WallpaperManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Écran de réglage : montre la watchface dans une fenêtre (sans toucher au fond d'écran du système)
 * et permet d'activer le « mode watchface » (service qui remet la watchface devant à chaque extinction).
 *
 * On peut forcer un état pour tester, par exemple :
 *   adb shell am start -n com.watchai.watchface/.PreviewActivity \
 *       --es time 2026-11-15T22:29 --ei battery 70 --ez charging true --ei wifi 2
 * Autres réglages : --ei w 368 --ei h 448 (format de l'écran simulé), --es target <paquet> (app lancée
 * au déverrouillage ; par défaut Grok Bot).
 */
class PreviewActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var face: WatchfaceView
    private lateinit var toggle: Button

    // L'aperçu se redessine de temps en temps pour suivre l'heure réelle.
    private val refresh = object : Runnable {
        override fun run() {
            face.invalidate()
            handler.postDelayed(this, 5_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        intent.getStringExtra("target")?.let { FaceSettings.setTarget(this, it) }

        face = WatchfaceView(
            this,
            aspectW = intent.getIntExtra("w", 368).toFloat(),
            aspectH = intent.getIntExtra("h", 448).toFloat(),
        ) { buildState() }

        toggle = smallButton("") { toggleWatchfaceMode() }
        refreshToggle()

        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(Color.rgb(32, 32, 32))
                setPadding(24, 48, 24, 24)
                addView(face, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { gravity = Gravity.CENTER_HORIZONTAL })
                addView(toggle, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                addView(
                    smallButton("Voir la watchface verrouillée") { WatchfaceActivity.show(this@PreviewActivity) },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
                )
                addView(
                    smallButton("Aperçu comme fond d'écran") { openWallpaperPreview() },
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
                )
            }
        )
    }

    override fun onResume() {
        super.onResume()
        refreshToggle()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun smallButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 14f
        setOnClickListener { onClick() }
    }

    /** Active ou arrête le mode watchface : la watchface revient devant à chaque extinction de l'écran. */
    private fun toggleWatchfaceMode() {
        val enable = !FaceSettings.enabled(this)
        FaceSettings.setEnabled(this, enable)
        if (enable) WakeService.start(this) else WakeService.stop(this)
        refreshToggle()
    }

    private fun refreshToggle() {
        toggle.text = if (FaceSettings.enabled(this)) "Mode watchface : ACTIVÉ (arrêter)" else "Mode watchface : arrêté (activer)"
    }

    /** État réel de l'appareil, sauf pour les valeurs forcées par les paramètres de lancement. */
    private fun buildState(): WatchfaceState {
        val real = SystemState.read(this)
        val forcedTime = intent.getStringExtra("time")?.let {
            try {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(it)?.time
            } catch (e: java.text.ParseException) {
                null
            }
        }
        return real.copy(
            timeMillis = forcedTime ?: real.timeMillis,
            batteryPercent = if (intent.hasExtra("battery")) intent.getIntExtra("battery", 100) else real.batteryPercent,
            charging = if (intent.hasExtra("charging")) intent.getBooleanExtra("charging", false) else real.charging,
            wifiLevel = if (intent.hasExtra("wifi")) intent.getIntExtra("wifi", -1) else real.wifiLevel,
        )
    }

    /** Ouvre l'aperçu officiel d'Android pour ce fond d'écran. Rien n'est appliqué sans appui sur « Définir ». */
    private fun openWallpaperPreview() {
        val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
            .putExtra(
                WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                ComponentName(this, WatchfaceWallpaperService::class.java),
            )
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Cet appareil n'a pas d'aperçu de fond d'écran animé", Toast.LENGTH_LONG).show()
        }
    }
}
