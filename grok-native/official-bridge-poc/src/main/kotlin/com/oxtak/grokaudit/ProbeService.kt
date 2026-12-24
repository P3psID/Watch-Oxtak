package com.oxtak.grokaudit

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.SpeechRecognizer
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Bridges the visible Grok Bot activity and a full-screen Android accessibility window. */
internal class ProbeService : AccessibilityService(), ScreenActions {
    private val handler = Handler(Looper.getMainLooper())
    private val bootWarmup by lazy { GrokBootWarmup(this) }
    private var model: Conversation? = null
    private var windowContent: android.widget.FrameLayout? = null
    private var screen: OxtakScreen? = null
    private var accountScreen: AccountScreen? = null
    // False while waiting to leave Grok, true after the official browser takes over.
    private var signInDeparture: Boolean? = null
    private var speech: SpeechInput? = null
    private var pending: GrokAction? = null
    private var prompt: String? = null
    private var promptFilled = false
    private var rowsBeforeEditing = emptyList<BotMessageRow>()
    private var replyReceipt: ReplyReceipt? = null
    private var stagedDictation: String? = null
    /** Set by openFromWatchface: Grok Bot's field still has to be emptied (see clearLeftover). */
    private var clearLeftoverDraft = false
    /** After the first reply settles, keeps following the same question for later bubbles (see followReplies). */
    private var followUp: ReplyReceipt? = null
    /** Set by openFromWatchface: look for replies that arrived while Oxtak was closed (see startCatchUp). */
    private var catchUpOnEnter = false
    /** Replies already shown for the question being caught up; null outside a catch-up. */
    private var catchUpSeen: Set<String>? = null
    /** The last question sent from Oxtak and the replies shown for it, kept across visits. */
    private val lastExchange by lazy { getSharedPreferences("last_exchange", MODE_PRIVATE) }
    private var voiceEndedRequested = false
    private var voiceStartRequested = false
    private var triedDismissRecording = false
    private var resumeCallAfterDictation = false
    private var retriedLiveUpdates = false
    private val draftRecovery by lazy { getSharedPreferences("composer_recovery", MODE_PRIVATE) }
    private var dictation: BotDictation? = null
    private var acceptWhenRecordingStarts = false
    private var enteredChat = false
    private var voiceAnchor: Message? = null
    private var wasGrok = false
    private var deferredAction: GrokAction? = null
    private var voiceControl: VoiceControlRequest? = null
    private var lastScan = 0L
    private var searchText: String? = null
    private var submittedSearch: String? = null
    private var searchReadyAt = 0L
    private var leftChatForSearch = false

