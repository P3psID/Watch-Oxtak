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
    private var session: RelayKeyboardSession? = null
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
        if (!canUseScreen(application) || !RelayKeyboardSession.supports(field)) return

        lateinit var active: RelayKeyboardSession
        val onReady: (String, String) -> Unit = { url, code ->
            main.post {
                if (session === active && running) {
                    pairing = url to code
                    status = R.string.ime_waiting_relay
                    refresh()
                }
            }
        }
        val onText: (String) -> Unit = { text ->
            main.post {
                if (session === active && running) {
                    pendingText = text
                    status = R.string.ime_ready
                    refresh()
                }
            }
        }
        val onFailure: () -> Unit = {
            main.post {
                if (session === active) {
                    stop(R.string.keyboard_relay_failed)
                }
            }
        }
        val onDisconnect: () -> Unit = {
            main.post { if (session === active) stop(R.string.keyboard_expired) }
        }

        active = RelayKeyboardSession(field, onReady, onText, onFailure, onDisconnect)
        val lifetime = RelayKeyboardSession.LIFETIME_MILLIS
        application.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        app = application
        activeEditor = editor
        status = R.string.keyboard_relay_starting
        deadline = SystemClock.elapsedRealtime() + lifetime
        session = active
        main.postDelayed(expire, lifetime)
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

    fun canResumeUrlEditor(editor: EditorInfo?): Boolean =
        editor != null && editor.fieldId > 0 && !editor.packageName.isNullOrBlank() &&
            RemoteField.forEditor(editor) == RemoteField.WEB_ADDRESS && allows(editor)

    fun resumeUrlEditor(editor: EditorInfo?): Boolean {
        val previous = activeEditor ?: return false
        if (editor == null || !canResumeUrlEditor(previous) ||
            editor.packageName != previous.packageName || editor.fieldId != previous.fieldId ||
            editor.inputType != previous.inputType || editor.imeOptions != previous.imeOptions
        ) return false

        activeEditor = editor
        return true
    }

    private fun canUseScreen(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun observe(observer: () -> Unit) { observers.add(observer) }

    fun forget(observer: () -> Unit) { observers.remove(observer) }

    private fun refresh() = observers.toList().forEach { it() }
}

