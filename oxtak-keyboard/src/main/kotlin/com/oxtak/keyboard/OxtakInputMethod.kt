package com.oxtak.keyboard

import android.content.Context
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

class OxtakInputMethod : InputMethodService() {
    private enum class Mode { CHOICE, REMOTE, MANUAL }

    private lateinit var choices: LinearLayout
    private lateinit var remote: LinearLayout
    private lateinit var manual: ManualWatchKeyboard
    private lateinit var remoteChoice: Button
    private lateinit var manualOnly: TextView
    private lateinit var qr: ImageView
    private lateinit var hint: TextView
    private lateinit var insert: Button
    private var mode = Mode.CHOICE
    private var showing = false
    private var remoteEligible = false
    private var pairingLink: String? = null
    private var displayedQr: Pair<String, Int>? = null
    private var remoteReopenRequested = false
    private val main = Handler(Looper.getMainLooper())
    private val abandonHiddenSession = Runnable { showChoices() }
    private val update: () -> Unit = { refresh() }

    override fun onCreate() {
        super.onCreate()
        LoginKeyboardSession.observe(update)
    }

    override fun onDestroy() {
        LoginKeyboardSession.forget(update)
        showChoices()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        remoteChoice = button(R.string.ime_use_oxtak) {
            if (showing && remoteEligible) {
                mode = Mode.REMOTE
                startRemote()
            }
        }
        manualOnly = caption(R.string.ime_manual_only)
        choices = column().apply {
            addView(remoteChoice, MATCH_PARENT, WRAP_CONTENT)
            addView(button(R.string.ime_type_watch) {
                mode = Mode.MANUAL
                manual.reset(currentInputEditorInfo?.inputType ?: 0)
                refresh()
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(manualOnly, MATCH_PARENT, WRAP_CONTENT)
        }
        remote = buildRemoteView()
        manual = ManualWatchKeyboard(
            context = this,
            type = { value -> if (showing) currentInputConnection?.commitText(value, 1) },
            delete = { if (showing) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) },
            options = ::showChoices,
            hide = { requestHideSelf(0) },
            switch = {
                if (!switchToPreviousInputMethod()) {
                    getSystemService(InputMethodManager::class.java).showInputMethodPicker()
                }
            },
        )
        return column().apply {
            setPadding(dp(4), dp(3), dp(4), dp(3))
            setBackgroundColor(0xff151821.toInt())
            addView(choices, MATCH_PARENT, WRAP_CONTENT)
            addView(remote, MATCH_PARENT, WRAP_CONTENT)
            addView(manual, MATCH_PARENT, WRAP_CONTENT)
            displayedQr = null
            refresh()
        }
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        super.onStartInput(info, restarting)
        remoteEligible = RelayKeyboardSession.supports(RemoteField.forEditor(info))
        if (!restarting || (mode == Mode.REMOTE && !LoginKeyboardSession.resumeUrlEditor(info))) {
            showChoices()
        } else if (mode == Mode.REMOTE && !showing && !remoteReopenRequested) {
            remoteReopenRequested = true
            requestShowSelf(InputMethodManager.SHOW_IMPLICIT)
        }
        refresh()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        main.removeCallbacks(abandonHiddenSession)
        showing = true
        refresh()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        showing = false
        if (!finishingInput && mode == Mode.REMOTE && !remoteReopenRequested &&
            LoginKeyboardSession.canResumeUrlEditor(currentInputEditorInfo)
        ) {
            // Fulguris hides the IME just before restarting input on its address bar.
            // A real dismissal or a failed reopen still ends the session.
            main.postDelayed(abandonHiddenSession, URL_EDITOR_RESTART_GRACE_MILLIS)
        } else {
            showChoices()
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onFinishInput() {
        showing = false
        showChoices()
        super.onFinishInput()
    }

    private fun buildRemoteView(): LinearLayout {
        qr = ImageView(this).apply {
            contentDescription = getString(R.string.keyboard_qr)
            scaleType = ImageView.ScaleType.FIT_CENTER
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refreshQr() }
        }
        hint = caption(R.string.ime_scan_relay).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        insert = button(R.string.ime_insert) {
            val state = LoginKeyboardSession
            if (showing && remoteEligible && mode == Mode.REMOTE) {
                when {
                    !state.running -> startRemote()
                    else -> {
                        val text = state.pendingText ?: return@button
                        if (state.allows(currentInputEditorInfo) &&
                            currentInputConnection?.commitText(text, 1) == true) showChoices()
                    }
                }
            }
        }
        return RemotePanel(qr).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(qr, LinearLayout.LayoutParams(0, 0))
            addView(hint, MATCH_PARENT, WRAP_CONTENT)
            addView(LinearLayout(this@OxtakInputMethod).apply {
                addView(insert, LinearLayout.LayoutParams(0, WRAP_CONTENT, 2f))
                addView(button(android.R.string.cancel, ::showChoices), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }, MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private class RemotePanel(private val qr: ImageView) : LinearLayout(qr.context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val qrParams = qr.layoutParams
            qrParams.width = 0
            qrParams.height = 0
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            if (qr.visibility == GONE) return

            val configuration = resources.configuration
            val availableHeight = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                context.dp(configuration.screenHeightDp)
            } else {
                MeasureSpec.getSize(heightMeasureSpec)
            }
            val usableWidth = measuredWidth - paddingLeft - paddingRight
            val widthLimit = if (configuration.isScreenRound) {
                (usableWidth / kotlin.math.sqrt(2.0)).toInt()
            } else {
                usableWidth
            }
            // Measure the controls first and give the remaining space to the square QR code.
            val size = minOf(widthLimit, availableHeight - measuredHeight).coerceAtLeast(0)
            qrParams.width = size
            qrParams.height = size
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun startRemote() {
        remoteReopenRequested = false
        LoginKeyboardSession.start(this, currentInputEditorInfo)
    }

    private fun showChoices() {
        main.removeCallbacks(abandonHiddenSession)
        val wasRemote = mode == Mode.REMOTE
        mode = Mode.CHOICE
        if (wasRemote) LoginKeyboardSession.stop()
        refresh()
    }

    private fun refresh() {
        if (!::manual.isInitialized) return
        choices.visibility = if (mode == Mode.CHOICE) View.VISIBLE else View.GONE
        remote.visibility = if (mode == Mode.REMOTE) View.VISIBLE else View.GONE
        manual.visibility = if (mode == Mode.MANUAL) View.VISIBLE else View.GONE
        remoteChoice.visibility = if (remoteEligible) View.VISIBLE else View.GONE
        remoteChoice.isEnabled = showing && remoteEligible
        manualOnly.visibility = if (remoteEligible) View.GONE else View.VISIBLE
        if (mode != Mode.REMOTE) {
            pairingLink = null
            refreshQr()
            return
        }

        val state = LoginKeyboardSession
        pairingLink = state.pairing?.let { (url, code) -> "$url#$code" }
        qr.visibility = if (pairingLink == null) View.GONE else View.VISIBLE
        refreshQr()
        hint.setText(if (state.status == R.string.ime_waiting_relay) R.string.ime_scan_relay else state.status)
        insert.setText(if (state.running) R.string.ime_insert else R.string.ime_restart)
        insert.isEnabled = showing && remoteEligible && (!state.running ||
            (state.pendingText != null && state.allows(currentInputEditorInfo)))
    }

    private fun refreshQr() {
        val size = qr.width
        val image = pairingLink?.takeIf { size > 0 }?.let { it to size }
        if (image == displayedQr) return
        displayedQr = image
        qr.setImageBitmap(image?.let { (link, width) -> qrImage(link, width) })
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun caption(label: Int) = TextView(this).apply {
        gravity = Gravity.CENTER
        textSize = 12f
        setTextColor(0xfff5f7ff.toInt())
        setText(label)
    }

    private fun button(label: Int, click: () -> Unit) = Button(this).apply {
        isAllCaps = false
        setText(label)
        setOnClickListener { click() }
    }

    private companion object {
        const val URL_EDITOR_RESTART_GRACE_MILLIS = 700L
    }
}

internal fun Context.dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