    private val scan = Runnable {
        readBot()
        lastScan = SystemClock.uptimeMillis()
    }
    private val retryControls = Runnable { queue() }
    private val signInTimeout = Runnable {
        if (signInDeparture == false) {
            endSignInHandoff()
            accountScreen?.showSignInError("Grok Bot didn’t open sign-in. Try again.")
        }
    }
    private val lostWindow = Runnable {
        if (watchUnavailable() || botRoot() != null) return@Runnable
        val foreground = windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
        }?.root?.packageName?.toString()
        if (foreground != null && foreground != GROK && foreground != packageName &&
            foreground != "com.android.systemui" && !foreground.endsWith(".permissioncontroller")) {
            release()
        }
    }
    private val timedOut = Runnable {
        val state = model ?: return@Runnable
        if (pending == GrokAction.SEARCH) {
            state.searchNotice = "Search is unavailable right now."
            state.changed()
            return@Runnable
        }
        if (dictation != null || pending == GrokAction.DICTATE) {
            val capture = dictation
            if (capture != null && !capture.stopIssued) {
                val controls = grokNodes(botRoot(), includeTranscript = false)
                (controls.control("cancel dictation") ?: controls.stopDictating()).press()
            }
            finishDictation(state, "Dictation couldn’t finish. Tap the microphone to retry.")
            return@Runnable
        }
        if (pending == GrokAction.VOICE || voiceStartRequested) {
            voiceControl = null
            endVoiceRequest()
            state.voice = VoiceSession(VoicePhase.Unavailable)
            state.notice = "Grok Bot didn’t start the call. Try again."
            state.changed()
            return@Runnable
        }
        if (voiceEndedRequested) {
            voiceEndedRequested = false
            state.notice = "Grok Bot hasn’t confirmed the end of the call."
            state.changed()
            return@Runnable
        }
        val receipt = replyReceipt
        val nodes = if (receipt != null) grokNodes(botRoot()) else emptyList()
        if (receipt != null) {
            readReply(nodes, nodes.composer(), followLatest = false)
            if (replyReceipt == null) return@Runnable
            if (receipt.displayed != null) {
                finishReply(state)
                return@Runnable
            }
        }
        val message = when {
            receipt != null && nodes.liveUpdatesPaused() -> "Grok Bot lost its live connection. Check the watch’s network."
            receipt != null -> "Grok Bot hasn’t exposed a reply yet."
            pending == GrokAction.ENTER -> "Couldn’t open the chat. Try the microphone or call again."
            else -> "This Grok Bot control is unavailable."
        }
        resetCommand()
        attach()
        state.notice = message
        state.changed()
        runDeferredAction()
    }

    private val window = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.OPAQUE,
    )

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_OFF || windowContent == null) return
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val homePackage = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName
            if (homePackage == "com.watchai.watchface") release(removeImmediately = true)
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onServiceConnected() { connected = this }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        bootWarmup.cancel()
        release()
        if (connected === this) connected = null
        super.onDestroy()
    }

    override fun onInterrupt() {
        speech?.cancel()
    }

    fun prepare(): Boolean {
        if (windowContent != null) {
            if (signInDeparture != null) signInDeparture = true
            return true
        }
        release()
        model = Conversation().apply { draft = draftRecovery.getString("draft", "").orEmpty() }
        stagedDictation = draftRecovery.getString("native_dictation", null)
        val existingCover = bootWarmup.takeCover()
        val cover = existingCover ?: android.widget.FrameLayout(this)
        showStartupCover(cover)
        if (existingCover == null) {
            try {
                getSystemService(WindowManager::class.java).addView(cover, window)
            } catch (_: RuntimeException) {
                release()
                return false
            }
        }
        windowContent = cover
        pending = GrokAction.ENTER
        deadline(18_000)
        return true
    }

    fun warmGrok(snapshot: ByteArray, finished: (Boolean) -> Unit) {
        if (windowContent != null) finished(false) else bootWarmup.start(snapshot, finished)
    }

    fun openFromWatchface(): Boolean {
        if (watchUnavailable()) return false
        val intent = packageManager.getLaunchIntentForPackage(GROK)
            ?.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION) ?: return false
        if (!prepare()) return false
        // Each visit from the watch starts with an empty composer. An unsent dictation from a previous
        // visit stayed in Grok Bot's own field, and every later send then failed with
        // "Grok Bot already has another draft". Grok Bot's field is emptied once its chat is reached.
        model?.draft = ""
        stagedDictation = null
        draftRecovery.edit().remove("draft").remove("native_dictation").apply()
        clearLeftoverDraft = true
        catchUpOnEnter = true
        val cover = windowContent ?: return false
        // Give the opaque cover a frame before bringing the existing Grok task forward.
        cover.postOnAnimation {
            cover.postOnAnimation launch@{
                if (windowContent !== cover) return@launch
                if (openGrok(intent)) {
                    queue(interactive = true)
                } else {
                    resetCommand()
                    attach()
                    model?.apply {
                        notice = "Couldn’t open the chat. Try again."
                        changed()
                    }
                }
            }
        }
        return true
    }

    fun launchFailed() = release()

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val state = model ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            if (event.packageName?.toString() != GROK) return
            if (pending == null && replyReceipt == null && followUp == null && state.voice == null &&
                dictation == null && accountScreen == null &&
                event.contentChangeTypes and AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE == 0) return
        }
        queue()
    }

    private fun queue(interactive: Boolean = false) {
        if (interactive) {
            // Let the pressed state and status render before touching the other app.
            handler.removeCallbacks(scan)
            handler.postDelayed(scan, 16)
        } else if (!handler.hasCallbacks(scan)) {
            val interval = when {
                replyReceipt != null || followUp != null -> 320
                pending != null || dictation?.keep != null || voiceControl != null || voiceEndedRequested -> 90
                else -> 140
            }
            val delay = (interval - (SystemClock.uptimeMillis() - lastScan)).coerceAtLeast(0)
            handler.postDelayed(scan, delay)
        }
    }

    private fun watchUnavailable(): Boolean =
        !getSystemService(android.os.PowerManager::class.java).isInteractive ||
            getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked

    private fun botRoot(): AccessibilityNodeInfo? {
        if (watchUnavailable()) return null
        val root = rootInActiveWindow
        val rootPackage = root?.packageName?.toString()
        if (rootPackage == GROK) return root
        return windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?.root?.takeIf { it.packageName?.toString() == GROK }
    }

    private fun readBot() {
        val state = model ?: return
        val root = botRoot()
        if (root == null) {
            if (signInDeparture != null) {
                val foreground = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    ?.root?.packageName?.toString()
                if (foreground != null && foreground != GROK && foreground != packageName &&
                    foreground != "com.android.systemui" && !foreground.endsWith(".permissioncontroller")) {
                    signInDeparture = true
                    handler.removeCallbacks(signInTimeout)
                }
                return
            }
            if (!watchUnavailable()) {
                expireVoiceControl(state)
                if (wasGrok && !handler.hasCallbacks(lostWindow)) handler.postDelayed(lostWindow, 900)
                if (pending != null || replyReceipt != null || voiceControl != null || dictation?.keep != null) {
                    retryControls(170)
                }
            }
            return
        }
        handler.removeCallbacks(lostWindow)
        wasGrok = true
        if (signInDeparture == false) return
        val needsTranscript = replyReceipt != null || followUp != null || state.voice != null ||
            pending == GrokAction.SEND || pending == GrokAction.SEARCH_RESULT
        val nodes = grokNodes(root, includeTranscript = needsTranscript)
        val composer = nodes.composer()
        if (composer == null && (nodes.any { it.shortId == "signed-out-cover-title" } ||
                nodes.signInControl() != null)) {
            endSignInHandoff()
            showAccount()
            return
        }
        if (accountScreen != null) {
            val chatControl = nodes.control("chat with grok bot", "start voice chat", "start dictation")
            if (composer == null && chatControl == null) return
            endSignInHandoff()
            accountScreen = null
            showStartupCover(windowContent ?: return)
            pending = GrokAction.ENTER
            deadline(18_000)
        }
        if (pending == null && replyReceipt == null && followUp == null && state.voice == null && dictation == null) return
        if (handleSavedRecording(nodes, state)) return
        if ((pending == GrokAction.SEND || pending == GrokAction.VOICE ||
                (pending == GrokAction.DICTATE && dictation == null) || replyReceipt != null) &&
            !retriedLiveUpdates && nodes.liveUpdatesPaused() && nodes.control("retry").press()) {
            retriedLiveUpdates = true
            retryControls()
            return
        }
        val receiptBeforeActions = replyReceipt
        val voiceControls = state.voice?.let { VoiceControls(nodes) }
        if (voiceControls != null) advanceVoiceControl(state, nodes, voiceControls)
        when (pending) {
            GrokAction.ENTER -> {
                if (nodes.control("close search").press()) {
                    queue()
                } else if (composer != null || nodes.control("start voice chat", "start dictation") != null) {
                    clearLeftover(composer)
                    pending = null
                    handler.removeCallbacks(timedOut)
                    attach()
                    if (catchUpOnEnter) {
                        catchUpOnEnter = false
                        startCatchUp()
                    }
                } else {
                    if (!enteredChat) enteredChat = nodes.control("chat with grok bot").press()
                    retryControls(190)
                }
            }
            GrokAction.SEND -> send(nodes, composer)
            GrokAction.VOICE -> launchVoice(nodes)
            GrokAction.DICTATE -> launchDictation(nodes, composer)
            GrokAction.SEARCH -> readSearch(nodes)
            GrokAction.SEARCH_RESULT -> if (composer != null && nodes.none { it.shortId == "sand-search-field" }) {
                val messages = nodes.visibleBotMessages()
                if (messages.isNotEmpty()) {
                    resetCommand()
                    state.showMessages(messages)
                }
            }
            else -> Unit
        }
        if (replyReceipt != null) {
            if (replyReceipt === receiptBeforeActions) readReply(nodes, composer)
            if (replyReceipt != null) retryControls(650)
        }
        if (replyReceipt == null && pending == null && state.voice == null) followUp?.let { followReplies(nodes, it) }
        if (dictation != null) updateDictation(nodes, composer)
        if (state.voice != null && voiceControls != null) syncVoice(nodes, composer != null, voiceControls)
        if (voiceEndedRequested) retryControls(170)
    }

    private fun send(nodes: List<AccessibilityNodeInfo>, input: AccessibilityNodeInfo?) {
        val state = model ?: return
        val question = prompt ?: return
        if (input == null) {
            ensureChat(nodes)
            retryControls(170)
            return
        }
        if (!promptFilled) {
            val existing = input.readDraft()
            if (!input.isShowingHintText && existing.isNotBlank() && existing != question && existing != stagedDictation) {
                return fail("Grok Bot already has another draft. Your message is still here.")
            }
            rowsBeforeEditing = nodes.visibleBotRows()
            promptFilled = existing == question || input.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, question) },
            )
            if (!promptFilled) {
                retryControls(170)
                return
            }
            if (existing != question) {
                queue(interactive = true)
                return
            }
        }
        if (input.readDraft() != question) {
            retryControls(170)
            return
        }
        val control = nodes.firstOrNull { it.shortId == "composer-send" && it.isClickable && it.isEnabled }
            ?: nodes.control("send")
        val visibleBeforeSend = nodes.visibleBotRows()
        if (!control.press()) {
            retryControls(170)
            return
        }
        replyReceipt = ReplyReceipt(question, rowsBeforeEditing + visibleBeforeSend, state.messages.takeLast(12))
        followUp = null
        catchUpSeen = null
        rememberQuestion(question)
        rowsBeforeEditing = emptyList()
        pending = null
        prompt = null
        promptFilled = false
        stagedDictation = null
        state.draft = ""
        draftRecovery.edit().remove("draft").remove("native_dictation").apply()
        state.showHome = false
        state.add(Message(question, fromUser = true))
        deadline(55_000)
        queue(interactive = true)
    }

    private fun readReply(
        nodes: List<AccessibilityNodeInfo>,
        input: AccessibilityNodeInfo?,
        followLatest: Boolean = true,
    ) {
        val state = model ?: return
        val receipt = replyReceipt ?: return
        val now = SystemClock.uptimeMillis()
        val draftCleared = input != null && input.readDraft().isBlank()
        val jump = nodes.jumpToLatest()
        if (followLatest && draftCleared && jump != null && receipt.followLatest(now) { jump.press() }) {
            retryControls(240)
            return
        }
        val atLiveEnd = jump == null && nodes.any { it.shortId == "virtual-leading-accessory" }
        receipt.read(nodes.visibleBotRows(), draftCleared, atLiveEnd, now)?.let {
            state.showReplies(it)
            rememberReplies(it)
        }
        if (receipt.displayed != null && draftCleared && now - receipt.updatedAt >= 1800 &&
            nodes.control("start voice chat", "start dictation") != null) {
            finishReply(state)
        }
    }

    /**
     * After the first reply settled (the user can act again), keeps following the same question: Grok Bot
     * may think, then send another bubble. Stops [FOLLOW_UP_MS] after the last new text, or as soon as the
     * user sends, calls or leaves. Also used for the catch-up when reopening (see startCatchUp).
     */
    private fun followReplies(nodes: List<AccessibilityNodeInfo>, receipt: ReplyReceipt) {
        val state = model ?: return
        val now = SystemClock.uptimeMillis()
        if (now - receipt.updatedAt > FOLLOW_UP_MS) {
            followUp = null
            catchUpSeen = null
            return
        }
        val jump = nodes.jumpToLatest()
        if (jump != null && receipt.followLatest(now) { jump.press() }) {
            retryControls(240)
            return
        }
        val atLiveEnd = jump == null && nodes.any { it.shortId == "virtual-leading-accessory" }
        val replies = receipt.read(nodes.visibleBotRows(), draftCleared = true, atLiveEnd, now) ?: return
        val seen = catchUpSeen
        if (seen != null) {
            // Reopened from the watch: show the conversation only if Grok Bot said something new since.
            if (replies.all { it.messageKey() in seen }) return
            catchUpSeen = null
            state.showMessages(listOf(Message(receipt.question, fromUser = true)) + replies.map { Message(it, fromUser = false) })
        } else {
            state.showReplies(replies)
        }
        rememberReplies(replies)
    }

    /**
     * Reopened from the watch: if the last question was asked less than [CATCH_UP_WINDOW_MS] ago, look in
     * Grok Bot for replies that arrived while Oxtak was closed. Nothing new: Oxtak stays on its home screen.
     */
    private fun startCatchUp() {
        val question = lastExchange.getString("question", null) ?: return
        if (System.currentTimeMillis() - lastExchange.getLong("asked_at", 0L) > CATCH_UP_WINDOW_MS) return
        catchUpSeen = savedReplies().mapTo(HashSet()) { it.messageKey() }
        followUp = ReplyReceipt(question, emptyList(), emptyList(), catchUp = true, startedAt = SystemClock.uptimeMillis())
        queue()
    }

    private fun rememberQuestion(question: String) {
        lastExchange.edit().putString("question", question).putLong("asked_at", System.currentTimeMillis())
            .remove("replies").apply()
    }

    private fun rememberReplies(replies: List<String>) {
        lastExchange.edit().putString("replies", org.json.JSONArray(replies).toString()).apply()
    }

    private fun savedReplies(): List<String> = try {
        val array = org.json.JSONArray(lastExchange.getString("replies", null) ?: "[]")
        List(array.length()) { array.getString(it) }
    } catch (_: org.json.JSONException) {
        emptyList()
    }

    private fun List<AccessibilityNodeInfo>.jumpToLatest() = firstOrNull { node ->
        node.isClickable && "scroll to latest" in node.labels &&
            generateSequence(node.parent) { it.parent }.take(4)
                .any { it.shortId == "transcript-jump-to-latest" }
    }

    private fun finishReply(state: Conversation) {
        // The user can act again, but later bubbles to this question are still followed.
        followUp = replyReceipt?.takeIf { it.displayed != null }
        replyReceipt = null
        state.sending = false
        handler.removeCallbacks(retryControls)
        handler.removeCallbacks(timedOut)
        state.changed()
        runDeferredAction()
    }

    private fun showStartupCover(host: android.widget.FrameLayout) {
        host.removeAllViews()
        host.addView(StartupCover(this), android.widget.FrameLayout.LayoutParams(-1, -1))
    }

    private fun List<AccessibilityNodeInfo>.signInControl() =
        control("sign in", "log in", "se connecter", "sign in to grok bot",
            "sign in or sign up", "sign in or create an account", "log in or sign up",
            "se connecter ou s’inscrire", "se connecter ou s'inscrire")

    private fun showAccount() {
        if (accountScreen != null) return
        val host = windowContent ?: return
        resetCommand()
        handler.removeCallbacks(retryControls)
        speech?.cancel()
        speech = null
        dictation = null
        voiceControl = null
        deferredAction = null
        voiceStartRequested = false
        voiceEndedRequested = false
        voiceAnchor = null
        enteredChat = false
        if (screen != null) model = Conversation()
        screen = null
        val account = AccountScreen(this, ::openOfficialSignIn)
        accountScreen = account
        host.removeAllViews()
        host.addView(account, android.widget.FrameLayout.LayoutParams(-1, -1))
    }

    private fun openOfficialSignIn() {
        if (signInDeparture != null) return
        val host = windowContent ?: return
        val control = grokNodes(botRoot(), includeTranscript = false).signInControl()
        if (control == null) {
            accountScreen?.showSignInError("Grok Bot sign-in is unavailable. Try again.")
            queue(interactive = true)
            return
        }

        signInDeparture = false
        host.visibility = android.view.View.INVISIBLE
        if (control.press()) {
            handler.postDelayed(signInTimeout, 5_000)
            queue(interactive = true)
        } else {
            endSignInHandoff()
            accountScreen?.showSignInError("Couldn’t open Grok Bot sign-in. Try again.")
        }
    }

    private fun endSignInHandoff() {
        if (signInDeparture == null) return
        signInDeparture = null
        handler.removeCallbacks(signInTimeout)
        windowContent?.visibility = android.view.View.VISIBLE
    }

    private fun attach() {
        if (screen != null || accountScreen != null) return
        val state = model ?: return
        val host = windowContent ?: return
        val ui = OxtakScreen(this, state, this)
        host.removeAllViews()
        host.addView(ui, android.widget.FrameLayout.LayoutParams(-1, -1))
        screen = ui
        speech = SpeechInput(this, state, ui::updateLevel)
    }

    override fun perform(action: GrokAction) {
        val state = model ?: return
        if (state.dictating) return
        if (action == GrokAction.VOICE && deferUntilReady(state, action)) return
        if (state.voice != null && action in navigation) {
            state.notice = "End the call before switching conversations."
            state.changed()
            return
        }
        if (pending == GrokAction.SEARCH && action in navigation) {
            clearSearch()
            resetCommand()
        }
        when (action) {
            GrokAction.OPEN_APP, GrokAction.HISTORY, GrokAction.ACCOUNT, GrokAction.SETTINGS -> {
                state.notice = "This feature isn’t available in Oxtak."
                state.changed()
            }
            GrokAction.MUTE, GrokAction.SPEAKER, GrokAction.END_CALL -> requestVoiceControl(state, action)
            GrokAction.SEND, GrokAction.VOICE -> {
                if (pending != null || state.sending) return
                // A new message or a call: stop following the previous question.
                followUp = null
                catchUpSeen = null
                if (action == GrokAction.SEND) {
                    val draft = state.draft.trim().takeIf { it.isNotBlank() } ?: return
                    prompt = draft
                    state.sending = true
                }
                state.notice = null
                if (action == GrokAction.SEND || action == GrokAction.VOICE) retriedLiveUpdates = false
                if (action == GrokAction.VOICE) {
                    if (state.voice != null && state.voice?.phase != VoicePhase.Unavailable) return
                    triedDismissRecording = false
                    state.voice = VoiceSession(VoicePhase.Connecting)
                    state.voiceMessages = emptyList()
                }
                state.changed()
                pending = action
                deadline(13_000)
                queue(interactive = true)
            }
            else -> Unit
        }
    }

    override fun searchMessages(query: String) {
        val state = model ?: return
        if (state.voice != null || state.dictating || state.sending ||
            (pending != null && pending != GrokAction.SEARCH)) {
            state.searchNotice = "Finish the current action before searching."
            state.changed()
            return
        }
        val text = query.trim()
        if (text.isEmpty()) {
            closeSearch()
            return
        }
        if (searchText == null) leftChatForSearch = false
        searchText = text
        state.searchHits = emptyList()
        state.searchNotice = "Searching Grok Bot…"
        state.changed()
        pending = GrokAction.SEARCH
        deadline(12_000)
        queue()
    }

    private fun readSearch(nodes: List<AccessibilityNodeInfo>) {
        val state = model ?: return
        val query = searchText ?: return
        val field = nodes.firstOrNull { it.shortId == "sand-search-field" && it.className == "android.widget.EditText" }
        if (field == null) {
            if (nodes.control("search").press()) {
                queue()
            } else if (!leftChatForSearch && nodes.control("back").press()) {
                leftChatForSearch = true
                queue()
            }
            return
        }
        if (submittedSearch != query) {
            val set = field.text?.toString() == query || field.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query) },
            )
            if (set) {
                submittedSearch = query
                searchReadyAt = SystemClock.uptimeMillis() + 700
                field.performAction(AccessibilityNodeInfo.ACTION_CLEAR_FOCUS)
                handler.removeCallbacks(scan)
                handler.postDelayed(scan, 700)
            }
            return
        }
        if (SystemClock.uptimeMillis() < searchReadyAt || field.text?.toString() != query) return
        handler.removeCallbacks(timedOut)
        val hits = nodes.botSearchResults().mapNotNull { item ->
            val label = item.contentDescription?.toString() ?: return@mapNotNull null
            SearchHit(label, label.substringAfter(", ").take(160))
        }.distinct().take(20)
        val notice = if (hits.isEmpty()) "No visible message results." else "Messages in Grok Bot"
        if (state.searchHits != hits || state.searchNotice != notice) {
            state.searchHits = hits
            state.searchNotice = notice
            state.changed()
        }
    }

    override fun pickMessage(hit: SearchHit): Boolean {
        val state = model ?: return false
        if (pending != GrokAction.SEARCH || hit !in state.searchHits) return false
        val control = grokNodes(botRoot()).botSearchResults().singleOrNull { it.contentDescription?.toString() == hit.label }
        if (!control.press()) {
            state.searchNotice = "That result changed. Run the search again."
            state.changed()
            return false
        }
        clearSearch()
        pending = GrokAction.SEARCH_RESULT
        deadline(10_000)
        queue()
        return true
    }

    override fun closeSearch() {
        if (pending != GrokAction.SEARCH) return
        clearSearch()
        pending = GrokAction.ENTER
        enteredChat = false
        deadline(12_000)
        queue()
    }

    private fun clearSearch() {
        searchText = null
        submittedSearch = null
        leftChatForSearch = false
        model?.apply {
            searchHits = emptyList()
            searchNotice = null
            changed()
        }
    }

    override fun openAccessibility() {
        model?.apply {
            notice = "Accessibility settings are available from the Oxtak launcher."
            changed()
        }
    }

    override fun discardDraft() {
        val state = model ?: return
        if (state.sending || state.dictating) return
        stagedDictation?.let { owned ->
            val input = grokNodes(botRoot(), includeTranscript = false).composer()
            if (input?.readDraft() == owned && !input.setDraft("")) {
                state.notice = "Oxtak cleared the text. Grok Bot still has its copy."
            } else {
                stagedDictation = null
                state.notice = null
            }
        } ?: run { state.notice = null }
        state.draft = ""
        draftRecovery.edit().remove("draft").remove("native_dictation").apply()
        state.changed()
    }

    private fun deferUntilReady(state: Conversation, action: GrokAction): Boolean {
        if (!state.sending && dictation == null) return false
        if (deferredAction == null) {
            deferredAction = action
            state.notice = if (action == GrokAction.DICTATE) "Microphone queued…" else "Call queued…"
            state.changed()
        }
        return true
    }

    private fun runDeferredAction() {
        if (pending != null || dictation != null || model?.sending != false) return
        val action = deferredAction ?: return
        deferredAction = null
        if (action == GrokAction.DICTATE) dictate() else perform(action)
    }

    override fun dictate() {
        val state = model ?: return
        if (state.voice != null || state.dictating || deferUntilReady(state, GrokAction.DICTATE) ||
            pending != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            speech?.start()
            return
        }
        state.notice = null
        state.dictating = true
        state.dictationListening = false
        retriedLiveUpdates = false
        pending = GrokAction.DICTATE
        state.changed()
        deadline(12_000)
        queue(interactive = true)
    }

    private fun launchDictation(nodes: List<AccessibilityNodeInfo>, input: AccessibilityNodeInfo?) {
        val state = model ?: return
        if (dictation != null) return
        if (nodes.any { it.shortId == "voice-call-failure" } && nodes.dismissFailedCall()) {
            retryControls()
            return
        }
        if (input == null) {
            ensureChat(nodes)
            retryControls()
            return
        }
        clearLeftover(input) // in case Grok Bot's field was not visible when the chat was reached
        val nativeDraft = input.readDraft()
        if (nodes.control("start dictation", "start recording", "dictate").press()) {
            dictation = BotDictation(state.draft, nativeDraft).apply {
                if (acceptWhenRecordingStarts) keep = true
            }
            acceptWhenRecordingStarts = false
            deadline(14_000)
        }
        retryControls(170)
    }

    override fun cancelDictation() {
        val state = model ?: return
        draftRecovery.edit().remove("draft").apply()
        when {
            dictation != null -> requestEndDictation(keep = false)
            pending == GrokAction.DICTATE -> {
                if (state.savedRecordingPrompt) performGlobalAction(GLOBAL_ACTION_BACK)
                state.draft = ""
                finishDictation(state)
            }
            else -> speech?.cancel()
        }
    }

    override fun acceptDictation() {
        when {
            dictation != null -> requestEndDictation(keep = true)
            pending == GrokAction.DICTATE -> {
                val state = model ?: return
                acceptWhenRecordingStarts = true
                state.finalizingDictation = true
                state.changed()
                queue(interactive = true)
            }
            else -> speech?.accept()
        }
    }

    private fun requestEndDictation(keep: Boolean) {
        val state = model ?: return
        val capture = dictation ?: return
        if (capture.keep == false || (keep && capture.keep != null)) return
        capture.keep = keep
        if (!keep) {
            state.draft = ""
            state.dictating = false
        }
        state.finalizingDictation = keep
        state.dictationListening = false
        state.changed()
        deadline(13_000)
        queue(interactive = true)
    }

    private fun updateDictation(nodes: List<AccessibilityNodeInfo>, input: AccessibilityNodeInfo?) {
        val state = model ?: return
        val capture = dictation ?: return
        val stop = nodes.stopDictating()
        if (stop != null && !capture.stopIssued) {
            if (!capture.wasRecording) {
                capture.wasRecording = true
                pending = null
                if (capture.keep == null) handler.removeCallbacks(timedOut)
            }
            val keep = capture.keep
            if (keep != null) {
                val cancel = if (keep) null else nodes.control("cancel dictation", "cancel recording")
                capture.stopIssued = (cancel ?: stop).press()
                retryControls(170)
            } else {
                val preview = input?.readDraft()?.let { it.removePrefix(capture.nativeDraft).trim() }
                val combined = preview?.takeIf { it.isNotBlank() }?.let { capture.withTranscription(it) }
                if (!state.dictationListening || (combined != null && state.draft != combined)) {
                    state.dictationListening = true
                    if (combined != null) state.draft = combined
                    state.changed()
                }
            }
            return
        }
        val failed = nodes.any { node ->
            node.labels.any { it.startsWith("dictation failed.") } && !node.isTranscriptContent()
        }
        if (failed && capture.keep == true) {
            state.draft = capture.oxtakDraft
            finishDictation(state, "Grok Bot couldn’t transcribe the recording. Tap the microphone to retry.")
            return
        }
        if (input != null && stop == null && (capture.wasRecording || capture.discardIssued)) {
            val result = input.readDraft()
            val recognized = result.removePrefix(capture.nativeDraft).trim()
            val idle = nodes.control("start dictation", "start recording", "dictate") != null
            if (capture.keep == false && idle) {
                val restored = result == capture.nativeDraft || input.setDraft(capture.nativeDraft)
                finishDictation(state, if (restored) null else "Oxtak cleared the text. Grok Bot still has its copy.")
            } else if (capture.keep == true && recognized.isNotBlank() && (capture.stopIssued || idle)) {
                state.draft = capture.withTranscription(recognized)
                if (capture.nativeDraft.isEmpty()) {
                    // Reuse the native transcription when sending an unedited draft.
                    stagedDictation = result
                    draftRecovery.edit().putString("draft", state.draft).putString("native_dictation", result).apply()
                } else {
                    input.setDraft(capture.nativeDraft)
                }
                finishDictation(state)
            } else if (capture.keep == true && idle) {
                val now = SystemClock.uptimeMillis()
                if (capture.idleSince == 0L) capture.idleSince = now
                if (now - capture.idleSince >= 750) {
                    state.draft = capture.oxtakDraft
                    finishDictation(state, "No speech was transcribed.")
                }
            } else if (state.dictationListening && idle) {
                state.dictationListening = false
                state.draft = capture.withTranscription(recognized)
                state.changed()
            }
        }
        if (!capture.wasRecording || capture.keep != null) retryControls(170)
    }

    private fun finishDictation(state: Conversation, notice: String? = null) {
        dictation = null
        acceptWhenRecordingStarts = false
        state.savedRecordingPrompt = false
        state.dictating = false
        state.dictationListening = false
        state.finalizingDictation = false
        pending = null
        handler.removeCallbacks(retryControls)
        handler.removeCallbacks(timedOut)
        state.notice = notice
        if (resumeCallAfterDictation) {
            resumeCallAfterDictation = false
            pending = GrokAction.VOICE
            deadline(13_000)
            queue()
        }
        state.changed()
        runDeferredAction()
    }

    private fun handleSavedRecording(nodes: List<AccessibilityNodeInfo>, state: Conversation): Boolean {
        val dialog = nodes.any { it.shortId == "alert_title" && "unfinished dictation" in it.labels }
        if (!dialog) {
            if (state.savedRecordingPrompt) {
                state.savedRecordingPrompt = false
                state.changed()
            }
            return false
        }
        val capture = dictation
        if (capture?.keep == false && !capture.discardIssued && nodes.control("discard").press()) {
            capture.discardIssued = true
            retryControls()
            return true
        }
        if (pending == GrokAction.VOICE && !triedDismissRecording) {
            triedDismissRecording = true
            performGlobalAction(GLOBAL_ACTION_BACK)
            retryControls()
            return true
        }
        if (!state.savedRecordingPrompt && (pending == GrokAction.ENTER || pending == GrokAction.DICTATE ||
                pending == GrokAction.VOICE || capture != null)) {
            if (pending == GrokAction.ENTER) {
                pending = null
                attach()
            }
            handler.removeCallbacks(retryControls)
            handler.removeCallbacks(timedOut)
            state.savedRecordingPrompt = true
            state.changed()
        }
        return true
    }

    override fun resolveSavedRecording(discard: Boolean) {
        val state = model ?: return
        if (!state.savedRecordingPrompt) return
        val nodes = grokNodes(botRoot(), includeTranscript = false)
        if (!nodes.any { it.shortId == "alert_title" && "unfinished dictation" in it.labels }) {
            queue()
            return
        }
        if (!nodes.control(if (discard) "discard" else "continue").press()) return
        state.savedRecordingPrompt = false
        if (pending == GrokAction.VOICE) {
            endVoiceRequest()
            if (discard) {
                resumeCallAfterDictation = true
                dictation = BotDictation(state.draft, "").apply {
                    discardIssued = true
                    keep = false
                }
            } else {
                state.voice = null
                state.dictating = true
            }
        }
        if (dictation == null) {
            dictation = BotDictation(state.draft, "").apply {
                if (discard && !state.dictating) {
                    keep = false
                    discardIssued = true
                }
            }
            state.dictating = !discard || state.dictating
        }
        if (dictation?.keep == null) pending = GrokAction.DICTATE
        state.changed()
        deadline(14_000)
        retryControls()
    }

    /** Empties Grok Bot's field once after an opening from the watch (see openFromWatchface). */
    private fun clearLeftover(input: AccessibilityNodeInfo?) {
        if (!clearLeftoverDraft || input == null) return
        if (input.readDraft().isEmpty() || input.setDraft("")) clearLeftoverDraft = false
    }

    private fun AccessibilityNodeInfo.readDraft() = if (isShowingHintText) "" else text?.toString().orEmpty()

    private fun AccessibilityNodeInfo.setDraft(value: String) = performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) },
    )

    private fun List<AccessibilityNodeInfo>.stopDictating() =
        control("stop dictation", "stop recording", "stop transcription", "finish dictation", "done dictating",
            "done dictating, review before sending")

    private class BotDictation(val oxtakDraft: String, val nativeDraft: String) {
        var keep: Boolean? = null
        var wasRecording = false
        var stopIssued = false
        var discardIssued = false
        var idleSince = 0L

        fun withTranscription(text: String) =
            listOf(oxtakDraft.trimEnd(), text).filter { it.isNotEmpty() }.joinToString(" ")
    }

    private fun ensureChat(nodes: List<AccessibilityNodeInfo>) {
        (nodes.control("close search") ?: nodes.control("chat with grok bot")).press()
    }

    private fun retryControls(delayMillis: Long = 360) {
        if (!handler.hasCallbacks(retryControls)) handler.postDelayed(retryControls, delayMillis)
    }

    private fun launchVoice(nodes: List<AccessibilityNodeInfo>) {
        if (voiceStartRequested) {
            retryControls()
            return
        }
        val state = model ?: return
        if (nodes.any { it.shortId == "voice-call-failure" } && nodes.dismissFailedCall()) {
            retryControls()
            return
        }
        val start = nodes.control("start voice chat", "start voice call", "start call")
        if (start.press()) {
            voiceAnchor = nodes.visibleBotMessages().lastOrNull()
            voiceStartRequested = true
            deadline(15_000)
        } else {
            val input = nodes.composer()
            val nativeDraft = input?.readDraft().orEmpty()
            if (input == null) ensureChat(nodes)
            else if (start == null && nativeDraft.isNotBlank() && state.draft.isBlank()) {
                // Grok Bot replaces its voice button with Send while its editor contains text.
                val saved = draftRecovery.edit().putString("draft", nativeDraft).commit()
                if (saved) {
                    if (input.setDraft("")) state.draft = nativeDraft
                    else draftRecovery.edit().remove("draft").apply()
                }
            }
        }
        retryControls()
    }

    private fun endVoiceRequest() {
        voiceStartRequested = false
        pending = null
        handler.removeCallbacks(timedOut)
        handler.removeCallbacks(retryControls)
    }

    private fun syncVoice(nodes: List<AccessibilityNodeInfo>, composerVisible: Boolean, controls: VoiceControls) {
        val state = model ?: return
        val previous = state.voice ?: return
        val failure = nodes.firstOrNull { it.shortId == "voice-call-status" }
        if ((voiceStartRequested || previous.canEnd) && nodes.any { it.shortId == "voice-call-failure" }) {
            voiceControl = null
            voiceEndedRequested = false
            endVoiceRequest()
            state.voice = VoiceSession(VoicePhase.Unavailable)
            state.notice = if (failure?.labels?.any { "hostname" in it } == true) {
                "Grok Bot can’t reach its server. Check the watch’s network and retry."
            } else {
                "Grok Bot couldn’t connect the call. Try again."
            }
            state.changed()
            return
        }
        val recoveredTranscript = if (previous.canEnd || controls.end != null) {
            val anchor = voiceAnchor
            val visible = nodes.visibleBotMessages()
            val index = if (anchor == null) -1 else visible.indexOfLast { it == anchor }
            if (index >= 0) visible.drop(index + 1) else emptyList()
        } else emptyList()
        val knownTranscript = recoveredTranscript.ifEmpty { state.voiceMessages }
        if (controls.end == null) {
            if ((voiceEndedRequested || previous.canEnd) && composerVisible &&
                nodes.control("start voice chat", "start voice call", "start call") != null) {
                voiceEndedRequested = false
                voiceControl = null
                state.voice = null
                state.voiceMessages = emptyList()
                voiceAnchor = null
                state.showHome = knownTranscript.isEmpty()
                state.notice = null
                handler.removeCallbacks(timedOut)
                state.addCallTranscript(knownTranscript)
            }
            return
        }
        if (voiceStartRequested || pending == GrokAction.VOICE) {
            endVoiceRequest()
            if (voiceControl != null || voiceEndedRequested) retryControls(170)
        }
        val labels = nodes.flatMap { node ->
            val phases = node.labels.filter { it in voicePhaseLabels }
            if (phases.isNotEmpty() && !node.isTranscriptContent()) phases else emptyList()
        }
        val observedPhase = when {
            "reconnecting" in labels -> VoicePhase.Reconnecting
            "connecting" in labels -> VoicePhase.Connecting
            controls.muted == true -> VoicePhase.Muted
            "speaking" in labels -> VoicePhase.Speaking
            "thinking" in labels -> VoicePhase.Thinking
            "listening" in labels -> VoicePhase.Listening
            else -> VoicePhase.Unknown
        }
        val connectedAt = previous.connectedAt ?: SystemClock.elapsedRealtime().takeIf {
            observedPhase != VoicePhase.Connecting && observedPhase != VoicePhase.Reconnecting
        }
        val current = VoiceSession(observedPhase, connectedAt, canEnd = true, muted = controls.muted, speaker = controls.speaker)
        if (current != previous || knownTranscript != state.voiceMessages) {
            state.voice = current
            state.voiceMessages = knownTranscript
            state.changed()
        }
    }

    private fun requestVoiceControl(state: Conversation, action: GrokAction) {
        val voice = state.voice ?: return
        if (voiceEndedRequested || (voiceControl != null && action != GrokAction.END_CALL) ||
            voiceControl?.action == GrokAction.END_CALL) return
        val expected = when (action) {
            GrokAction.MUTE -> voice.muted?.not()
            GrokAction.SPEAKER -> voice.speaker?.not()
            else -> null
        }
        if (action != GrokAction.END_CALL && expected == null) return
        val timeout = if (action == GrokAction.END_CALL && !voice.canEnd) 15_000L else 5_500L
        voiceControl = VoiceControlRequest(action, expected, SystemClock.uptimeMillis() + timeout)
        state.notice = when (action) {
            GrokAction.END_CALL -> "Ending call…"
            GrokAction.MUTE -> if (expected == true) "Muting microphone…" else "Unmuting microphone…"
            else -> "Changing audio output…"
        }
        state.changed()
        queue(interactive = true)
    }

    private fun expireVoiceControl(state: Conversation): Boolean {
        val request = voiceControl ?: return false
        if (SystemClock.uptimeMillis() < request.expiresAt) return false
        voiceControl = null
        state.notice = "Grok Bot didn’t confirm the call control."
        state.changed()
        return true
    }

    private fun advanceVoiceControl(state: Conversation, nodes: List<AccessibilityNodeInfo>, controls: VoiceControls) {
        val request = voiceControl ?: return
        val voice = state.voice ?: return
        val target = when (request.action) {
            GrokAction.END_CALL -> controls.end
            GrokAction.MUTE -> controls.microphone
            else -> controls.output
        }
        if (request.action == GrokAction.END_CALL && target == null && !voice.canEnd && !voiceStartRequested) {
            nodes.dismissFailedCall()
            endVoiceRequest()
            voiceControl = null
            state.voice = null
            state.notice = null
            state.changed()
            return
        }
        val value = when (request.action) {
            GrokAction.MUTE -> controls.muted
            GrokAction.SPEAKER -> controls.speaker
            else -> null
        }
        if (request.expected != null && value == request.expected) {
            voiceControl = null
            state.notice = null
            state.changed()
            return
        }
        if (expireVoiceControl(state)) return
        if (!request.sent && target.press()) {
            if (request.action == GrokAction.END_CALL) {
                voiceControl = null
                voiceEndedRequested = true
                pending = null
                voiceStartRequested = false
                deadline(6_000)
            } else {
                request.sent = true
            }
        }
        if (voiceControl != null || voiceEndedRequested) retryControls(170)
    }

    private class VoiceControlRequest(val action: GrokAction, val expected: Boolean?, val expiresAt: Long) {
        var sent = false
    }

    private fun List<AccessibilityNodeInfo>.liveUpdatesPaused() = any { node ->
        node.labels.any { it.startsWith("live updates paused") } && !node.isTranscriptContent()
    }

    private fun List<AccessibilityNodeInfo>.dismissFailedCall(): Boolean =
        firstOrNull { node ->
            "dismiss" in node.labels && generateSequence(node.parent) { it.parent }.take(5)
                .any { it.shortId == "voice-call-failure" || it.shortId == "voice-call-failure-frame" }
        }?.clickableAncestor().press()

    private fun fail(notice: String) {
        resetCommand()
        model?.apply { this.notice = notice; changed() }
        runDeferredAction()
    }

    private fun resetCommand() {
        handler.removeCallbacks(timedOut)
        pending = null
        prompt = null
        promptFilled = false
        rowsBeforeEditing = emptyList()
        replyReceipt = null
        model?.sending = false
    }

    private fun deadline(delay: Long) {
        handler.removeCallbacks(timedOut)
        handler.postDelayed(timedOut, delay)
    }

    private fun release(removeImmediately: Boolean = false) {
        resetCommand()
        followUp = null
        catchUpSeen = null
        catchUpOnEnter = false
        clearSearch()
        handler.removeCallbacks(scan)
        handler.removeCallbacks(lostWindow)
        handler.removeCallbacks(retryControls)
        handler.removeCallbacks(signInTimeout)
        signInDeparture = null
        accountScreen = null
        speech?.cancel()
        speech = null
        windowContent?.let { content ->
            val manager = getSystemService(WindowManager::class.java)
            if (removeImmediately) manager.removeViewImmediate(content) else manager.removeView(content)
        }
        windowContent = null
        screen = null
        model = null
        stagedDictation = null
        dictation = null
        acceptWhenRecordingStarts = false
        voiceEndedRequested = false
        voiceStartRequested = false
        deferredAction = null
        voiceControl = null
        triedDismissRecording = false
        resumeCallAfterDictation = false
        voiceAnchor = null
        wasGrok = false
        enteredChat = false
    }

    private class VoiceControls(nodes: List<AccessibilityNodeInfo>) {
        val end = nodes.control("end call", "end voice call", "end voice chat", "hang up", "raccrocher")
        private val unmute = nodes.control("unmute microphone", "unmute mic", "unmute")
        private val mute = nodes.control("mute microphone", "mute mic", "mute")
        val microphone = unmute ?: mute
        val muted = microphone?.let { unmute != null }
        private val speakerOff = nodes.control("turn speaker off", "disable speaker", "mute speaker")
        private val speakerOn = nodes.control("turn speaker on", "enable speaker", "unmute speaker")
        val output = speakerOff ?: speakerOn
        val speaker = output?.let { speakerOff != null }
    }

    companion object {
        var connected: ProbeService? = null
            private set

        private val navigation = setOf(GrokAction.HISTORY, GrokAction.SEARCH, GrokAction.ACCOUNT, GrokAction.SETTINGS)
        private val voicePhaseLabels = setOf("connecting", "reconnecting", "speaking", "thinking", "listening")

        /** How long later bubbles to a question are followed after the last new text. */
        private const val FOLLOW_UP_MS = 90_000L
        /** Catch-up on reopening only for a question asked less than this long ago. */
        private const val CATCH_UP_WINDOW_MS = 15 * 60_000L
    }
}
