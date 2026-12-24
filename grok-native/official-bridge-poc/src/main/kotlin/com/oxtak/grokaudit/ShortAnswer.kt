package com.oxtak.grokaudit

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

/**
 * One bubble of Grok Bot's transcript. [message] carries Grok Bot's own summary of the bubble (used to
 * recognise the question); the reply's full lines are read from [host] when needed (see ReplyText).
 */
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
 */
internal class ReplyReceipt(question: String, beforeSend: List<BotMessageRow>, recentMessages: List<Message>) {
    private val prompt = question.messageKey()
    private val olderRows = beforeSend.mapTo(HashSet()) { it.host }
    private val olderReplies = (beforeSend.map { it.message } + recentMessages)
        .filterNot { it.fromUser }.mapTo(HashSet()) { it.text.messageKey() }
    private var accepted = false
    private var sawUnansweredPrompt = false
    /** Every reply bubble to this question, in order: Grok Bot's row -> its text, rebuilt as it streams. */
    private val replies = LinkedHashMap<AccessibilityNodeInfo, ReplyText>()
    private var latestJumps = 0
    private var lastJumpAt = 0L
    var displayed: List<String>? = null
        private set
    var updatedAt = 0L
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
            var reply = replies[row.host]
            if (reply == null) {
                if (replies.isEmpty() && row.message.text.messageKey() in olderReplies && !sawUnansweredPrompt) continue
                reply = ReplyText()
                replies[row.host] = reply
            }
            if (reply.update(row)) changed = true
        }
        if (!changed) return null
        displayed = replies.values.map { it.text }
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

/**
 * The text of one reply bubble. Grok Bot's own summary of a long bubble lists the numbers of every list
 * item but not their text ("1., 2., 3., ..."). The reply's lines are therefore read from the bubble's
 * content, the WHOLE bubble, not only its part on screen: a reply often arrives at once and Grok Bot
 * jumps to its end, so the beginning is never on screen (measured: Oxtak then only showed the end of a
 * recipe). The bubble is re-read only when Grok Bot's summary of it changes, which is cheap to check.
 * Successive readings are stitched together, in case Grok Bot drops part of a very long bubble.
 * The summary is only a fallback (bubble without lines).
 */
internal class ReplyText {
    private val lines = ArrayList<String>()
    private var summary = ""
    private var readForSummary: String? = null

    val text: String get() = if (lines.isNotEmpty()) lines.joinToString("\n") else summary

    /** Returns true when the text changed. */
    fun update(row: BotMessageRow): Boolean {
        val before = text
        val summaryNow = row.message.text
        if (summaryNow != readForSummary) {
            readForSummary = summaryNow
            stitch(row.host.replyBlocks())
        }
        // A clipped view may expose less of the summary than we already read: keep the longest.
        if (summaryNow.length > summary.length) summary = summaryNow
        return text != before
    }

    /**
     * Adds the lines visible now ([window], top to bottom) to the lines already read. They are placed
     * where they line up with what was already read, so the lines that scrolled away are kept. The
     * newest version of each line wins: the last one may still be growing, and Grok Bot sometimes
     * rewrites a line of a reply already shown (measured: "800 g de tomates concassées (ou 2 boîtes)"
     * became "800 g de tomates concassées").
     */
    private fun stitch(window: List<String>) {
        if (window.isEmpty()) return
        if (lines.isEmpty()) {
            lines.addAll(window)
            return
        }
        val start = alignment(window)
        if (start == null) {
            // Nothing in common with what was read: Oxtak missed some lines (scans too far apart).
            if (window.none { line -> lines.any { it.body() == line.body() } }) {
                lines.add("…")
                lines.addAll(window)
            }
            return
        }
        for ((offset, line) in window.withIndex()) {
            val index = start + offset
            if (index >= lines.size) lines.add(line) else lines[index] = keepNumber(lines[index], line)
        }
    }

    /**
     * A list item cut at the top of the screen has lost its number (already off screen) while its text is
     * still visible: the number read earlier is kept.
     */
    private fun keepNumber(old: String, new: String): String {
        if (itemNumber.containsMatchIn(new)) return new
        val number = itemNumber.find(old)?.value ?: return new
        return number + new
    }

    /** A line without its list number, for comparing two readings of it. */
    private fun String.body(): String = replaceFirst(itemNumber, "").messageKey()

    /**
     * Where [window]'s first line sits in [lines]: the placement where most overlapping lines agree,
     * allowing a few rewritten lines (at least half must agree). The last line read may be a shorter,
     * earlier version of the one seen now.
     */
    private fun alignment(window: List<String>): Int? {
        var best: Int? = null
        var bestMatches = 0
        for (start in lines.indices) {
            var overlap = 0
            var matches = 0
            for (offset in window.indices) {
                val index = start + offset
                if (index >= lines.size) break
                overlap++
                val known = lines[index].body()
                val seen = window[offset].body()
                if (known == seen || (index == lines.lastIndex && seen.startsWith(known))) matches++
            }
            if (matches > 0 && matches * 2 >= overlap && matches >= bestMatches) {
                best = start
                bestMatches = matches
            }
        }
        return best
    }
}

private val listNumber = Regex("^\\d{1,3}[.)]$")
/** The number at the start of a list item line, as written by replyBlocks ("1. "). */
private val itemNumber = Regex("^\\d{1,3}[.)] ")

/**
 * The reply's lines in the bubble, top to bottom, including those off screen that Grok Bot still keeps:
 * headings, paragraphs and list items, each on its own line, numbered items with their number
 * ("1. ..."). A number whose text Grok Bot dropped is dropped too. List bullets are tiny decorative
 * views that Android does not pass to Oxtak: bulleted items simply come as plain lines.
 * Measured on the watch: a 22-line recipe is about 150 elements; the cap leaves room for long replies.
 */
private fun AccessibilityNodeInfo.replyBlocks(): List<String> {
    val lines = ArrayList<String>()
    var marker: String? = null
    val stack = ArrayDeque<AccessibilityNodeInfo>()
    stack.push(this)
    var visited = 0
    while (stack.isNotEmpty() && visited++ < 2000) {
        val node = stack.pop()
        if (node.packageName?.toString() != GROK) continue
        val text = node.text?.toString()?.trim().orEmpty()
        if (node.shortId == "link-hover-area") {
            if (text.isNotEmpty()) lines.add(if (marker != null) "$marker $text" else text)
            marker = null
            continue
        }
        if (node.className == "android.widget.TextView" && listNumber.matches(text)) {
            marker = text
            continue
        }
        // Children in reverse so that they come off the stack in their on-screen order.
        for (index in node.childCount - 1 downTo 0) node.getChild(index)?.let(stack::push)
    }
    return lines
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
