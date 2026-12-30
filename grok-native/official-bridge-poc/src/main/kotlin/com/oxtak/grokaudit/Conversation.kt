package com.oxtak.grokaudit

import android.content.Context
import android.content.Intent

internal const val GROK = "ai.x.grok.bot"

internal fun Context.grokLaunchIntent(restart: Boolean): Intent? {
    val intent = packageManager.getLaunchIntentForPackage(GROK) ?: return null
    if (restart) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    return intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
}

internal fun Context.openGrok(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: android.content.ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

internal data class Message(val text: String, val fromUser: Boolean)
internal data class SearchHit(val label: String, val excerpt: String)

internal enum class VoicePhase(val label: String) {
    Connecting("Connecting"), Listening("Listening"), Thinking("Thinking"),
    Speaking("Speaking"), Muted("Muted"), Reconnecting("Reconnecting"), Unavailable("Call couldn’t start"), Unknown("Call open")
}

internal data class VoiceSession(
    val phase: VoicePhase,
    val connectedAt: Long? = null,
    val canEnd: Boolean = false,
    val muted: Boolean? = null,
    val speaker: Boolean? = null,
)

internal class Conversation {
    var draft = ""
    var sending = false
    var showHome = false
    var dictating = false
    var dictationListening = false
    var finalizingDictation = false
    var savedRecordingPrompt = false
    var notice: String? = null
    var accountInfo: GrokAccountInfo? = null
    var accountLoading = false
    var voice: VoiceSession? = null
    var voiceMessages: List<Message> = emptyList()
    var searchHits: List<SearchHit> = emptyList()
    var searchNotice: String? = null
    /** Picture of the bot Oxtak talks to (see BotAvatars); null shows the Grok Bot mark. */
    var botAvatar: android.graphics.Bitmap? = null

    // Only messages observed during this Oxtak session. Account history stays in Grok.
    private val transcript = ArrayList<Message>()
    val messages: List<Message> get() = transcript
    private val listeners = LinkedHashSet<() -> Unit>()

    fun observe(listener: () -> Unit) { listeners.add(listener) }
    fun forget(listener: () -> Unit) { listeners.remove(listener) }
    fun changed() { listeners.toList().forEach { it() } }

    fun add(message: Message) {
        transcript.add(message)
        changed()
    }

    /** Shows every reply to the last question (Grok Bot may answer with several bubbles). */
    fun showReplies(replies: List<String>) {
        val lastQuestion = transcript.indexOfLast { it.fromUser }
        while (transcript.size > lastQuestion + 1) transcript.removeAt(transcript.lastIndex)
        replies.forEach { transcript.add(Message(it, fromUser = false)) }
        changed()
    }

    fun addCallTranscript(messages: List<Message>) {
        transcript.addAll(messages)
        changed()
    }

    fun showMessages(messages: List<Message>) {
        if (messages.isEmpty()) return
        transcript.clear()
        transcript.addAll(messages)
        showHome = false
        changed()
    }

    fun clear() {
        draft = ""
        showHome = true
        transcript.clear()
        notice = null
        changed()
    }
}

internal enum class GrokAction { ENTER, SEARCH_RESULT, DICTATE, SEND, VOICE, HISTORY, SEARCH, ACCOUNT, SETTINGS, OPEN_APP, MUTE, SPEAKER, END_CALL }

internal interface ScreenActions {
    fun perform(action: GrokAction)
    fun logOut(): Boolean
    fun cancelLogout()
    fun loadAccount()
    fun dictate()
    fun discardDraft()
    fun resolveSavedRecording(discard: Boolean)
    fun cancelDictation()
    fun acceptDictation()
    fun openAccessibility()
    fun searchMessages(query: String)
    fun pickMessage(hit: SearchHit): Boolean
    fun closeSearch()

}
