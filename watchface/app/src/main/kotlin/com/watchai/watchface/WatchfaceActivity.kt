package com.watchai.watchface

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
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
import com.watchai.watchface.onboarding.OnboardingActivity
import java.io.ByteArrayOutputStream

/**
 * L'état 2 de la montre : la watchface, affichée PAR-DESSUS l'écran de verrouillage.
 *
 * - Elle se déclare « à montrer même quand l'appareil est verrouillé » (manifeste + [setShowWhenLocked]) :
 *   c'est ce qu'utilisent les réveils et les écrans d'appel.
 * - Glissement vers la gauche : Oxtak. Vers la droite : proposer de relancer l'onboarding.
 *   Vers le haut : rien, volontairement (le bureau Android ne doit plus être accessible).
 * - Avant d'ouvrir quoi que ce soit, on demande au système de déverrouiller : sans code, c'est
 *   immédiat ; avec un code ou la biométrie, Android affiche son propre écran de saisie.
 * - Appui long : carrousel des palettes de couleurs.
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
    private var openingOxtak = false
    private var warmupAttempts = 0
    private val warmup = Runnable { warmGrokAfterBoot() }
    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            scheduleWarmup()
        }
    }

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

        updates = FaceUpdates(this) {
            refreshSystemState()
            redrawCards()
        }

        val density = resources.displayMetrics.density
        val minDistance = 60 * density   // il faut glisser d'au moins 60 dp vers la gauche ou la droite
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onLongPress(e: MotionEvent) {
                if (previewPalette != null || animating) return
                openCarousel()
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val selected = previewPalette ?: return false
                if (animating) return true

                FaceSettings.setPalette(this@WatchfaceActivity, selected)
                refreshSystemState()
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
                    // Glissement parti du bord haut : le panneau d'Android, en un seul geste comme ailleurs.
                    // En plein écran, Android se contenterait d'afficher la barre d'état au premier geste.
                    val fromTopEdge = previewPalette == null && !animating && startY < TOP_EDGE_DP * density
                    val pulledDown = event.y - startY > 40 * density && event.y - startY > abs(event.x - startX)
                    if (fromTopEdge && pulledDown) {
                        startY = Float.MAX_VALUE // une seule ouverture par geste
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        gestures.onTouchEvent(cancel)
                        cancel.recycle()
                        openSystemPanel()
                        return@setOnTouchListener true
                    }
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
                    val horizontal = previewPalette == null && !animating &&
                        abs(dx) > minDistance && abs(dx) > abs(dy) * 1.15f
                    if (horizontal) {
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        gestures.onTouchEvent(cancel)
                        cancel.recycle()
                        // Vers la gauche : Oxtak. Vers la droite : relancer l'onboarding (avec confirmation).
                        unlock(if (dx < 0f) ::openOxtak else ::askOnboardingReset)
                        return@setOnTouchListener true
                    }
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

    private var systemState: WatchfaceState? = null

    /**
     * Relit batterie, Wi-Fi, fuseau et palette. Appelé quand Android signale un changement ou quand le
     * cadran réapparaît, JAMAIS pendant un dessin : chaque lecture interroge d'autres programmes d'Android.
     * Mesuré sur la montre : à la fin de chaque glissement du carrousel, les trois cartes se redessinaient en
     * 22 à 33 ms (au lieu de moins de 16), parce que chacune refaisait ces lectures. D'où les saccades.
     */
    private fun refreshSystemState() {
        systemState = SystemState.read(this)
    }

    private fun readFaceState(): WatchfaceState {
        val cached = systemState ?: SystemState.read(this).also { systemState = it }
        val state = cached.copy(timeMillis = System.currentTimeMillis()) // l'heure, elle, est lue à chaque dessin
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
        refreshSystemState() // batterie, Wi-Fi, palette ont pu changer pendant que le cadran était caché
        face.invalidate() // l'heure a pu changer pendant que l'écran était éteint
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    override fun onPause() {
        face.removeCallbacks(warmup)
        updates.stop()
        super.onPause()
    }

    override fun onStop() {
        unregisterReceiver(unlocked)
        super.onStop()
    }

    // L'activité singleTask peut recevoir un lancement de l'aperçu ou du service de réveil.
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) setIntent(intent)
        redrawCards()
    }

    /**
     * « Retour » (2e bouton ou geste) : referme le carrousel sans changer de couleur. Sur l'écran d'accueil,
     * ne fait rien : sinon Android met le cadran en arrière-plan et montre l'appli d'en dessous (Grok Bot).
     */
    @Deprecated("Suffisant ici : pas de navigation prédictive sur la montre.")
    override fun onBackPressed() {
        if (previewPalette != null) {
            if (!animating) closeCarousel()
            return
        }
        if (isHomeScreen) return
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
            scheduleWarmup()
        }
    }

    private fun scheduleWarmup() {
        if (warmupAttempts >= 12 || warmupPending) return
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        if (!isHomeScreen &&
            packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName != packageName
        ) return
        face.removeCallbacks(warmup)
        face.postDelayed(warmup, if (warmupAttempts == 0) 650 else 1400)
    }

    private fun warmGrokAfterBoot() {
        if (warmupPending || !hasWindowFocus() || isFinishing || face.width == 0 || face.height == 0 ||
            previewPalette != null || animating) return
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true) return
        val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        val prefs = getSharedPreferences("grok_startup", MODE_PRIVATE)
        if (boot < 0 || prefs.getInt("warmed_boot", -1) == boot) return
        if (packageManager.getLaunchIntentForPackage(OXTAK) == null) return

        val snapshot = Bitmap.createBitmap(face.width, face.height, Bitmap.Config.ARGB_8888)
        val bytes = try {
            face.draw(Canvas(snapshot))
            ByteArrayOutputStream().use {
                snapshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                it.toByteArray()
            }
        } finally {
            snapshot.recycle()
        }
        warmupAttempts++
        warmupPending = true
        val request = Intent(GROK_WARMUP).setClassName(OXTAK, "$OXTAK.GrokWarmupReceiver")
            .putExtra("watchface_snapshot", bytes)
        sendOrderedBroadcast(request, null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                warmupPending = false
                if (resultCode == RESULT_OK) prefs.edit().putInt("warmed_boot", boot).apply()
                else if (hasWindowFocus()) scheduleWarmup()
            }
        }, null, RESULT_CANCELED, null, null)
    }

    /** Demande au système de déverrouiller, puis ouvre la destination du geste. */
    private fun unlock(destination: () -> Unit) {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard != null && keyguard.isKeyguardLocked) {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    destination()
                }

                override fun onDismissCancelled() {
                    Log.i(TAG, "déverrouillage annulé : on reste sur la watchface")
                }

                override fun onDismissError() {
                    Log.w(TAG, "le système a refusé de déverrouiller")
                }
            })
        } else {
            destination()
        }
    }

    private fun openOxtak() {
        if (openingOxtak) return
        openingOxtak = true
        val request = Intent(OPEN_OXTAK).setClassName(OXTAK, "$OXTAK.GrokWarmupReceiver")
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        sendOrderedBroadcast(request, null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                openingOxtak = false
                if (isFinishing || isDestroyed) return
                if (resultCode == RESULT_OK) {
                    if (!isHomeScreen) finishAndRemoveTask()
                } else if (hasWindowFocus()) {
                    openOxtakActivity()
                }
            }
        }, null, RESULT_CANCELED, null, null)
    }

    private fun openOxtakActivity() {
        val launch = packageManager.getLaunchIntentForPackage(OXTAK)
            ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            ?.putExtra("com.oxtak.grokaudit.extra.OPEN_FROM_WATCHFACE", true)
        if (launch == null || !startOtherApp(launch)) {
            Toast.makeText(this, R.string.oxtak_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        if (!isHomeScreen) finishAndRemoveTask()
    }

    /** Ouvre le panneau d'Android (notifications et réglages rapides). Méthode cachée : autorisée par sysconfig. */
    private fun openSystemPanel() {
        try {
            val statusBar = getSystemService("statusbar") ?: return
            statusBar.javaClass.getMethod("expandNotificationsPanel").invoke(statusBar)
        } catch (e: Exception) {
            Log.w(TAG, "impossible d'ouvrir le panneau d'Android", e)
        }
    }

    /** Glissement vers la droite : confirmation d'abord, pour qu'un geste accidentel ne relance rien. */
    private fun askOnboardingReset() {
        AlertDialog.Builder(this)
            .setTitle(R.string.reset_onboarding_title)
            .setMessage(R.string.reset_onboarding_message)
            .setPositiveButton(R.string.reset_onboarding_confirm) { _, _ -> OnboardingActivity.restart(this) }
            .setNegativeButton(R.string.reset_onboarding_cancel, null)
            .setOnDismissListener { hideSystemBars() }
            .show()
    }

    private fun startOtherApp(intent: Intent): Boolean {
        return try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Activité introuvable", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "Activité inaccessible", e)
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
        private const val OXTAK = "com.oxtak.grokaudit"
        private const val GROK_WARMUP = "com.oxtak.grokaudit.action.WARM_GROK"
        private const val OPEN_OXTAK = "com.oxtak.grokaudit.action.OPEN_OXTAK"
        private var warmupPending = false
        private const val EXTRA_PHOTO_TIME = "photo_time"
        /** Hauteur de la bande, en haut de l'écran, d'où un glissement ouvre le panneau d'Android. */
        private const val TOP_EDGE_DP = 28

        /**
         * Affiche la watchface devant tout le reste. Le lancement depuis l'arrière-plan passe
         * uniquement par ici : c'est le seul endroit à changer si Android 10+ le bloque (permission
         * d'affichage par-dessus les autres apps, mode kiosque...).
         */
        fun show(context: Context, photoTime: Long? = null, asHome: Boolean = false) {
            try {
                val launch = if (asHome) {
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setClass(context, WatchfaceHomeActivity::class.java)
                } else {
                    Intent(context, WatchfaceActivity::class.java)
                }
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                photoTime?.let { launch.putExtra(EXTRA_PHOTO_TIME, it) }
                context.startActivity(launch)
            } catch (e: Exception) {
                Log.w(TAG, "impossible d'afficher la watchface", e)
            }
        }
    }
}
