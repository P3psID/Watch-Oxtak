package com.oxtak.grokaudit

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

internal data class BotMessageRow(val host: AccessibilityNodeInfo, val message: Message)

internal fun List<AccessibilityNodeInfo>.visibleBotMessages(): List<Message> =
    visibleBotRows().map { it.message }

/** The native transcript exposes only the rows currently mounted in its scroll view. */
internal fun List<AccessibilityNodeInfo>.visibleBotRows(): List<BotMessageRow> {
    val bubbleBounds = Rect()
    val rowBounds = Rect()
    return mapNotNull { host ->
        if (host.shortId != "transcript-swipe-host") return@mapNotNull null
        val row = generateSequence(host.parent) { it.parent }
            .take(5).firstOrNull { it.shortId == "transcript-swipe-content" } ?: return@mapNotNull null
        host.getBoundsInScreen(bubbleBounds)
        row.getBoundsInScreen(rowBounds)
        val left = bubbleBounds.left - rowBounds.left
        val right = rowBounds.right - bubbleBounds.right
        val fromUser = when {
            left > 2 && right <= 2 -> true
            left <= 2 -> false
            else -> return@mapNotNull null
        }
        val text = host.bubbleText() ?: return@mapNotNull null
        Triple(bubbleBounds.top, bubbleBounds.bottom, BotMessageRow(host, Message(text, fromUser)))
    }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
}

/**
 * Follows Grok Bot's answer to one question. Grok Bot may answer with SEVERAL bubbles (a first reply,
 * some thinking, then another one): every bot bubble after the question is kept, in order, even when an
 * earlier one has scrolled out of Grok Bot's view.
 *
 * [catchUp]: built when Oxtak reopens for a question asked earlier; the question may be out of view, so
 * the bot bubbles at the live end are taken as its replies.
 */
internal class ReplyReceipt(
    val question: String,
    beforeSend: List<BotMessageRow>,
    recentMessages: List<Message>,
    catchUp: Boolean = false,
    startedAt: Long = 0L,
) {
    private val prompt = question.messageKey()
    private val olderRows = beforeSend.mapTo(HashSet()) { it.host }
    private val olderReplies = (beforeSend.map { it.message } + recentMessages)
        .filterNot { it.fromUser }.mapTo(HashSet()) { it.text.messageKey() }
    private var accepted = catchUp
    private var sawUnansweredPrompt = catchUp
    /** Every reply bubble to this question, in order: Grok Bot's row -> the longest text read from it. */
    private val replies = LinkedHashMap<AccessibilityNodeInfo, String>()
    private var latestJumps = 0
    private var lastJumpAt = 0L
    var displayed: List<String>? = null
        private set
    var updatedAt = startedAt
        private set

    fun followLatest(now: Long, jump: () -> Boolean): Boolean {
        if (latestJumps >= 3 || (latestJumps > 0 && now - lastJumpAt < 1000) || !jump()) return false
        latestJumps++
        lastJumpAt = now
        return true
    }

    /** Reads the visible rows; returns every reply so far when something new appeared, otherwise null. */
    fun read(visible: List<BotMessageRow>, draftCleared: Boolean, atLiveEnd: Boolean, now: Long): List<String>? {
        accepted = accepted || draftCleared
        if (!accepted) return null

        val promptIndex = visible.indexOfLast {
            it.message.fromUser && it.host !in olderRows && it.message.text.messageKey() == prompt
        }
        val candidates = if (promptIndex >= 0) {
            rememberPreviousRows(visible.take(promptIndex))
            if (promptIndex == visible.lastIndex) sawUnansweredPrompt = true
            visible.drop(promptIndex + 1).takeWhile { !it.message.fromUser }.filter { it.host !in olderRows }
        } else {
            // The question scrolled out of view: the replies already followed, plus new bot bubbles
            // below them at the live end.
            val lastKnown = visible.indexOfLast { it.host in replies }
            val known = visible.filter { !it.message.fromUser && it.host in replies }
            // Another user message below: those bubbles answer something else (asked elsewhere).
            val otherQuestion = visible.drop(lastKnown + 1).any { it.message.fromUser }
            val fresh = if ((sawUnansweredPrompt || replies.isNotEmpty()) && atLiveEnd && !otherQuestion) {
                visible.drop(lastKnown + 1).filter {
                    !it.message.fromUser && it.host !in olderRows && it.message.text.messageKey() !in olderReplies
                }
            } else {
                emptyList()
            }
            known + fresh
        }

        var changed = false
        for (row in candidates) {
            val text = row.message.text
            val previous = replies[row.host]
            if (previous == null) {
                if (replies.isEmpty() && text.messageKey() in olderReplies && !sawUnansweredPrompt) continue
                replies[row.host] = text
                changed = true
            } else if (text.length > previous.length) {
                // A streaming bubble grows; a clipped view may expose less text than we already read.
                replies[row.host] = text
                changed = true
            }
        }
        if (!changed) return null
        displayed = replies.values.toList()
        updatedAt = now
        return displayed
    }

    private fun rememberPreviousRows(rows: List<BotMessageRow>) {
        rows.forEach {
            olderRows.add(it.host)
            if (!it.message.fromUser) olderReplies.add(it.message.text.messageKey())
        }
    }
}

private val messageWhitespace = Regex("[\\p{Z}\\s]+")
private val controlDescriptions = setOf("dismiss message", "copy message", "read aloud", "share message")

internal fun String.messageKey(): String =
    java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFC)
        .replace('’', '\'').replace("\u00ad", "")
        .replace(messageWhitespace, " ").trim()

private fun AccessibilityNodeInfo.bubbleText(): String? {
    for (i in 0 until childCount) {
        val child = getChild(i) ?: continue
        if (child.className != "android.widget.Button") continue
        val label = child.contentDescription?.toString()?.trim().orEmpty()
        if (label.isNotEmpty() && label.lowercase(Locale.ROOT) !in controlDescriptions) return label
    }
    // A row can expose swipe commands alongside its content. Only use text nodes in the body.
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(this)
    val chunks = ArrayList<String>()
    var visited = 0
    while (queue.isNotEmpty() && visited++ < 36) {
        val node = queue.removeFirst()
        if (node.packageName?.toString() != GROK) continue
        if (node.shortId == "link-hover-area") {
            val value = node.text?.toString()?.trim()
            if (!value.isNullOrEmpty() && value != chunks.lastOrNull()) chunks.add(value)
            continue
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
    }
    return chunks.joinToString("\n").takeIf { it.isNotBlank() }
}
