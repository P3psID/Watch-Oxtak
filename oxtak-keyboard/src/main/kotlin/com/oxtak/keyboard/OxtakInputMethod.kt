package com.oxtak.keyboard

import android.content.Context
import android.inputmethodservice.InputMethodService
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
    private lateinit var pairingDetails: TextView
    private lateinit var hint: TextView
    private lateinit var insert: Button
    private var mode = Mode.CHOICE
    private var showing = false
    private var remoteEligible = false
    private var displayedQr: String? = null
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
        remoteEligible = RemoteField.forEditor(info) != null
        if (!restarting || mode == Mode.REMOTE) showChoices()
        refresh()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        showing = true
        refresh()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        showing = false
        showChoices()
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
        }
        pairingDetails = caption(R.string.ime_scan_code)
        hint = caption(R.string.ime_waiting).apply {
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
        return column().apply {
            addView(LinearLayout(this@OxtakInputMethod).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(qr, LinearLayout.LayoutParams(dp(106), dp(106)))
                addView(column().apply {
                    addView(pairingDetails, MATCH_PARENT, WRAP_CONTENT)
                    addView(hint, MATCH_PARENT, WRAP_CONTENT)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }, MATCH_PARENT, WRAP_CONTENT)
            addView(LinearLayout(this@OxtakInputMethod).apply {
                addView(insert, LinearLayout.LayoutParams(0, WRAP_CONTENT, 2f))
                addView(button(android.R.string.cancel, ::showChoices), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            }, MATCH_PARENT, WRAP_CONTENT)
        }
    }

    private fun startRemote() {
        LoginKeyboardSession.start(this, currentInputEditorInfo)
    }

    private fun showChoices() {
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
        remoteChoice.isEnabled = showing && remoteEligible
        manualOnly.visibility = if (remoteEligible) View.GONE else View.VISIBLE
        if (mode != Mode.REMOTE) {
            if (displayedQr != null) {
                displayedQr = null
                qr.setImageDrawable(null)
            }
            return
        }

        val state = LoginKeyboardSession
        val local = state.pairing
        val link = local?.let { (url, code) -> "$url#$code" }
        if (displayedQr != link) {
            displayedQr = link
            qr.setImageBitmap(link?.let(::qrImage))
            pairingDetails.text = local?.let { (url, code) -> getString(R.string.keyboard_address, url, code) }
        }
        qr.visibility = if (link == null) View.GONE else View.VISIBLE
        pairingDetails.visibility = qr.visibility
        hint.setText(state.status)
        insert.setText(if (state.running) R.string.ime_insert else R.string.ime_restart)
        insert.isEnabled = showing && remoteEligible && (!state.running ||
            (state.pendingText != null && state.allows(currentInputEditorInfo)))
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
}

internal fun Context.dp(value: Int): Int = (resources.displayMetrics.density * value).roundToInt()

