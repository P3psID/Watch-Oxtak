package com.oxtak.keyboard

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.inputmethod.EditorInfo

/** Keeps the remote session tied to the active, unlocked input view. */
internal object LoginKeyboardSession {
    private val main = Handler(Looper.getMainLooper())
    private val observers = linkedSetOf<() -> Unit>()
    private var session: LocalKeyboardSession? = null
    private var app: Context? = null
    private var activeEditor: EditorInfo? = null
    private var deadline = 0L
    private val expire = Runnable { stop(R.string.keyboard_expired) }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) stop(R.string.keyboard_expired)
        }
    }

    var pairing: Pair<String, String>? = null
        private set
    var status = R.string.ime_inactive
        private set
    var pendingText: String? = null
        private set

    val running: Boolean get() = session != null && SystemClock.elapsedRealtime() < deadline

    fun start(context: Context, editor: EditorInfo?) {
        stop()
        val field = RemoteField.forEditor(editor) ?: return
        val application = context.applicationContext
        if (!canUseScreen(application)) return
        val address = wifiAddress(application)
        if (address == null) {
            status = R.string.keyboard_no_wifi
            refresh()
            return
        }
        val page = runCatching {
            application.assets.open("remote-keyboard.html").bufferedReader().use { it.readText() }
        }.getOrElse {
            status = R.string.keyboard_failed
            refresh()
            return
        }
        lateinit var active: LocalKeyboardSession
        active = LocalKeyboardSession(
            address = address,
            page = page,
            field = field,
            onReady = { url, code ->
                main.post {
                    if (session === active && running) {
                        pairing = url to code
                        status = R.string.ime_waiting_preview
                        refresh()
                    }
                }
            },
            onText = { text ->
                main.post {
                    if (session === active && running) {
                        pendingText = text
                        status = R.string.ime_ready
                        refresh()
                    }
                }
            },
            onFailure = {
                main.post {
                    if (session === active) stop(R.string.keyboard_failed)
                }
            },
            onDisconnect = { main.post { if (session === active) stop(R.string.keyboard_expired) } },
        )
        application.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        app = application
        activeEditor = editor
        status = R.string.keyboard_starting
        deadline = SystemClock.elapsedRealtime() + SESSION_MILLIS
        session = active
        main.postDelayed(expire, SESSION_MILLIS)
        active.start()
        refresh()
    }

    fun stop(message: Int = R.string.ime_inactive) {
        main.removeCallbacks(expire)
        val closing = session
        session = null
        closing?.close()
        app?.unregisterReceiver(screenOff)
        app = null
        activeEditor = null
        pairing = null
        pendingText = null
        status = message
        refresh()
    }

    fun allows(editor: EditorInfo?): Boolean {
        val context = app ?: return false
        return running && editor === activeEditor && canUseScreen(context)
    }

    private fun canUseScreen(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun observe(observer: () -> Unit) { observers.add(observer) }

    fun forget(observer: () -> Unit) { observers.remove(observer) }

    private fun refresh() = observers.toList().forEach { it() }
}

