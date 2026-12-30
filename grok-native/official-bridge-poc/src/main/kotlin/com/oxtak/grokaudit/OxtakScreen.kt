package com.oxtak.grokaudit

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView

private const val STATUS_TEXT_SIZE_SP = 18f

internal class OxtakScreen(
    context: Context,
    private val state: Conversation,
    private val actions: ScreenActions,
) : FrameLayout(context) {
    private val body = column()
    private val homeMark = BotPicture(context, state.botAvatar)
    private val homeLogo = FrameLayout(context).apply {
        addView(homeMark, LayoutParams(d(110), d(110), Gravity.CENTER))
    }
    private val clock = Chronometer(context).apply {
        textSize = 22f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(ink)
        includeFontPadding = false
        gravity = Gravity.CENTER
    }
    private val callState = context.text("", 16f, blue).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
    }
    private val callWave = Waveform(context)
    private val callStage = FrameLayout(context)
    private val composer = FrameLayout(context)
    private val wave = Waveform(context)
    private val listening = context.text("", STATUS_TEXT_SIZE_SP, blue).apply {
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
    }
    private val captureIndicator = column().apply {
        addView(wave, lp(MATCH_PARENT, d(28)))
        addView(listening, lp(MATCH_PARENT, WRAP_CONTENT))
    }
    private val dictate = icon(Glyph.MIC, "Dictate", surface, glyphSize = 35, click = actions::dictate)
    private val call = icon(Glyph.CALL, "Call Grok Bot", blueFill, glyphSize = 34) { perform(GrokAction.VOICE) }
    private val cancel = icon(Glyph.CLOSE, "Cancel", surface, glyphSize = 31) {
        if (state.dictating) actions.cancelDictation() else actions.discardDraft()
    }
    private val draftText = context.text("", 16f).apply {
        setPadding(0, d(2), 0, 0)
    }
    private val draftArea = ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(draftText, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    private val transcript = BubbleList(context, state.botAvatar)
    private val note = context.text("", STATUS_TEXT_SIZE_SP, dim)
    private val recordingChoices = row().apply {
        listOf("Resume" to false, "Discard" to true).forEach { (label, discard) ->
            addView(context.text(label, 13f, if (discard) ink else blue).apply {
                gravity = Gravity.CENTER
                isFocusable = true
                setOnClickListener { actions.resolveSavedRecording(discard) }
            }, LinearLayout.LayoutParams(0, d(40), 1f))
        }
    }
    private val controls = row().apply { gravity = Gravity.CENTER }
    private val mic = icon(Glyph.MIC, "Microphone", surface, glyphSize = 38) { perform(GrokAction.MUTE) }
    private val speaker = icon(Glyph.SPEAKER, "Speaker", surface, glyphSize = 38) { perform(GrokAction.SPEAKER) }
    private val endCall = icon(Glyph.PHONE, "End call", 0xffed202b.toInt(), glyphSize = 44) { perform(GrokAction.END_CALL) }
    private val send = icon(Glyph.SEND, "Send", blueFill, glyphSize = 31) { perform(GrokAction.SEND) }
    private val confirm = icon(Glyph.CHECK, "Keep transcription", blueFill, glyphSize = 31) { actions.acceptDictation() }
    private val busy = context.text("•••", 17f, dim).apply {
        contentDescription = "Grok is preparing a reply"
        setPadding(d(25), d(2), 0, d(5))
    }
    private val accountToggle = icon(Glyph.PANEL, "Open account panel", surface, glyphSize = 24, click = ::toggleAccountPanel)
    private val accountScrim = View(context).apply {
        setBackgroundColor(0x99000000.toInt())
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setOnClickListener { toggleAccountPanel() }
        visibility = GONE
    }
    private val accountPanel = LeftPanel(context, ::toggleAccountPanel).apply { visibility = GONE }
    private val logout = icon(Glyph.EXIT, "Log out", surface, glyphSize = 30, click = ::showLogoutConfirmation)
    private var logoutConfirmation: LogoutConfirmation? = null
    val showingLogoutConfirmation: Boolean get() = logoutConfirmation != null
    private val refresh: () -> Unit = { render() }
    private var composerLayout: Pair<Boolean, Boolean>? = null
    private var clockBase: Long? = null
    private var renderedVoice: VoiceSession? = null

    init {
        isFocusableInTouchMode = true
        setBackgroundColor(Color.BLACK)
        addView(body, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // No logo above the conversation: the messages use the whole screen.
        val callContent = column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(FrameLayout(context).apply {
                addView(CallHalo(context), LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(BotPicture(context, state.botAvatar), LayoutParams(d(80), d(80), Gravity.CENTER))
            }, lp(d(176), d(176)).apply { topMargin = d(5) })
            addView(clock, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = -d(23) })
            addView(callState, lp(MATCH_PARENT, WRAP_CONTENT))
            addView(callWave, LinearLayout.LayoutParams(d(229), 0, 1f).apply {
                topMargin = d(9)
                bottomMargin = d(8)
            })
        }
        callStage.addView(callContent, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        body.addView(callStage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        body.addView(homeLogo, lp(MATCH_PARENT, d(225)))
        body.addView(transcript, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        body.addView(busy, lp(MATCH_PARENT, WRAP_CONTENT))
        body.addView(note, lp(MATCH_PARENT, WRAP_CONTENT, 22).apply { rightMargin = d(22); bottomMargin = d(6) })
        body.addView(recordingChoices, lp(MATCH_PARENT, WRAP_CONTENT))
        buildComposer()
        body.addView(composer, lp(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = d(9) })
        listOf(mic to 74, endCall to 81, speaker to 74).forEach { (button, diameter) ->
            controls.addView(FrameLayout(context).apply {
                addView(button, LayoutParams(d(diameter), d(diameter), Gravity.CENTER))
            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        body.addView(controls, lp(MATCH_PARENT, d(85)).apply { bottomMargin = d(25) })
        addView(accountToggle, LayoutParams(d(48), d(48), Gravity.TOP or Gravity.START).apply {
            topMargin = d(12)
            marginStart = d(12)
        })
        addView(logout, LayoutParams(d(48), d(48), Gravity.TOP or Gravity.END).apply {
            topMargin = d(12)
            marginEnd = d(12)
        })
        addView(accountScrim, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(accountPanel, LayoutParams(d(273), MATCH_PARENT, Gravity.START))

        render()
    }

    private fun buildComposer() {
        composer.addView(draftArea)
        listOf(dictate, call, cancel, send, confirm).forEach { composer.addView(it) }
        composer.addView(captureIndicator)
    }

    private fun renderComposer(inChat: Boolean) {
        val expanded = state.dictating || state.draft.isNotEmpty()
        val layout = inChat to expanded
        if (layout != composerLayout) {
            composerLayout = layout
            // Dictating from the home screen: a small logo, and the text box takes all the remaining
            // height so the transcribed prompt is easy to read. The buttons keep their size.
            // Dictating in a conversation: the text box takes two thirds of the height, the last
            // messages stay visible in the remaining third.
            val dictationScreen = expanded && !inChat
            val chatDictation = expanded && inChat
            homeLogo.layoutParams = (homeLogo.layoutParams as LinearLayout.LayoutParams).apply {
                height = d(if (dictationScreen) 72 else 225)
            }
            homeLogo.setPadding(0, d(if (dictationScreen) 8 else 30), 0, 0)
            val mark = if (dictationScreen) 56 else 110
            homeMark.layoutParams = LayoutParams(d(mark), d(mark), Gravity.CENTER)
            composer.background = context.shape(Color.BLACK, if (expanded) 27 else 39, 0xffc7c7c7.toInt(), borderWidth = 2)
            composer.layoutParams = (composer.layoutParams as LinearLayout.LayoutParams).apply {
                height = if (dictationScreen || chatDictation) 0 else d(78)
                weight = when {
                    dictationScreen -> 1f // all the room under the small logo
                    chatDictation -> 2f   // against the conversation's 1f
                    else -> 0f
                }
                leftMargin = d(if (expanded) 21 else 11)
                rightMargin = leftMargin
                bottomMargin = d(if (inChat) 29 else 12)
            }
            draftText.textSize = if (expanded) 18f else 23f
            draftText.gravity = if (expanded) Gravity.TOP or Gravity.START else Gravity.CENTER
            draftArea.layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
                leftMargin = d(if (expanded) 17 else 74)
                rightMargin = leftMargin
                topMargin = d(if (expanded) 11 else 2)
                bottomMargin = d(if (expanded) 70 else 2)
            }
            dictate.layoutParams = composerButton(Gravity.START, 59, 10, bottom = false)
            call.layoutParams = composerButton(Gravity.END, 59, 10, bottom = false)
            cancel.layoutParams = composerButton(Gravity.START, 52, 8)
            send.layoutParams = composerButton(Gravity.END, 52, 8)
            confirm.layoutParams = composerButton(Gravity.END, 52, 8)
            // Wave + "Listening…": as tall as its content. A fixed 52 dp cut the bottom of the 18 sp text.
            captureIndicator.layoutParams = LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
                leftMargin = d(64)
                rightMargin = d(64)
                bottomMargin = d(12)
            }
        }
        val placeholder = !state.dictating && state.draft.isEmpty()
        val text = when {
            state.dictating -> state.draft + "\u258f"
            state.draft.isNotEmpty() -> state.draft
            else -> "Ask"
        }
        // The "Ask" placeholder at 40 % opacity; dictated text stays fully visible.
        draftText.alpha = if (placeholder) 0.4f else 1f
        if (draftText.text.toString() != text) {
            draftText.text = if (state.dictating) {
                android.text.SpannableString(text).apply {
                    setSpan(android.text.style.ForegroundColorSpan(blue), length - 1, length,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            } else {
                text
            }
        }
        dictate.visibility = if (expanded) GONE else VISIBLE
        call.visibility = if (expanded) GONE else VISIBLE
        cancel.visibility = if (expanded) VISIBLE else GONE
        cancel.contentDescription = if (state.dictating) "Cancel dictation" else "Clear draft"
        send.visibility = if (expanded && !state.dictating) VISIBLE else GONE
        confirm.visibility = if (state.dictating) VISIBLE else GONE
        captureIndicator.visibility = if (state.dictating) VISIBLE else GONE
        val caption = when {
            state.finalizingDictation -> "Transcribing…"
            state.dictationListening -> "Listening…"
            else -> "Starting…"
        }
        if (listening.text != caption) listening.text = caption
        wave.setRestingLevel(if (state.dictationListening) .55f else 0f)
        setAvailable(dictate, !state.accountLoading)
        setAvailable(call, !state.accountLoading)
        setAvailable(cancel, !state.sending)
        setAvailable(send, !state.sending && state.draft.isNotBlank() && !state.accountLoading)
        setAvailable(confirm, !state.finalizingDictation)
    }

    private fun composerButton(side: Int, diameter: Int, margin: Int, bottom: Boolean = true) =
        LayoutParams(d(diameter), d(diameter), side or if (bottom) Gravity.BOTTOM else Gravity.CENTER_VERTICAL).apply {
            if (side == Gravity.START) marginStart = d(margin) else marginEnd = d(margin)
            if (bottom) bottomMargin = d(12)
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        state.observe(refresh)
        render()
    }

    override fun onDetachedFromWindow() {
        state.forget(refresh)
        clock.stop()
        clockBase = null
        super.onDetachedFromWindow()
    }

    private fun render() {
        val voice = state.voice
        val voiceMode = voice != null
        val inChat = state.messages.isNotEmpty() && !state.showHome
        val panelOpen = accountPanel.visibility == VISIBLE
        body.visibility = if (showingLogoutConfirmation) INVISIBLE else VISIBLE
        body.importantForAccessibility = if (panelOpen) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        val homeActionsVisible = !panelOpen && !showingLogoutConfirmation && !voiceMode && !inChat &&
            !state.dictating && !state.sending && !state.savedRecordingPrompt && state.draft.isEmpty()
        accountToggle.visibility = if (homeActionsVisible) VISIBLE else GONE
        logout.visibility = accountToggle.visibility
        setAvailable(logout, !state.accountLoading)
        if (panelOpen) accountPanel.bind(state.accountInfo, state.accountLoading)
        callStage.visibility = if (voiceMode) VISIBLE else GONE
        controls.visibility = if (voiceMode) VISIBLE else GONE
        homeLogo.visibility = if (!voiceMode && !inChat) VISIBLE else GONE
        transcript.visibility = if (!voiceMode && inChat) VISIBLE else GONE
        if (!voiceMode && inChat) transcript.submit(state.messages)
        busy.visibility = if (state.sending && inChat && !voiceMode) VISIBLE else GONE
        composer.visibility = if (voiceMode) GONE else VISIBLE
        renderComposer(inChat)

        val notice = if (state.savedRecordingPrompt) "Grok Bot has a saved recording." else state.notice.orEmpty()
        if (note.text != notice) note.text = notice
        note.visibility = if (state.savedRecordingPrompt || state.notice != null) VISIBLE else GONE
        recordingChoices.visibility = if (state.savedRecordingPrompt) VISIBLE else GONE
        val base = voice?.connectedAt
        if (isAttachedToWindow && base != clockBase) {
            clock.stop()
            clockBase = base
            if (base != null && isAttachedToWindow) {
                clock.base = base
                clock.start()
            }
        }
        clock.visibility = if (base == null) INVISIBLE else VISIBLE
        if (renderedVoice != voice) {
            renderedVoice = voice
            if (voice != null) renderCallControls(voice)
        }
    }

    private fun renderCallControls(voice: VoiceSession) {
        callWave.update(when (voice.phase) {
            VoicePhase.Speaking -> .85f
            VoicePhase.Listening -> .48f
            VoicePhase.Unknown -> .34f
            else -> 0f
        })
        val canRetry = voice.phase == VoicePhase.Unavailable
        callState.text = if (canRetry) "Try call again" else voice.phase.label
        callState.setOnClickListener(if (canRetry) View.OnClickListener { perform(GrokAction.VOICE) } else null)
        callState.isClickable = canRetry
        setAvailable(endCall, true)
        setAvailable(mic, voice.muted != null)
        setAvailable(speaker, voice.speaker != null)
        val micGlyph = if (voice.muted == true) Glyph.MUTED else Glyph.MIC
        if (mic.glyph != micGlyph) {
            mic.glyph = micGlyph
            mic.invalidate()
        }
        mic.contentDescription = if (voice.muted == true) "Unmute microphone" else "Mute microphone"
        speaker.contentDescription = if (voice.speaker == true) "Turn speaker off" else "Turn speaker on"
    }

    fun updateLevel(rms: Float) = wave.update(rms)

    private fun setAvailable(view: View, available: Boolean) {
        view.isEnabled = available
        view.alpha = if (available) 1f else .4f
    }

    private fun perform(action: GrokAction) = actions.perform(action)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        accountPanel.layoutParams = (accountPanel.layoutParams as LayoutParams).apply {
            width = minOf(d(273), (w * .84f).toInt())
        }
    }

    private fun toggleAccountPanel() {
        val opening = accountPanel.visibility != VISIBLE
        accountPanel.visibility = if (opening) VISIBLE else GONE
        accountScrim.visibility = accountPanel.visibility
        if (opening) actions.loadAccount()
        render()
    }

    private fun showLogoutConfirmation() {
        if (logoutConfirmation != null) return
        val confirmation = LogoutConfirmation(context, actions::logOut, ::dismissLogoutConfirmation)
        logoutConfirmation = confirmation
        addView(confirmation, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        render()
    }

    private fun dismissLogoutConfirmation() {
        val confirmation = logoutConfirmation ?: return
        if (!confirmation.canDismiss()) return
        removeView(confirmation)
        logoutConfirmation = null
        render()
        actions.cancelLogout()
        logout.requestFocus()
    }

    fun showLogoutFailure() {
        logoutConfirmation?.showFailure()
    }

    fun handleBack(): Boolean {
        if (accountPanel.visibility == VISIBLE) {
            toggleAccountPanel()
            return true
        }
        if (logoutConfirmation != null) {
            dismissLogoutConfirmation()
            return true
        }
        if (!state.dictating) return false
        actions.cancelDictation()
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && handleBack()) return true
        return super.dispatchKeyEvent(event)
    }

    private fun icon(glyph: Glyph, label: String, fill: Int, glyphSize: Int, click: () -> Unit) =
        Symbol(context, glyph, label, fill = fill, glyphSize = glyphSize).apply { setOnClickListener { click() } }
    private fun row() = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun lp(w: Int, h: Int, left: Int = 0) = LinearLayout.LayoutParams(w, h).apply { leftMargin = d(left) }
    private fun d(value: Int) = context.dp(value)

    companion object {
        private const val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP_CONTENT = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}

private class BubbleList(context: Context, avatar: android.graphics.Bitmap?) : ListView(context) {
    private var items = emptyList<Message>()
    private val bubbles = object : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            (convertView as? Bubble ?: Bubble(context, avatar)).apply { bind(getItem(position)) }
    }
    init {
        divider = null
        setPadding(context.dp(10), context.dp(1), context.dp(10), context.dp(4))
        clipToPadding = false
        transcriptMode = AbsListView.TRANSCRIPT_MODE_DISABLED
        adapter = bubbles
    }
    fun submit(next: List<Message>) {
        if (items == next) return
        val nearBottom = items.isEmpty() || !canScrollVertically(1)
        items = next.toList()
        bubbles.notifyDataSetChanged()
        if (nearBottom && items.isNotEmpty()) setSelection(items.lastIndex)
    }
}

private class Bubble(context: Context, avatar: android.graphics.Bitmap?) : LinearLayout(context) {
    private val picture = BotPicture(context, avatar)
    private val text = context.text("", 20f).apply {
        maxWidth = (resources.displayMetrics.widthPixels * .67).toInt()
        typeface = Typeface.DEFAULT_BOLD
        setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
    }
    private val other = context.shape(surface, 22)
    private val own = context.shape(blueFill, 24)
    init {
        orientation = HORIZONTAL
        setPadding(0, context.dp(6), 0, context.dp(6))
        addView(picture, LayoutParams(context.dp(39), context.dp(39)).apply {
            topMargin = context.dp(4)
            rightMargin = context.dp(6)
        })
        addView(text, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    fun bind(message: Message) {
        gravity = if (message.fromUser) Gravity.END else Gravity.START
        picture.visibility = if (message.fromUser) GONE else VISIBLE
        text.text = message.text
        text.background = if (message.fromUser) own else other
    }
}
