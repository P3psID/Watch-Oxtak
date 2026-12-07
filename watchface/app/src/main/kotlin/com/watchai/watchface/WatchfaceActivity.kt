package com.watchai.watchface

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import kotlin.math.abs

/**
 * L'état 2 de la montre : la watchface, affichée PAR-DESSUS l'écran de verrouillage.
 *
 * - Elle se déclare « à montrer même quand l'appareil est verrouillé » (manifeste + [setShowWhenLocked]) :
 *   c'est ce qu'utilisent les réveils et les écrans d'appel.
 * - Un glissement vers le haut (ou un appui long) demande au système de déverrouiller : sans code,
 *   c'est immédiat ; avec un code ou la biométrie, Android affiche son propre écran de saisie.
 * - Une fois déverrouillé, on lance l'app cible (Grok Bot) : c'est l'état 3.
 *
 * C'est [WakeService] qui remet cette activité devant à chaque extinction de l'écran.
 */
class WatchfaceActivity : Activity() {

    private lateinit var face: WatchfaceView
    private lateinit var updates: FaceUpdates

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        face = WatchfaceView(this) { SystemState.read(this) }
        updates = FaceUpdates(this) { face.invalidate() }

        val density = resources.displayMetrics.density
        val minDistance = 60 * density   // il faut glisser d'au moins 60 dp vers le haut
        val minVelocity = 150 * density  // et pas trop lentement
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val up = e1.y - e2.y
                val mostlyVertical = abs(up) > abs(e1.x - e2.x)
                if (up > minDistance && -velocityY > minVelocity && mostlyVertical) {
                    unlock()
                    return true
                }
                return false
            }

            // Secours : un appui long déverrouille aussi (utile pour tester sans glisser).
            override fun onLongPress(e: MotionEvent) = unlock()
        })
        face.setOnTouchListener { _, event -> gestures.onTouchEvent(event) }
        setContentView(face)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        updates.start()
        face.invalidate() // l'heure a pu changer pendant que l'écran était éteint
    }

    override fun onPause() {
        updates.stop()
        super.onPause()
    }

    // Appelée quand [WakeService] nous relance alors qu'on est déjà là (singleTask).
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        face.invalidate()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Demande au système de déverrouiller, puis lance l'app cible. */
    private fun unlock() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard != null && keyguard.isKeyguardLocked) {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    openTarget()
                }

                override fun onDismissCancelled() {
                    Log.i(TAG, "déverrouillage annulé : on reste sur la watchface")
                }

                override fun onDismissError() {
                    Log.w(TAG, "le système a refusé de déverrouiller")
                }
            })
        } else {
            openTarget()
        }
    }

    private fun openTarget() {
        val target = FaceSettings.target(this)
        val launch = packageManager.getLaunchIntentForPackage(target)
        if (launch == null) {
            Log.w(TAG, "app cible introuvable : $target")
            Toast.makeText(this, "App introuvable : $target", Toast.LENGTH_LONG).show()
            return
        }
        Log.i(TAG, "déverrouillé -> $target")
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        // On quitte complètement : sinon un « Retour » depuis l'app cible retomberait sur la watchface
        // alors que la montre est déverrouillée.
        finishAndRemoveTask()
    }

    /** Plein écran sans barres : la watchface doit ressembler à un cadran, pas à une app. */
    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    companion object {
        private const val TAG = "WatchfaceActivity"

        /**
         * Affiche la watchface devant tout le reste. Le lancement depuis l'arrière-plan passe
         * uniquement par ici : c'est le seul endroit à changer si Android 10+ le bloque (permission
         * d'affichage par-dessus les autres apps, mode kiosque...).
         */
        fun show(context: Context) {
            try {
                context.startActivity(
                    Intent(context, WatchfaceActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                Log.w(TAG, "impossible d'afficher la watchface", e)
            }
        }
    }
}
