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

internal class ReplyReceipt(question: String, beforeSend: List<BotMessageRow>, recentMessages: List<Message>) {
    private val prompt = question.messageKey()
    private val olderRows = beforeSend.mapTo(HashSet()) { it.host }
    private val olderReplies = (beforeSend.map { it.message } + recentMessages)
        .filterNot { it.fromUser }.mapTo(HashSet()) { it.text.messageKey() }
    private var accepted = false
    private var sawUnansweredPrompt = false
    private var replyHost: AccessibilityNodeInfo? = null
    private var latestJumps = 0
    private var lastJumpAt = 0L
    var displayed: String? = null
        private set
    var updatedAt = 0L
        private set

    fun followLatest(now: Long, jump: () -> Boolean): Boolean {
        if (latestJumps >= 3 || (latestJumps > 0 && now - lastJumpAt < 1000) || !jump()) return false
        latestJumps++
        lastJumpAt = now
        return true
    }

    fun read(visible: List<BotMessageRow>, draftCleared: Boolean, atLiveEnd: Boolean, now: Long): String? {
        accepted = accepted || draftCleared
        if (!accepted) return null

        val promptIndex = visible.indexOfLast {
            it.message.fromUser && it.host !in olderRows && it.message.text.messageKey() == prompt
        }
        val current = if (promptIndex >= 0) {
            rememberPreviousRows(visible.take(promptIndex))
            if (promptIndex == visible.lastIndex) sawUnansweredPrompt = true
            visible.drop(promptIndex + 1).takeWhile { !it.message.fromUser }
                .lastOrNull { it.host !in olderRows }
        } else {
            visible.lastOrNull { !it.message.fromUser && it.host == replyHost }
                ?: visible.lastOrNull()?.takeIf {
                    sawUnansweredPrompt && atLiveEnd && !it.message.fromUser &&
                        it.host !in olderRows && it.message.text.messageKey() !in olderReplies
                }
        } ?: return null

        val text = current.message.text
        val previous = displayed
        if (previous == null && text.messageKey() in olderReplies && !sawUnansweredPrompt) return null
        // A clipped view of a streaming bubble may expose less text than we already read.
        if (previous != null && text.length < previous.length) return null

        replyHost = current.host
        if (text == previous) return null
        displayed = text
        updatedAt = now
        return text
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

private fun String.messageKey(): String =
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
