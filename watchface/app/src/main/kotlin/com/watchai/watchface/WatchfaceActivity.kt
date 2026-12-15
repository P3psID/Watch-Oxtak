package com.watchai.watchface

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import android.graphics.Outline
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView

/**
 * L'état 2 de la montre : la watchface, affichée PAR-DESSUS l'écran de verrouillage.
 *
 * - Elle se déclare « à montrer même quand l'appareil est verrouillé » (manifeste + [setShowWhenLocked]) :
 *   c'est ce qu'utilisent les réveils et les écrans d'appel.
 * - Un glissement vers le haut demande au système de déverrouiller : sans code,
 *   c'est immédiat ; avec un code ou la biométrie, Android affiche son propre écran de saisie.
 * - Une fois déverrouillé, on ouvre le lanceur Android et son tiroir d'applications si disponible.
 *
 * C'est [WakeService] qui remet cette activité devant à chaque extinction de l'écran.
 */
open class WatchfaceActivity : Activity() {

    protected open val isHomeScreen: Boolean = false

    private lateinit var face: WatchfaceView
    private lateinit var updates: FaceUpdates

    private var previewPalette: FacePalette? = null

    private lateinit var carousel: FrameLayout
    private lateinit var previousFace: WatchfaceView
    private lateinit var nextFace: WatchfaceView
    private lateinit var selectionHint: TextView

    private var animating = false

    private val cardScale = 0.72f
    private val transitionDuration = 220L
    private val easing = DecelerateInterpolator()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        window.setBackgroundDrawable(ColorDrawable(Color.BLACK))

        face = WatchfaceView(this) {
            val state = readFaceState()
            state.copy(palette = previewPalette ?: state.palette)
        }

        previousFace = WatchfaceView(this) {
            val state = readFaceState()
            state.copy(palette = adjacentPalette(previewPalette ?: state.palette, -1))
        }

        nextFace = WatchfaceView(this) {
            val state = readFaceState()
            state.copy(palette = adjacentPalette(previewPalette ?: state.palette, 1))
        }

        updates = FaceUpdates(this) { redrawCards() }

