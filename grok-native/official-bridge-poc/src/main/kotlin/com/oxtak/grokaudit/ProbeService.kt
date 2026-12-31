package com.oxtak.grokaudit

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.SpeechRecognizer
import android.view.View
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
    private var accountRequested = false
    private var signInHandoff: SignInHandoff? = null
    private var accountRecovery: AccountRecovery? = null
    private var unconfirmedLogout: AccountRecovery? = null
    private var accountRead: GrokAccountRead? = null
    private var grokUpdate: GrokUpdateWait? = null
    private var blockingDialogWait: BlockingDialogWait? = null
    private var unexpectedScreenSince = 0L
    private var speech: SpeechInput? = null
    private var pending: GrokAction? = null
    private var prompt: OutgoingPrompt? = null
    private var promptFilled = false
    private var rowsBeforeEditing = emptyList<BotMessageRow>()
    private var replyReceipt: ReplyReceipt? = null
    private var stagedDictation: String? = null
    /** Set by openFromWatchface: Grok Bot's field still has to be emptied (see clearLeftover). */
    private var clearLeftoverDraft = false
    /** After the first reply settles, keeps following the same question for later bubbles (see followReplies). */
    private var followUp: ReplyReceipt? = null
    private var voiceEndedRequested = false
    private var voiceStartRequested = false
    private var triedDismissRecording = false
    private var resumeCallAfterDictation = false
    private var retriedLiveUpdates = false
    private val draftRecovery by lazy { getSharedPreferences("composer_recovery", MODE_PRIVATE) }
    private var dictation: BotDictation? = null
    private var acceptWhenRecordingStarts = false
    private var enteredChat = false
    /** The bot chosen in [BotPicker] for this opening; null until chosen (or when the account has one bot). */
    private var botChoice: String? = null
    private var botPicker: BotPicker? = null
    private var botListSeen: Pair<List<GrokBot>, Long>? = null
    private var openedFromWatchface = false
    private var botListRequestedAt = 0L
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
        updateSignInWindow()
        val phase = signInHandoff?.phase
        if (phase != null && phase != SignInPhase.BROWSING &&
            observeGrokInterruption(grokNodes(botRoot(), includeTranscript = false))) {
            waitForSignIn(1_000)
            return@Runnable
        }
        if ((phase == SignInPhase.PREPARING || phase == SignInPhase.RETURNING) &&
            recoverUnexpectedGrokScreen()) return@Runnable
        when (phase) {
            SignInPhase.PREPARING -> showAccount(loginNotice = "Grok Bot isn’t ready to log in.")
            SignInPhase.OPENING_BROWSER -> showAccount(loginNotice = "The browser didn’t open.")
            SignInPhase.RESUMING -> showAccount(loginNotice = "Couldn’t return to Grok Bot.")
            SignInPhase.RETURNING -> if (signInHandoff?.browserCompleted == true) {
                showAccount(loginNotice = "Grok Bot hasn’t confirmed login.")
            } else {
                showAccount(AccountActivity.INCOMPLETE_LOGIN)
            }
            else -> Unit
        }
    }
    private val accountRecoveryTimeout = Runnable {
        val recovery = accountRecovery ?: return@Runnable
        val nodes = grokNodes(botRoot(), includeTranscript = false)
        if (observeGrokInterruption(nodes)) return@Runnable
        val signedOut = if (recovery.userRequested) nodes.confirmsSignOut()
        else nodes.composer() == null && nodes.showsLoginPage()
        if (signedOut) {
            showSignedOutAccount(recovery)
        } else if (recovery.userRequested) {
            accountRecovery = null
            unconfirmedLogout = recovery.apply {
                backAttempts = 0
                nextBackAt = 0L
            }
            handler.removeCallbacks(retryControls)
            screen?.showLogoutFailure()
        } else if (recovery.subscriptionRequired) {
            showAccount(error = "Subscription required.\nSign-out unconfirmed.")
        } else {
            showAccount(loginNotice = "Grok Bot didn’t confirm sign-out.")
        }
    }
    private val lostWindow = Runnable {
        if (accountRequested || signInHandoff != null || accountRecovery != null ||
            watchUnavailable() || botRoot() != null) return@Runnable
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
        if (observeGrokInterruption(grokNodes(botRoot(), includeTranscript = false))) {
            if (pending != null || replyReceipt != null || dictation != null ||
                voiceStartRequested || voiceEndedRequested) deadline(1_000)
            return@Runnable
        }
        if (pending == GrokAction.ENTER) {
            readBot()
            if (pending == GrokAction.ENTER) {
                if (unconfirmedLogout != null) {
                    resetCommand()
                    state.notice = "Grok Bot didn’t confirm sign-out."
                    state.changed()
                } else if (clearLeftoverDraft) {
                    val cover = windowContent?.getChildAt(0) as? StartupCover
                    cover?.showFailure(
                        getString(R.string.grok_startup_delayed), getString(R.string.grok_update_back_to_watch),
                        ::returnToWatchFromNotice,
                    )
                    retryControls(500)
                } else if (!recoverUnexpectedGrokScreen()) {
                    showAccount()
                }
            }
            return@Runnable
        }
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
            prompt?.dictated == true -> "Grok Bot didn’t send your voice message. Tap the microphone to retry."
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
            if (intent.action != Intent.ACTION_SCREEN_OFF || windowContent == null ||
                accountRequested || signInHandoff != null || accountRecovery != null ||
                model?.accountLoading == true || blockingDialogWait?.stalled == false ||
                pending == GrokAction.ENTER) return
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

    fun prepare(fromWatchface: Boolean = false): Boolean {
        if (!fromWatchface) {
            if (accountRequested || signInHandoff != null || accountRecovery != null) return false
            if (windowContent != null) return true
        }
        release()
        model = Conversation().apply {
            if (!fromWatchface) draft = draftRecovery.getString("draft", "").orEmpty()
        }
        if (!fromWatchface) stagedDictation = draftRecovery.getString("native_dictation", null)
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
        clearLeftoverDraft = fromWatchface
        openedFromWatchface = fromWatchface
        if (fromWatchface) draftRecovery.edit().remove("draft").remove("native_dictation").apply()
        pending = GrokAction.ENTER
        // From the watch face Grok Bot may have to start cold (about 10 s before its first screen),
        // then go back to its bot list.
        deadline(if (fromWatchface) 30_000 else 18_000)
        return true
    }

    fun warmGrok(snapshot: ByteArray, finished: (Boolean) -> Unit) {
        if (windowContent != null) finished(false) else bootWarmup.start(snapshot, finished)
    }

    fun openFromWatchface(): Boolean {
        if (watchUnavailable()) return false
        val intent = grokLaunchIntent(restart = true) ?: return false
        if (!prepare(fromWatchface = true)) return false
        val cover = windowContent ?: return false
        // Give the opaque cover a frame before creating a new Grok task.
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
        if (signInHandoff != null) {
            when (event.eventType) {
                AccessibilityEvent.TYPE_WINDOWS_CHANGED -> updateSignInWindow()
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                    updateSignInWindow(event.packageName?.toString())
            }
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            val changedApp = event.packageName?.toString()
            if (changedApp == PLAY_STORE) {
                queue()
                return
            }
            if (changedApp != GROK) {
                val handoff = signInHandoff
                if (handoff?.phase == SignInPhase.BROWSING && changedApp in handoff.browsers) queue()
                return
            }
            if (pending == null && replyReceipt == null && followUp == null && state.voice == null &&
                dictation == null && signInHandoff == null && accountRecovery == null && unconfirmedLogout == null &&
                accountRead == null && grokUpdate == null && blockingDialogWait == null &&
                event.contentChangeTypes and (AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE or
                    AccessibilityEvent.CONTENT_CHANGE_TYPE_TEXT) == 0) return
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
        if (accountRequested) return
        updateSignInWindow()
        val handoff = signInHandoff
        if (handoff?.phase == SignInPhase.BROWSING) {
            checkBrowserCompletion(handoff)
            return
        }
        val root = botRoot()
        val needsTranscript = replyReceipt != null || followUp != null || state.voice != null ||
            pending == GrokAction.SEND || pending == GrokAction.SEARCH_RESULT
        val nodes = grokNodes(root, includeTranscript = needsTranscript)
        if (observeGrokInterruption(nodes)) return
        if (root == null) {
            if (!watchUnavailable()) {
                if (handoff != null || accountRecovery != null) {
                    retryControls(150)
                    return
                }
                val foreground = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    ?.root?.packageName?.toString()
                if (accountRead != null && (foreground == null || foreground == GROK)) {
                    advanceAccountRead(state, emptyList(), signedOut = false)
                    return
                }
                if (wasGrok && pending == null && (foreground == null || foreground == GROK)) {
                    if (unconfirmedLogout != null) return
                    if (unexpectedScreenTimedOut()) showAccount(loginNotice = "Grok Bot did not respond.")
                    else retryControls(500)
                    return
                }
                expireVoiceControl(state)
                if (wasGrok && !handler.hasCallbacks(lostWindow)) handler.postDelayed(lostWindow, 900)
                if (pending != null || replyReceipt != null || voiceControl != null || dictation?.keep != null) {
                    retryControls(170)
                }
            }
            unexpectedScreenSince = 0L
            return
        }
        handler.removeCallbacks(lostWindow)
        wasGrok = true
        val composer = nodes.composer()
        val waitingForBrowser = handoff != null &&
            nodes.any { node -> node.labels.any { it.startsWith("waiting for browser") } }
        val signedOut = composer == null && (waitingForBrowser || nodes.showsLoginPage())
        val chatAvailable = composer != null || nodes.hasHomeControls()
        if (accountRead != null) {
            advanceAccountRead(state, nodes, signedOut = nodes.confirmsSignOut())
            return
        }
        // After a timeout, observe the actual result and allow only navigation back to chat.
        unconfirmedLogout?.let { recovery ->
            if (nodes.confirmsSignOut()) {
                showSignedOutAccount(recovery)
                return
            }
            if (screen?.showingLogoutConfirmation == true) return
            if (!chatAvailable) {
                val controls = accountNodes(root, nodes)
                if (backTowardAccountControls(recovery, controls, cancelDialog = true)) retryControls(900)
                return
            }
            unconfirmedLogout = null
            if (signedOut) return
        }
        if (accountRecovery == null && !signedOut && screen?.showingLogoutConfirmation == true) return
        if (accountRecovery == null && handoff == null && !chatAvailable && nodes.showsAccountSheet()) {
            nodes.nativeAccountControl("close", "fermer").press()
            retryControls(550)
            return
        }
        if (accountRecovery == null && !signedOut && !chatAvailable &&
            nodes.showsGrokSubscriptionScreen()) {
            startAccountRecovery(subscriptionRequired = true)
        }
        accountRecovery?.let { recovery ->
            if (!recovery.userRequested && chatAvailable &&
                recovery.phase == RecoveryPhase.FIND_ACTION && recovery.backAttempts == 0) {
                accountRecovery = null
                handler.removeCallbacks(accountRecoveryTimeout)
                pending = GrokAction.ENTER
                deadline(18_000)
            } else {
                val signOutConfirmed = if (recovery.userRequested) nodes.confirmsSignOut() else signedOut
                continueAccountRecovery(recovery, accountNodes(root, nodes), signOutConfirmed)
                return
            }
        }
        val unexpectedIdleScreen = !signedOut && !chatAvailable && nodes.size > 1 &&
            handoff == null && pending == null && replyReceipt == null && dictation == null &&
            state.voice == null && voiceControl == null
        if (unexpectedIdleScreen) {
            if (unexpectedScreenTimedOut()) {
                if (!recoverUnexpectedGrokScreen()) retryControls(500)
            } else {
                retryControls(500)
            }
            return
        }
        unexpectedScreenSince = 0L
        if (handoff != null) {
            if (signedOut || !chatAvailable) {
                continueSignIn(handoff, nodes, signedOut, waitingForBrowser)
                return
            }
            if (handoff.phase != SignInPhase.PREPARING) {
                showAccount(loginSucceeded = true)
                return
            }
            endSignInHandoff()
            pending = GrokAction.ENTER
            deadline(18_000)
        } else if (signedOut) {
            showAccount()
            return
        }
        botPicker?.let { picker -> refreshBotPicker(picker, root) }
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
                    if (leaveChatForBotList(nodes)) {
                        retryControls(200)
                    } else {
                        clearLeftover(composer)
                        pending = null
                        handler.removeCallbacks(timedOut)
                        attach()
                    }
                } else {
                    enterBotChat(root)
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
        val outgoing = prompt ?: return
        val question = outgoing.text
        if (input == null) {
            ensureChat(nodes)
            retryControls(170)
            return
        }
        if (!promptFilled) {
            val existing = input.readDraft()
            if (!input.isShowingHintText && existing.isNotBlank() && existing != question && existing != stagedDictation) {
                return fail(
                    if (outgoing.dictated) "Grok Bot already has another draft. The voice message wasn’t sent."
                    else "Grok Bot already has another draft. Your message is still here.",
                )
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
        rowsBeforeEditing = emptyList()
        pending = null
        prompt = null
        promptFilled = false
        stagedDictation = null
        state.draft = ""
        draftRecovery.edit().remove("draft").remove("native_dictation").apply()
        state.showHome = false
        state.add(Message(if (outgoing.dictated) "Voice message" else question, fromUser = true))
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
        receipt.read(nodes.visibleBotRows(), draftCleared, atLiveEnd, now)?.let { state.showReplies(it) }
        if (receipt.displayed != null && draftCleared && now - receipt.updatedAt >= 1800 &&
            nodes.control("start voice chat", "start dictation") != null) {
            finishReply(state)
        }
    }

    /**
     * After the first reply settled (the user can act again), keeps following the same question: Grok Bot
     * may think, then send another bubble. Stops [FOLLOW_UP_MS] after the last new text, or as soon as the
     * user sends, calls or leaves.
     */
    private fun followReplies(nodes: List<AccessibilityNodeInfo>, receipt: ReplyReceipt) {
        val state = model ?: return
        val now = SystemClock.uptimeMillis()
        if (now - receipt.updatedAt > FOLLOW_UP_MS) {
            followUp = null
            return
        }
        val jump = nodes.jumpToLatest()
        if (jump != null && receipt.followLatest(now) { jump.press() }) {
            retryControls(240)
            return
        }
        val atLiveEnd = jump == null && nodes.any { it.shortId == "virtual-leading-accessory" }
        receipt.read(nodes.visibleBotRows(), draftCleared = true, atLiveEnd, now)?.let { state.showReplies(it) }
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
        val cover = StartupCover(this).apply { isClickable = true }
        host.addView(cover, android.widget.FrameLayout.LayoutParams(-1, -1))
    }

    private fun List<AccessibilityNodeInfo>.signInControl() =
        firstNotNullOfOrNull { node ->
            val id = node.shortId
            if (id?.startsWith("signed-out-cover-") == true &&
                (id.contains("sign-in") || id.contains("log-in") || id.contains("login"))) {
                node.clickableAncestor()
            } else null
        } ?: nativeAccountControl("sign in", "log in", "se connecter", "sign in to grok bot",
            "sign in or sign up", "sign in or create an account", "log in or sign up",
            "se connecter ou s’inscrire", "se connecter ou s'inscrire", "iniciar sesión", "anmelden",
            "entrar", "accedi", "ログイン", "登录", "登入", "로그인") ?: loginCoverAction()

    private fun List<AccessibilityNodeInfo>.hasLoginCover(): Boolean =
        any { it.shortId?.startsWith("signed-out-cover-") == true }

    private fun List<AccessibilityNodeInfo>.loginCoverAction(): AccessibilityNodeInfo? {
        if (!hasLoginCover()) return null
        return asSequence().filter { node ->
            if (!node.isEnabled || !node.isClickable) return@filter false
            val ids = generateSequence(node) { it.parent }.take(10).mapNotNull { it.shortId }.toSet()
            "blocking-action-band-row" in ids && "grok-bot-terms-notice" !in ids
        }.distinct().singleOrNull()
    }

    private fun List<AccessibilityNodeInfo>.showsLoginPage(): Boolean =
        hasLoginCover() || signInControl() != null

    private fun List<AccessibilityNodeInfo>.hasHomeControls(): Boolean =
        showsBotList() || control("start voice chat", "start dictation") != null

    private fun List<AccessibilityNodeInfo>.confirmsSignOut(): Boolean =
        composer() == null && !hasHomeControls() && showsLoginPage()

    private fun observeGrokInterruption(nodes: List<AccessibilityNodeInfo>): Boolean =
        observeGrokUpdate(nodes) || observeBlockingDialog(nodes)

    private fun observeBlockingDialog(nodes: List<AccessibilityNodeInfo>): Boolean {
        val state = model ?: return false
        val host = windowContent ?: return false
        if (watchUnavailable()) return blockingDialogWait != null
        val dialog = nodes.grokBlockingDialog()
        if (dialog == null && blockingDialogWait == null) return false

        val foreground = windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
        }?.root?.packageName?.toString()
        if (foreground != null && foreground != GROK) {
            clearBlockingDialogWait()
            return false
        }
        if (dialog == null && nodes.confirmsSignOut()) {
            clearBlockingDialogWait()
            return false
        }

        val now = SystemClock.uptimeMillis()
        val waiting = blockingDialogWait ?: BlockingDialogWait(GrokBlockingRecovery(now)).also {
            blockingDialogWait = it
            handler.removeCallbacks(accountRecoveryTimeout)
            if (accountRecovery?.userRequested == true) screen?.showLogoutFailure()
            accountRecovery = null
            if (dialog?.transcriptionFailed == true) {
                val message = getString(R.string.grok_transcription_failed)
                if (!interruptNativeDictation(state, message)) {
                    state.notice = message
                    state.changed()
                }
            }
        }
        unexpectedScreenSince = 0L
        wasGrok = true
        handler.removeCallbacks(lostWindow)

        val root = botRoot()
        val homeChat = nodes.showsBotList() && chosenBotName(root) != null
        val chatReady = (nodes.composer() != null || nodes.control("start voice chat", "start dictation") != null) &&
            nodes.stopDictating() == null
        when (waiting.recovery.nextStep(now, dialog != null, dialog?.ok != null, chatReady, homeChat)) {
            GrokBlockingStep.DISMISS -> dialog?.ok.press()
            GrokBlockingStep.OPEN_CHAT -> openChosenBot(root)
            GrokBlockingStep.REOPEN -> reopenGrokAfterDialog(host, waiting, state)
            GrokBlockingStep.RESUMED -> {
                clearBlockingDialogWait()
                if (screen == null && pending == null && signInHandoff == null && accountRead == null) {
                    pending = GrokAction.ENTER
                    deadline(18_000)
                }
                return false
            }
            GrokBlockingStep.STALLED -> showDialogRecoveryFailure(host, waiting)
            GrokBlockingStep.WAIT -> Unit
        }
        if (!waiting.stalled) retryControls(250)
        return true
    }

    private fun reopenGrokAfterDialog(
        host: android.widget.FrameLayout,
        waiting: BlockingDialogWait,
        state: Conversation,
    ) {
        val launch = grokLaunchIntent(restart = true)
        if (launch == null) {
            showDialogRecoveryFailure(host, waiting)
            return
        }
        interruptNativeDictation(state, getString(R.string.grok_transcription_failed))
        resetCommand()
        followUp = null
        voiceControl = null
        voiceStartRequested = false
        voiceEndedRequested = false
        state.voice = null
        state.changed()
        val cover = blockingDialogCover(host, waiting)
        cover.showConnecting(getString(R.string.grok_dialog_reopening))
        // Recreate Grok Bot’s activity stack while the opaque Oxtak cover is already drawn.
        cover.postOnAnimation {
            cover.postOnAnimation reopen@{
                if (blockingDialogWait !== waiting || windowContent !== host) return@reopen
                if (openGrok(launch)) queue(interactive = true)
                else showDialogRecoveryFailure(host, waiting)
            }
        }
    }

    private fun interruptNativeDictation(state: Conversation, notice: String): Boolean {
        if (dictation == null && pending != GrokAction.DICTATE) return false
        dictation?.let { capture -> state.draft = capture.oxtakDraft }
        deferredAction = null
        resumeCallAfterDictation = false
        finishDictation(state, notice)
        return true
    }

    private fun blockingDialogCover(host: android.widget.FrameLayout, waiting: BlockingDialogWait): StartupCover =
        waiting.cover ?: StartupCover(this).apply {
            isClickable = true
            host.addView(this, android.widget.FrameLayout.LayoutParams(-1, -1))
            waiting.cover = this
        }

    private fun showDialogRecoveryFailure(host: android.widget.FrameLayout, waiting: BlockingDialogWait) {
        if (waiting.stalled) return
        waiting.stalled = true
        blockingDialogCover(host, waiting).showFailure(
            getString(R.string.grok_dialog_reopen_failed), getString(R.string.grok_update_back_to_watch),
            ::returnToWatchFromNotice,
        )
    }

    private fun clearBlockingDialogWait() {
        blockingDialogWait?.cover?.let { (it.parent as? android.widget.FrameLayout)?.removeView(it) }
        blockingDialogWait = null
        unexpectedScreenSince = 0L
    }

    private class BlockingDialogWait(val recovery: GrokBlockingRecovery) {
        var cover: StartupCover? = null
        var stalled = false
    }

    private fun observeGrokUpdate(nodes: List<AccessibilityNodeInfo>): Boolean {
        val host = windowContent ?: return false
        if (watchUnavailable()) return grokUpdate != null
        val activeRoot = rootInActiveWindow
        val activePackage = activeRoot?.packageName?.toString()
        val prompt = nodes.grokUpdatePrompt() ?: if (activePackage == PLAY_STORE &&
            (wasGrok || pending == GrokAction.ENTER || grokUpdate != null)) {
            appNodes(activeRoot, PLAY_STORE).grokUpdatePrompt(PLAY_STORE)
        } else null
        val now = SystemClock.uptimeMillis()

        if (prompt == null) {
            val waiting = grokUpdate ?: return false
            val foreground = windows.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
            }?.root?.packageName?.toString()
            if (foreground != null && foreground != GROK && foreground != PLAY_STORE) {
                clearGrokUpdate()
                return false
            }
            val composer = nodes.composer()
            val home = nodes.hasHomeControls()
            if (foreground != PLAY_STORE && now - waiting.lastSeenAt >= 350 &&
                (composer != null || home || nodes.showsLoginPage() || nodes.showsAccountSheet())) {
                clearGrokUpdate()
                if (pending == GrokAction.ENTER) enteredChat = false
                if (composer == null && home && pending == null && signInHandoff == null &&
                    accountRead == null && model?.voice == null) {
                    enteredChat = false
                    pending = GrokAction.ENTER
                    deadline(18_000)
                }
                return false
            }
            if (now - waiting.lastSeenAt >= 2_000 && waiting.notice == null) {
                showGrokUpdateNotice(host, waiting, getString(R.string.grok_update_not_resumed))
            }
            retryControls(350)
            return true
        }

        val waiting = grokUpdate ?: GrokUpdateWait(now).also {
            grokUpdate = it
            handler.removeCallbacks(accountRecoveryTimeout)
            val recovery = accountRecovery
            accountRecovery = null
            if (recovery?.userRequested == true) screen?.showLogoutFailure()
            else if (recovery != null && screen == null) {
                enteredChat = false
                pending = GrokAction.ENTER
                deadline(18_000)
            }
        }
        waiting.lastSeenAt = now
        unexpectedScreenSince = 0L
        wasGrok = true
        handler.removeCallbacks(lostWindow)
        val later = prompt.later
        if (later != null && waiting.dismissAttempts < 2 && now >= waiting.nextDismissAt) {
            waiting.dismissAttempts++
            waiting.nextDismissAt = now + 1_200
            later.press()
        }
        if (later == null && now - waiting.startedAt >= 650 && now >= waiting.nextDismissAt) {
            showGrokUpdateNotice(host, waiting, getString(R.string.grok_update_required))
        } else if (later != null && waiting.dismissAttempts >= 2 && now >= waiting.nextDismissAt) {
            showGrokUpdateNotice(host, waiting, getString(R.string.grok_update_not_dismissed))
        }
        retryControls(if (waiting.notice != null) 1_000 else 250)
        return true
    }

    private fun showGrokUpdateNotice(
        host: android.widget.FrameLayout,
        waiting: GrokUpdateWait,
        message: String,
    ) {
        if (waiting.message == message) return
        val cover = waiting.notice ?: StartupCover(this).apply {
            isClickable = true
            host.addView(this, android.widget.FrameLayout.LayoutParams(-1, -1))
            waiting.notice = this
        }
        waiting.message = message
        cover.showFailure(message, getString(R.string.grok_update_back_to_watch), ::returnToWatchFromNotice)
    }

    private fun returnToWatchFromNotice() {
        if (performGlobalAction(GLOBAL_ACTION_HOME)) {
            endSignInHandoff()
            handler.removeCallbacks(lostWindow)
            handler.postDelayed(lostWindow, 550)
        }
    }

    private fun clearGrokUpdate() {
        grokUpdate?.notice?.let { cover ->
            (cover.parent as? android.widget.FrameLayout)?.removeView(cover)
        }
        grokUpdate = null
        unexpectedScreenSince = 0L
    }

    private class GrokUpdateWait(val startedAt: Long) {
        var lastSeenAt = startedAt
        var nextDismissAt = startedAt
        var dismissAttempts = 0
        var notice: StartupCover? = null
        var message: String? = null
    }

    private fun unexpectedScreenTimedOut(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (unexpectedScreenSince == 0L) unexpectedScreenSince = now
        return now - unexpectedScreenSince >= 5_000
    }

    private fun recoverUnexpectedGrokScreen(): Boolean {
        if (unconfirmedLogout != null) return false
        if (accountRead != null) return true
        val root = botRoot() ?: return false
        val nodes = grokNodes(root, includeTranscript = false)
        if (observeGrokInterruption(nodes)) return true
        if (nodes.showsAccountSheet()) {
            nodes.nativeAccountControl("close", "fermer").press()
            retryControls(550)
            return true
        }
        if (nodes.size <= 1 || nodes.showsLoginPage() || nodes.composer() != null || nodes.hasHomeControls()) {
            return false
        }
        startAccountRecovery(nodes.showsGrokSubscriptionScreen())
        val recovery = accountRecovery ?: return false
        continueAccountRecovery(recovery, accountNodes(root, nodes), signedOut = false)
        return true
    }

    private fun startAccountRecovery(subscriptionRequired: Boolean, userRequested: Boolean = false) {
        val host = windowContent ?: return
        endSignInHandoff()
        resetCommand()
        if (userRequested) {
            followUp = null
        } else {
            speech?.cancel()
            speech = null
            screen = null
            host.visibility = View.VISIBLE
            showStartupCover(host)
            (host.getChildAt(0) as StartupCover).showConnecting("Recovering Grok Bot…")
        }
        accountRecovery = AccountRecovery(subscriptionRequired, userRequested)
        unexpectedScreenSince = 0L
        handler.postDelayed(accountRecoveryTimeout, 12_000)
    }

    private fun accountNodes(
        root: AccessibilityNodeInfo,
        baseNodes: List<AccessibilityNodeInfo>,
    ): List<AccessibilityNodeInfo> {
        // The account menu may appear in a separate native window above the paywall.
        val menuNodes = windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.id != root.windowId }
            .mapNotNull { it.root }
            .flatMap { grokNodes(it, includeTranscript = false).asSequence() }
            .toList()
        return menuNodes + baseNodes
    }

    private fun continueAccountRecovery(
        recovery: AccountRecovery,
        nodes: List<AccessibilityNodeInfo>,
        signedOut: Boolean,
    ) {
        if (signedOut) {
            showSignedOutAccount(recovery)
            return
        }

        when (recovery.phase) {
            RecoveryPhase.FIND_ACTION -> when {
                nodes.confirmSubscriptionAccountSwitch().press() || nodes.confirmSignOutControl().press() ->
                    waitForSignedOutScreen(recovery)
                nodes.signOutMenuControl().press() -> recovery.phase = RecoveryPhase.SIGNING_OUT
                nodes.switchSubscriptionAccountControl().press() -> recovery.phase = RecoveryPhase.SWITCHING_ACCOUNT
                nodes.openSubscriptionAccountMenu() ||
                    nodes.accountMenuControl().press() -> recovery.phase = RecoveryPhase.ACCOUNT_MENU
                nodes.settingsControl().press() -> recovery.phase = RecoveryPhase.SETTINGS
                else -> backTowardAccountControls(recovery, nodes)
            }
            RecoveryPhase.ACCOUNT_MENU -> when {
                nodes.signOutMenuControl().press() -> recovery.phase = RecoveryPhase.SIGNING_OUT
                nodes.switchSubscriptionAccountControl().press() -> recovery.phase = RecoveryPhase.SWITCHING_ACCOUNT
                nodes.settingsControl().press() -> recovery.phase = RecoveryPhase.SETTINGS
                recovery.userRequested -> scrollAccountSheet(recovery, nodes)
            }
            RecoveryPhase.SETTINGS -> when {
                nodes.signOutMenuControl().press() -> recovery.phase = RecoveryPhase.SIGNING_OUT
                nodes.nativeAccountControl("account", "my account", "compte", "mon compte").press() ->
                    recovery.phase = RecoveryPhase.ACCOUNT_DETAILS
            }
            RecoveryPhase.ACCOUNT_DETAILS -> {
                if (nodes.signOutMenuControl().press()) recovery.phase = RecoveryPhase.SIGNING_OUT
            }
            RecoveryPhase.SIGNING_OUT -> {
                if (nodes.confirmSignOutControl().press()) waitForSignedOutScreen(recovery)
            }
            RecoveryPhase.SWITCHING_ACCOUNT -> {
                if (nodes.confirmSubscriptionAccountSwitch().press()) waitForSignedOutScreen(recovery)
            }
            RecoveryPhase.WAITING_FOR_SIGN_OUT -> Unit
        }
        retryControls(200)
    }

    private fun scrollAccountSheet(recovery: AccountRecovery, nodes: List<AccessibilityNodeInfo>) {
        val now = SystemClock.uptimeMillis()
        if (recovery.accountScrollAttempts >= 6 || now < recovery.nextAccountScrollAt) return
        val scroll = nodes.accountScroller()?.takeIf { it.isScrollable } ?: return
        recovery.accountScrollAttempts++
        recovery.nextAccountScrollAt = now + 600
        scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    private fun List<AccessibilityNodeInfo>.settingsControl() =
        nativeAccountControl("settings", "open settings", "account settings", "paramètres", "ajustes", "einstellungen")

    private fun backTowardAccountControls(
        recovery: AccountRecovery,
        nodes: List<AccessibilityNodeInfo>,
        cancelDialog: Boolean = false,
    ): Boolean {
        val now = SystemClock.uptimeMillis()
        if (recovery.subscriptionRequired || recovery.backAttempts >= 3 || now < recovery.nextBackAt) return false
        if ((cancelDialog && nodes.nativeAccountControl("cancel", "annuler").press()) ||
            nodes.nativeAccountControl("back", "go back", "close", "retour", "fermer").press()) {
            recovery.backAttempts++
            recovery.nextBackAt = now + 900
            return true
        }

        if (recovery.userRequested) return false
        val foreground = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?.root?.packageName?.toString()
        if (foreground != GROK || recovery.usedSystemBack) return false
        recovery.usedSystemBack = true
        if (!performGlobalAction(GLOBAL_ACTION_BACK)) return false
        recovery.backAttempts++
        recovery.nextBackAt = now + 900
        return true
    }

    private fun showSignedOutAccount(recovery: AccountRecovery) {
        when {
            recovery.userRequested -> {
                draftRecovery.edit().remove("draft").remove("native_dictation").apply()
                showAccount()
            }
            recovery.subscriptionRequired -> showAccount(error = "Subscription required.")
            else -> showAccount(loginNotice = "Grok Bot signed out.")
        }
    }

    private fun waitForSignedOutScreen(recovery: AccountRecovery) {
        recovery.phase = RecoveryPhase.WAITING_FOR_SIGN_OUT
        handler.removeCallbacks(accountRecoveryTimeout)
        handler.postDelayed(accountRecoveryTimeout, 12_000)
    }

    private fun showAccount(
        error: String? = null,
        loginSucceeded: Boolean = false,
        loginNotice: String? = null,
    ) {
        if (accountRequested) return
        val host = windowContent ?: return
        endSignInHandoff()
        handler.removeCallbacks(accountRecoveryTimeout)
        accountRecovery = null
        unconfirmedLogout = null
        unexpectedScreenSince = 0L
        resetCommand()
        handler.removeCallbacks(lostWindow)
        handler.removeCallbacks(retryControls)
        speech?.cancel()
        speech = null
        screen = null
        host.visibility = View.VISIBLE
        showStartupCover(host)
        // Release the cover only after the real Oxtak window has drawn.
        accountRequested = true
        if (!openGrok(AccountActivity.intent(this, error, loginSucceeded, loginNotice))) {
            (host.getChildAt(0) as StartupCover)
                .showFailure("Couldn’t open your Oxtak account.", "Try again") {
                    accountRequested = false
                    showAccount(error, loginSucceeded, loginNotice)
                }
        }
    }

    fun accountVisible(): Boolean {
        val returnedFromBrowser = !accountRequested && signInHandoff?.phase == SignInPhase.BROWSING
        if (accountRequested || returnedFromBrowser) release(removeImmediately = true)
        return returnedFromBrowser
    }

    fun openOfficialSignIn(): String? {
        if (signInHandoff != null) return null
        val browse = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val browsers = packageManager.queryIntentActivities(browse, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
            .filterNot { it == GROK || it == packageName || it == "android" }
            .toSet()
        if (browsers.isEmpty()) return "A web browser is required to sign in."
        val launch = packageManager.getLaunchIntentForPackage(GROK)
            ?.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION) ?: return "Grok Bot sign-in is unavailable."
        if (!prepare()) return "Oxtak couldn’t start the login."
        val cover = windowContent ?: return "Oxtak couldn’t start the login."
        (cover.getChildAt(0) as? StartupCover)?.showConnecting("Opening login…")

        resetCommand()
        handler.removeCallbacks(lostWindow)
        val handoff = SignInHandoff(browsers)
        signInHandoff = handoff
        waitForSignIn(25_000)
        cover.postOnAnimation {
            cover.postOnAnimation launch@{
                if (signInHandoff !== handoff) return@launch
                if (openGrok(launch)) queue(interactive = true)
                else showAccount("Grok Bot couldn’t start the login.")
            }
        }
        return null
    }

    private fun checkBrowserCompletion(handoff: SignInHandoff) {
        if (watchUnavailable()) return
        val browserRoot = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?.root ?: return
        if (browserRoot.packageName?.toString() !in handoff.browsers) return
        if (!browserRoot.showsGrokBotLoginCompletion()) {
            retryControls(1_000)
            return
        }

        val launch = packageManager.getLaunchIntentForPackage(GROK)
            ?.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val cover = windowContent
        if (launch == null || cover == null) {
            showAccount("Oxtak couldn’t return to Grok Bot.")
            return
        }

        // The provider asks the user to return to Grok Bot after browser completion.
        // Keep the Oxtak cover in place while the native app verifies its own session.
        handoff.browserCompleted = true
        handoff.phase = SignInPhase.RESUMING
        cover.visibility = View.VISIBLE
        (cover.getChildAt(0) as? StartupCover)?.showConnecting("Checking login…")
        // Right after the login Grok Bot is busy (seen on the watch: more than 12 s before its window
        // drew), so it gets as long as the next step.
        waitForSignIn(30_000)
        cover.postOnAnimation {
            cover.postOnAnimation resume@{
                if (signInHandoff !== handoff || handoff.phase != SignInPhase.RESUMING) return@resume
                if (openGrok(launch)) queue(interactive = true)
                else showAccount("Oxtak couldn’t return to Grok Bot.")
            }
        }
    }

    private fun updateSignInWindow(windowChangedTo: String? = null) {
        val handoff = signInHandoff ?: return
        if (handoff.phase == SignInPhase.PREPARING) return
        val foreground = windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }?.root?.packageName?.toString() ?: windowChangedTo

        val returning = handoff.phase == SignInPhase.BROWSING || handoff.phase == SignInPhase.RESUMING
        // Once Oxtak has relaunched Grok Bot after the browser, Grok Bot's own window event is enough:
        // the browser can stay first in the window list until Grok Bot has drawn its window.
        val grokBack = foreground == GROK || (handoff.phase == SignInPhase.RESUMING && windowChangedTo == GROK)
        if (returning && grokBack) {
            windowContent?.visibility = View.VISIBLE
            handoff.phase = SignInPhase.RETURNING
            handoff.checkSignedOutAt = SystemClock.uptimeMillis() + 2_000
            (windowContent?.getChildAt(0) as? StartupCover)?.showConnecting("Checking login…")
            waitForSignIn(if (handoff.browserCompleted) 30_000 else 20_000)
            queue(interactive = true)
        } else if (foreground in handoff.browsers && handoff.phase != SignInPhase.RESUMING) {
            handoff.phase = SignInPhase.BROWSING
            handler.removeCallbacks(signInTimeout)
            windowContent?.visibility = View.INVISIBLE
        }
    }

    private fun continueSignIn(
        handoff: SignInHandoff,
        nodes: List<AccessibilityNodeInfo>,
        signedOut: Boolean,
        waitingForBrowser: Boolean,
    ) {
        when (handoff.phase) {
            SignInPhase.PREPARING -> {
                // The native launch keeps the official OAuth callback tied to Grok Bot.
                if (waitingForBrowser) {
                    if (!handoff.resetPreviousRequest) {
                        handoff.resetPreviousRequest = nodes.control("cancel").press()
                    }
                } else if (nodes.signInControl().press()) {
                    handoff.phase = SignInPhase.OPENING_BROWSER
                    // The native request and browser launch can take a separate network round trip.
                    waitForSignIn(45_000)
                    queue(interactive = true)
                    return
                }
            }
            SignInPhase.RETURNING -> {
                if (signedOut && !waitingForBrowser && !handoff.browserCompleted &&
                    SystemClock.uptimeMillis() >= handoff.checkSignedOutAt) {
                    showAccount(AccountActivity.INCOMPLETE_LOGIN)
                    return
                }
            }
            SignInPhase.OPENING_BROWSER, SignInPhase.BROWSING, SignInPhase.RESUMING -> return
        }
        retryControls(150)
    }

    private fun waitForSignIn(delayMillis: Long) {
        handler.removeCallbacks(signInTimeout)
        handler.postDelayed(signInTimeout, delayMillis)
    }

    private fun endSignInHandoff() {
        if (signInHandoff == null) return
        signInHandoff = null
        handler.removeCallbacks(signInTimeout)
        windowContent?.visibility = View.VISIBLE
    }

    private enum class RecoveryPhase {
        FIND_ACTION, ACCOUNT_MENU, SETTINGS, ACCOUNT_DETAILS, SIGNING_OUT, SWITCHING_ACCOUNT, WAITING_FOR_SIGN_OUT,
    }

    private class AccountRecovery(val subscriptionRequired: Boolean, val userRequested: Boolean) {
        var phase = RecoveryPhase.FIND_ACTION
        var backAttempts = 0
        var nextBackAt = 0L
        var usedSystemBack = false
        var accountScrollAttempts = 0
        var nextAccountScrollAt = 0L
    }

    private enum class SignInPhase { PREPARING, OPENING_BROWSER, BROWSING, RESUMING, RETURNING }

    private class SignInHandoff(val browsers: Set<String>) {
        var phase = SignInPhase.PREPARING
        var resetPreviousRequest = false
        var browserCompleted = false
        var checkSignedOutAt = 0L
    }

    private fun attach() {
        if (screen != null || accountRequested) return
        val state = model ?: return
        val host = windowContent ?: return
        val ui = OxtakScreen(this, state, this)
        host.removeAllViews()
        host.addView(ui, android.widget.FrameLayout.LayoutParams(-1, -1))
        botPicker = null
        screen = ui
        speech = SpeechInput(this, state, ui::updateLevel) { message ->
            if (model === state) beginSend(state, message, dictated = true)
        }
    }

    override fun loadAccount() {
        val state = model ?: return
        if (accountRequested || signInHandoff != null || accountRecovery != null || unconfirmedLogout != null ||
            blockingDialogWait != null || pending != null || state.accountLoading ||
            state.voice != null || state.dictating || state.sending || watchUnavailable()) return
        accountRead = GrokAccountRead(SystemClock.uptimeMillis())
        state.accountLoading = true
        screen?.keepScreenOn = true
        state.changed()
        queue(interactive = true)
    }

    private fun advanceAccountRead(state: Conversation, nodes: List<AccessibilityNodeInfo>, signedOut: Boolean) {
        val reading = accountRead ?: return
        if (signedOut) {
            accountRead = null
            showAccount()
            return
        }
        val now = SystemClock.uptimeMillis()
        val restoredChat = reading.advance(nodes, now) { openChosenBot() }
        if (restoredChat || (state.accountLoading && reading.expired(now))) {
            state.accountInfo = reading.info
            state.accountLoading = false
            screen?.keepScreenOn = false
            state.changed()
        }
        if (restoredChat) {
            accountRead = null
            unexpectedScreenSince = 0L
            queue()
        } else if (!reading.expired(now)) {
            retryControls(200)
        }
    }

    override fun logOut(): Boolean {
        val state = model ?: return false
        if (screen?.showingLogoutConfirmation != true || windowContent == null || accountRequested ||
            signInHandoff != null || accountRecovery != null || accountRead != null || blockingDialogWait != null ||
            pending != null || state.sending || state.voice != null || state.dictating || watchUnavailable()) return false
        unconfirmedLogout = null
        startAccountRecovery(subscriptionRequired = false, userRequested = true)
        queue(interactive = true)
        return true
    }

    override fun cancelLogout() {
        if (unconfirmedLogout != null) queue(interactive = true)
    }

    override fun perform(action: GrokAction) {
        val state = model ?: return
        if (state.dictating || accountRead != null || blockingDialogWait != null) return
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
            GrokAction.SEND -> {
                val draft = state.draft.trim().takeIf { it.isNotBlank() } ?: return
                beginSend(state, draft, dictated = false)
            }
            GrokAction.VOICE -> {
                if (pending != null || state.sending ||
                    (state.voice != null && state.voice?.phase != VoicePhase.Unavailable)
                ) return
                followUp = null
                state.notice = null
                retriedLiveUpdates = false
                triedDismissRecording = false
                state.voice = VoiceSession(VoicePhase.Connecting)
                state.voiceMessages = emptyList()
                state.changed()
                pending = action
                deadline(13_000)
                queue(interactive = true)
            }
            else -> Unit
        }
    }

    private fun beginSend(state: Conversation, text: String, dictated: Boolean) {
        if (pending != null || state.sending) return
        followUp = null
        prompt = OutgoingPrompt(text, dictated)
        state.sending = true
        state.notice = null
        retriedLiveUpdates = false
        pending = GrokAction.SEND
        deadline(13_000)
        state.changed()
        queue(interactive = true)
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
        if (blockingDialogWait != null || state.voice != null || state.dictating ||
            deferUntilReady(state, GrokAction.DICTATE) || pending != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            speech?.start()
            return
        }
        state.notice = null
        state.dictating = true
        state.dictationListening = false
        state.dictationReady = false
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
        when {
            dictation != null -> requestEndDictation(keep = false)
            pending == GrokAction.DICTATE -> {
                if (state.savedRecordingPrompt) performGlobalAction(GLOBAL_ACTION_BACK)
                finishDictation(state)
            }
            else -> speech?.cancel()
        }
    }

    override fun sendDictation() {
        val state = model ?: return
        if (!state.dictating || state.finalizingDictation) return
        when {
            dictation != null -> requestEndDictation(keep = true)
            pending == GrokAction.DICTATE -> {
                acceptWhenRecordingStarts = true
                state.finalizingDictation = true
                state.changed()
                queue(interactive = true)
            }
            else -> speech?.send()
        }
    }

    private fun requestEndDictation(keep: Boolean) {
        val state = model ?: return
        val capture = dictation ?: return
        if (capture.keep == false || (keep && capture.keep != null)) return
        capture.keep = keep
        if (!keep) state.dictating = false
        state.finalizingDictation = keep
        state.dictationListening = false
        state.dictationReady = false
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
            } else if (!state.dictationListening) {
                state.dictationListening = true
                state.dictationReady = false
                state.changed()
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
                if (capture.nativeDraft.isEmpty()) {
                    // Grok Bot already owns this text in its editor. Keep it out of Oxtak's visible draft.
                    stagedDictation = result
                } else {
                    input.setDraft(capture.nativeDraft)
                }
                finishDictation(state, message = capture.withTranscription(recognized))
            } else if (capture.keep == true && idle) {
                val now = SystemClock.uptimeMillis()
                if (capture.idleSince == 0L) capture.idleSince = now
                if (now - capture.idleSince >= 750) {
                    state.draft = capture.oxtakDraft
                    finishDictation(state, "No speech was transcribed.")
                }
            } else if (state.dictationListening && idle) {
                state.dictationListening = false
                state.dictationReady = recognized.isNotBlank()
                state.changed()
            }
        }
        if (!capture.wasRecording || capture.keep != null) retryControls(170)
    }

    private fun finishDictation(state: Conversation, notice: String? = null, message: String? = null) {
        dictation = null
        acceptWhenRecordingStarts = false
        state.savedRecordingPrompt = false
        state.dictating = false
        state.dictationListening = false
        state.dictationReady = false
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
        } else if (message != null) {
            beginSend(state, message, dictated = true)
            return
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

    private data class OutgoingPrompt(val text: String, val dictated: Boolean)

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
        if (!nodes.control("close search").press()) openChosenBot()
    }

    /** The bot whose chat Oxtak opens: the one chosen in [BotPicker], else the account's only bot. */
    private fun chosenBotName(root: AccessibilityNodeInfo?): String? =
        botChoice ?: grokBots(root).singleOrNull()?.name

    private fun openChosenBot(root: AccessibilityNodeInfo? = botRoot()): Boolean =
        chosenBotName(root)?.let { openBotChat(root, it) } == true

    /**
     * Grok Bot shows its bot list: opens the chosen bot, or the only one. With several bots and no
     * choice yet, shows [BotPicker] and waits for the user (no timeout while they choose).
     */
    private fun enterBotChat(root: AccessibilityNodeInfo?) {
        if (enteredChat || botPicker != null) return
        val bots = grokBots(root)
        if (botChoice == null) {
            // Act on a list that stayed the same for half a second, not on a list still filling in.
            val now = SystemClock.uptimeMillis()
            val seen = botListSeen
            if (seen == null || seen.first != bots) {
                botListSeen = bots to now
                return
            }
            if (now - seen.second < 500) return
        }
        val name = botChoice ?: bots.singleOrNull()?.name
        if (name != null) {
            botChoice = name
            enteredChat = openBotChat(root, name)
        } else if (bots.size > 1) {
            showBotPicker(bots)
        }
    }

    /**
     * After a cold start Grok Bot can reopen straight in its last chat. From the watch face, with no
     * bot chosen yet, goes back once to Grok Bot's bot list so the user picks the bot ([BotPicker]),
     * and waits up to 2.5 s for that list; without a Back button or a list, keeps the open chat.
     */
    private fun leaveChatForBotList(nodes: List<AccessibilityNodeInfo>): Boolean {
        if (!openedFromWatchface || botChoice != null) return false
        val now = SystemClock.uptimeMillis()
        if (botListRequestedAt == 0L) {
            if (!nodes.control("back", "go back").press()) return false
            botListRequestedAt = now
            return true
        }
        return now - botListRequestedAt < 2_500
    }

    /** Grok Bot can finish drawing its list after the picker opened (e.g. the primary bot's star). */
    private fun refreshBotPicker(picker: BotPicker, root: AccessibilityNodeInfo?) {
        val bots = grokBots(root)
        if (bots.size > 1 && bots != picker.bots) showBotPicker(bots)
    }

    private fun showBotPicker(bots: List<GrokBot>) {
        val host = windowContent ?: return
        pending = null
        handler.removeCallbacks(timedOut)
        val picker = BotPicker(this, bots, ::chooseBot)
        host.removeAllViews()
        host.addView(picker, android.widget.FrameLayout.LayoutParams(-1, -1))
        botPicker = picker
    }

    private fun chooseBot(name: String) {
        val host = windowContent ?: return
        if (botPicker == null || model == null) return
        botPicker = null
        botChoice = name
        enteredChat = false
        showStartupCover(host)
        (host.getChildAt(0) as? StartupCover)?.showConnecting("Opening $name…")
        pending = GrokAction.ENTER
        deadline(18_000)
        queue(interactive = true)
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
            else if (start == null && nativeDraft.isNotBlank() && nativeDraft == stagedDictation) {
                if (input.setDraft("")) stagedDictation = null
            } else if (start == null && nativeDraft.isNotBlank() && state.draft.isBlank()) {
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
        val unsent = prompt?.takeIf { it.dictated }
        if (unsent != null && (promptFilled || stagedDictation != null)) {
            val input = grokNodes(botRoot(), includeTranscript = false).composer()
            val existing = input?.readDraft()
            if (existing != null && ((promptFilled && existing == unsent.text) || existing == stagedDictation)) {
                if (input.setDraft("")) stagedDictation = null
                else stagedDictation = existing
            }
        }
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
        clearSearch()
        handler.removeCallbacks(scan)
        handler.removeCallbacks(lostWindow)
        handler.removeCallbacks(retryControls)
        handler.removeCallbacks(signInTimeout)
        handler.removeCallbacks(accountRecoveryTimeout)
        signInHandoff = null
        accountRecovery = null
        unconfirmedLogout = null
        accountRead = null
        grokUpdate = null
        blockingDialogWait = null
        unexpectedScreenSince = 0L
        accountRequested = false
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
        botChoice = null
        botPicker = null
        botListSeen = null
        openedFromWatchface = false
        botListRequestedAt = 0L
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
    }
}
