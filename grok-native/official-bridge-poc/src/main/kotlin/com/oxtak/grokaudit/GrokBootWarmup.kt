package com.oxtak.grokaudit

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs

internal class GrokWarmupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!isOrderedBroadcast) return
        val service = ProbeService.connected ?: return
        when (intent.action) {
            "com.oxtak.grokaudit.action.OPEN_OXTAK" -> {
                if (service.openFromWatchface()) resultCode = Activity.RESULT_OK
            }
            "com.oxtak.grokaudit.action.WARM_GROK" -> {
                val snapshot = intent.getByteArrayExtra("watchface_snapshot") ?: return
                val pending = goAsync()
                service.warmGrok(snapshot) { started ->
                    pending.resultCode = if (started) Activity.RESULT_OK else Activity.RESULT_CANCELED
                    pending.finish()
                }
            }
        }
    }
}

/** Starts the existing Grok task under a temporary copy of the active WatchFace. */
internal class GrokBootWarmup(private val service: ProbeService) {
    private val handler = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private var cover: FrameLayout? = null
    private var completion: ((Boolean) -> Unit)? = null
    private var expiresAt = 0L
    private var returningHome = false
    private var launchAccepted = false
    private val startupPrefs by lazy { service.getSharedPreferences("grok_startup", Context.MODE_PRIVATE) }
    private var lastHomeRequest = 0L
    private var homeVisibleAt = 0L
    private val tick = Runnable { checkProgress() }

    fun start(snapshot: ByteArray, finished: (Boolean) -> Unit) {
        val boot = Settings.Global.getInt(service.contentResolver, Settings.Global.BOOT_COUNT, -1)
        if (boot >= 0 && startupPrefs.getInt("accepted_boot", -1) == boot) {
            finished(true)
            return
        }
        val intent = service.packageManager.getLaunchIntentForPackage(GROK)
        if (cover != null || intent == null || foregroundRoot()?.packageName?.toString() != WATCHFACE ||
            service.getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            snapshot.size !in 1..250_000) {
            finished(false)
            return
        }
        val bitmap = BitmapFactory.decodeByteArray(snapshot, 0, snapshot.size)
        if (bitmap == null) {
            finished(false)
            return
        }
        val surface = FrameLayout(service).apply {
            setBackgroundColor(Color.BLACK)
            addView(ImageView(context).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.FIT_XY
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(-1, -1))
        }
        var x = 0f
        var y = 0f
        surface.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { x = event.x; y = event.y }
                MotionEvent.ACTION_UP -> {
                    val left = x - event.x
                    if (left > service.dp(60) && left > abs(event.y - y) * 1.15f) {
                        service.openFromWatchface()
                    }
                }
            }
            true
        }
        try {
            windows.addView(surface, WindowManager.LayoutParams(
                -1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.OPAQUE,
            ))
        } catch (_: RuntimeException) {
            finished(false)
            return
        }
        cover = surface
        completion = finished
        expiresAt = SystemClock.uptimeMillis() + 4300
        handler.postDelayed(tick, 160)
        surface.postOnAnimation {
            surface.postOnAnimation launch@{
                if (cover !== surface) return@launch
                launchAccepted = service.openGrok(intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                if (!launchAccepted) {
                    finish(started = false, keepCover = false)
                } else if (boot >= 0) {
                    startupPrefs.edit().putInt("accepted_boot", boot).apply()
                }
            }
        }
    }

    /** Reuses the opaque window when the user swipes during warmup. */
    fun takeCover(): FrameLayout? = finish(started = true, keepCover = true)

    fun cancel() { finish(started = false, keepCover = false) }

    private fun checkProgress() {
        if (cover == null) return
        val now = SystemClock.uptimeMillis()
        val root = foregroundRoot()
        val app = root?.packageName?.toString()
        if (!returningHome && app == GROK) {
            val nodes = grokNodes(root, includeTranscript = false)
            // Grok Bot is loaded once it shows its bot list or a chat. Which bot to open is chosen
            // later, at the opening from the watch face (see BotPicker).
            if (nodes.grokUpdatePrompt() != null || nodes.grokBlockingDialog() != null ||
                nodes.composer() != null || nodes.showsBotList()) {
                returningHome = true
            }
        }
        if (!returningHome && now >= expiresAt) {
            if (app == WATCHFACE) {
                finish(started = launchAccepted, keepCover = false)
                return
            }
            returningHome = true
        }
        if (returningHome) {
            if (app == WATCHFACE) {
                if (homeVisibleAt > 0) {
                    finish(started = launchAccepted, keepCover = false)
                    return
                }
                homeVisibleAt = now
            } else {
                homeVisibleAt = 0
                if (now - lastHomeRequest >= 500) {
                    lastHomeRequest = now
                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                }
                if (now >= expiresAt + 2300) {
                    // Keep a usable Oxtak screen if Android refuses to return to the launcher.
                    if (!service.openFromWatchface()) finish(started = launchAccepted, keepCover = false)
                    return
                }
            }
        }
        handler.postDelayed(tick, 160)
    }

    private fun foregroundRoot(): android.view.accessibility.AccessibilityNodeInfo? {
        val applications = service.windows
        val application = applications.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
        } ?: applications.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        return application?.root
    }

    private fun finish(started: Boolean, keepCover: Boolean): FrameLayout? {
        val surface = cover ?: return null
        cover = null
        handler.removeCallbacks(tick)
        surface.setOnTouchListener(null)
        if (!keepCover) windows.removeView(surface)
        val callback = completion
        completion = null
        returningHome = false
        launchAccepted = false
        lastHomeRequest = 0
        homeVisibleAt = 0
        callback?.invoke(started)
        return surface.takeIf { keepCover }
    }

    companion object {
        private const val WATCHFACE = "com.watchai.watchface"
    }
}