        val density = resources.displayMetrics.density
        val minDistance = 60 * density   // il faut glisser d'au moins 60 dp vers le haut
        val minVelocity = 150 * density  // et pas trop lentement
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (previewPalette != null || animating) return false
                if (e1 == null) return false
                val up = e1.y - e2.y
                val mostlyVertical = abs(up) > abs(e1.x - e2.x)
                if (up > minDistance && -velocityY > minVelocity && mostlyVertical) {
                    unlock()
                    return true
                }
                return false
            }

            override fun onLongPress(e: MotionEvent) {
                if (previewPalette != null || animating) return
                openCarousel()
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val selected = previewPalette ?: return false
                if (animating) return true

                FaceSettings.setPalette(this@WatchfaceActivity, selected)
                closeCarousel()
                return true
            }
        })

        val corners = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 22 * density)
            }
        }
        for (card in listOf(previousFace, face, nextFace)) {
            card.outlineProvider = corners
        }
        for (card in listOf(previousFace, nextFace)) {
            card.scaleX = cardScale
            card.scaleY = cardScale
            card.clipToOutline = true
            card.visibility = View.INVISIBLE
        }
        carousel = FrameLayout(this).apply {
            addView(previousFace, MATCH_PARENT, MATCH_PARENT)
            addView(nextFace, MATCH_PARENT, MATCH_PARENT)
            addView(face, MATCH_PARENT, MATCH_PARENT)
        }
        selectionHint = TextView(this).apply {
            text = "← Swipe to browse →\nTap to select"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            visibility = View.INVISIBLE
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(28, 28, 28))
            addView(carousel, MATCH_PARENT, MATCH_PARENT)
            addView(
                selectionHint,
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
                    bottomMargin = (8 * density).toInt()
                },
            )
        }

        var startX = 0f
        var startY = 0f
        var dragging = false

        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (previewPalette != null && !animating) {
                        val dx = event.x - startX
                        val dy = event.y - startY
                        if (dragging || (abs(dx) > 8 * density && abs(dx) > abs(dy))) {
                            dragging = true
                            val spacing = cardSpacing()
                            carousel.translationX = dx.coerceIn(-spacing, spacing)
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - startX
                    val dy = event.y - startY
                    if (previewPalette != null && !animating &&
                        (dragging || (abs(dx) > 40 * density && abs(dx) > abs(dy)))
                    ) {
                        val direction = when {
                            abs(dx) <= 40 * density -> 0
                            dx < 0f -> 1
                            else -> -1
                        }
                        settleCarousel(direction)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging && previewPalette != null && !animating) {
                        settleCarousel(0)
                    }
                }
            }
            gestures.onTouchEvent(event)
            true
        }
        setContentView(root)
    }

    private fun readFaceState(): WatchfaceState {
        val state = SystemState.read(this)
        if (isHomeScreen) return state
        val time = intent.getLongExtra(EXTRA_PHOTO_TIME, state.timeMillis)
        return if (time == state.timeMillis) state else state.copy(timeMillis = time)
    }

    private fun adjacentPalette(current: FacePalette, offset: Int): FacePalette {
        val palettes = FacePalette.entries
        val index = Math.floorMod(current.ordinal + offset, palettes.size)
        return palettes[index]
    }

    private fun cardSpacing(): Float = carousel.width * 0.80f

    private fun redrawCards() {
        face.invalidate()
        previousFace.invalidate()
        nextFace.invalidate()
    }

    private fun openCarousel() {
        previewPalette = FaceSettings.palette(this)
        previousFace.translationX = -cardSpacing()
        nextFace.translationX = cardSpacing()
        previousFace.visibility = View.VISIBLE
        nextFace.visibility = View.VISIBLE
        selectionHint.visibility = View.VISIBLE
        face.clipToOutline = true
        redrawCards()

        animating = true
        face.animate()
            .scaleX(cardScale)
            .scaleY(cardScale)
            .setDuration(transitionDuration)
            .setInterpolator(easing)
            .withEndAction { animating = false }
            .start()
    }

    private fun settleCarousel(direction: Int) {
        val current = previewPalette ?: return
        animating = true

        carousel.animate()
            .translationX(-direction * cardSpacing())
            .setDuration(transitionDuration)
            .setInterpolator(easing)
            .withEndAction {
                previewPalette = adjacentPalette(current, direction)
                carousel.translationX = 0f
                redrawCards()
                animating = false
            }
            .start()
    }

    private fun closeCarousel() {
        animating = true
        previousFace.visibility = View.INVISIBLE
        nextFace.visibility = View.INVISIBLE
        selectionHint.visibility = View.INVISIBLE

        face.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(transitionDuration)
            .setInterpolator(easing)
            .withEndAction {
                face.clipToOutline = false
                previewPalette = null
                face.invalidate()
                animating = false
            }
            .start()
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

    // L'activité singleTask peut recevoir un lancement de l'aperçu ou du service de réveil.
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) setIntent(intent)
        redrawCards()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Demande au système de déverrouiller, puis ouvre le lanceur Android. */
    private fun unlock() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard != null && keyguard.isKeyguardLocked) {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    openAndroidLauncher()
                }

                override fun onDismissCancelled() {
                    Log.i(TAG, "déverrouillage annulé : on reste sur la watchface")
                }

                override fun onDismissError() {
                    Log.w(TAG, "le système a refusé de déverrouiller")
                }
            })
        } else {
            openAndroidLauncher()
        }
    }

    private fun openAndroidLauncher() {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launcher = packageManager.queryIntentActivities(home, PackageManager.MATCH_SYSTEM_ONLY)
            .firstOrNull { it.activityInfo.exported && it.activityInfo.packageName != packageName }
            ?.activityInfo
        if (launcher == null) {
            Toast.makeText(this, R.string.launcher_unavailable, Toast.LENGTH_SHORT).show()
            return
        }

        val allApps = Intent(ACTION_ALL_APPS).setPackage(launcher.packageName)
        // Le lanceur de la Joystar traite cette action dans son activité HOME.
        val drawer = packageManager.queryIntentActivities(allApps, PackageManager.MATCH_SYSTEM_ONLY)
            .firstOrNull { it.activityInfo.exported }
            ?.activityInfo
            ?: launcher
        val openedDrawer = startLauncherActivity(allApps.setClassName(drawer.packageName, drawer.name))
        if (!openedDrawer && !startLauncherActivity(home.setClassName(launcher.packageName, launcher.name))) {
            Toast.makeText(this, R.string.launcher_unavailable, Toast.LENGTH_SHORT).show()
            return
        }

        if (!isHomeScreen) finishAndRemoveTask()
    }

    private fun startLauncherActivity(intent: Intent): Boolean {
        return try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Activité du lanceur introuvable", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "Activité du lanceur inaccessible", e)
            false
        }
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
        private const val ACTION_ALL_APPS = "android.intent.action.ALL_APPS"
        private const val EXTRA_PHOTO_TIME = "photo_time"

        /**
         * Affiche la watchface devant tout le reste. Le lancement depuis l'arrière-plan passe
         * uniquement par ici : c'est le seul endroit à changer si Android 10+ le bloque (permission
         * d'affichage par-dessus les autres apps, mode kiosque...).
         */
        fun show(context: Context, photoTime: Long? = null) {
            try {
                val launch = Intent(context, WatchfaceActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                photoTime?.let { launch.putExtra(EXTRA_PHOTO_TIME, it) }
                context.startActivity(launch)
            } catch (e: Exception) {
                Log.w(TAG, "impossible d'afficher la watchface", e)
            }
        }
    }
}
