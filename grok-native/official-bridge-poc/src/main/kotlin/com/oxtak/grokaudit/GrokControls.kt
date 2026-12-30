package com.oxtak.grokaudit

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque
import java.util.Locale

internal fun grokNodes(root: AccessibilityNodeInfo?, includeTranscript: Boolean = true): List<AccessibilityNodeInfo> =
    appNodes(root, GROK, includeTranscript)

internal fun appNodes(
    root: AccessibilityNodeInfo?,
    owner: String,
    includeTranscript: Boolean = false,
): List<AccessibilityNodeInfo> {
    if (root?.packageName?.toString() != owner) return emptyList()
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    val found = ArrayList<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty() && found.size < 320) {
        val node = queue.removeFirst()
        if (!node.isVisibleToUser || node.packageName?.toString() != owner) continue
        found.add(node)
        when (node.shortId) {
            // The reply parser reads each bubble directly.
            "transcript-swipe-host" -> continue
            "transcript-scroll" -> if (!includeTranscript) continue
        }
        for (index in 0 until node.childCount) node.getChild(index)?.let(queue::addLast)
    }
    return found
}

internal val AccessibilityNodeInfo.labels: List<String>
    get() = listOfNotNull(text, contentDescription).map { it.toString().trim().lowercase(Locale.ROOT) }

internal fun List<AccessibilityNodeInfo>.control(vararg names: String): AccessibilityNodeInfo? =
    firstNotNullOfOrNull { node ->
        if (node.labels.any { it in names } && !node.isTranscriptContent()) node.clickableAncestor() else null
    }

internal fun AccessibilityNodeInfo.isTranscriptContent(): Boolean =
    generateSequence(this) { it.parent }.take(16).any { it.shortId == "transcript-scroll" }

internal fun AccessibilityNodeInfo.clickableAncestor(owner: String = GROK): AccessibilityNodeInfo? {
    var candidate: AccessibilityNodeInfo? = this
    repeat(4) {
        val current = candidate ?: return null
        if (current.packageName?.toString() != owner || !current.isEnabled) return null
        if (current.isClickable) return current
        candidate = current.parent
    }
    return null
}

internal fun AccessibilityNodeInfo?.press() = this?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true

internal val AccessibilityNodeInfo.shortId: String?
    get() = viewIdResourceName?.substringAfterLast('/')

internal fun List<AccessibilityNodeInfo>.botSearchResults() = filter { node ->
    node.isClickable && node.className == "android.widget.Button" &&
        // "<bot> to you, …" or "You to <bot>, …": the bot can have any name.
        node.contentDescription?.toString()?.let { " to you, " in it || it.startsWith("You to ") } == true &&
        generateSequence(node.parent) { it.parent }.take(10).any { it.shortId == "home-search-results" }
}

/** A bot of the signed-in account, as listed on Grok Bot's home screen. */
internal data class GrokBot(val name: String, val primary: Boolean)

private const val CHAT_WITH = "Chat with "

/** A row of Grok Bot's bot list: a button described "Chat with <name>", outside search results. */
private fun AccessibilityNodeInfo.botName(): String? {
    if (!isClickable) return null
    val description = contentDescription?.toString() ?: return null
    if (!description.startsWith(CHAT_WITH, ignoreCase = true)) return null
    if (generateSequence(parent) { it.parent }.take(10).any { it.shortId == "home-search-results" }) return null
    return description.substring(CHAT_WITH.length).trim().takeIf { it.isNotEmpty() }
}

internal fun List<AccessibilityNodeInfo>.showsBotList(): Boolean = any { it.botName() != null }

/**
 * Every bot on Grok Bot's home screen, the primary one first. Rows scrolled out of view are
 * included: [grokNodes] keeps only the visible ones.
 */
internal fun grokBots(root: AccessibilityNodeInfo?): List<GrokBot> {
    val bots = LinkedHashMap<String, Boolean>()
    forEachGrokNode(root) { node ->
        val name = node.botName() ?: return@forEachGrokNode
        val primary = node.hasDescendant { it.shortId == "main-agent-star" }
        bots[name] = (bots[name] ?: false) || primary
    }
    return bots.map { (name, primary) -> GrokBot(name, primary) }.sortedByDescending { it.primary }
}

/** Opens [name]'s chat from Grok Bot's home screen, scrolling its row into view first if needed. */
internal fun openBotChat(root: AccessibilityNodeInfo?, name: String): Boolean {
    var row: AccessibilityNodeInfo? = null
    forEachGrokNode(root) { node ->
        if (row == null && node.botName().equals(name, ignoreCase = true)) row = node
    }
    val target = row ?: return false
    if (!target.isVisibleToUser) {
        target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
    }
    return target.press()
}

/**
 * Screen bounds of the bot avatars that can be copied cleanly from Grok Bot's bot list: fully on
 * screen and clear of the header, the search bar and the fades along the list's edges.
 */
internal fun grokBotAvatarBounds(root: AccessibilityNodeInfo?): Map<String, Rect> {
    var top = 0
    var bottom = Int.MAX_VALUE
    val avatars = LinkedHashMap<String, Rect>()
    forEachGrokNode(root) { node ->
        val bounds = Rect().also(node::getBoundsInScreen)
        when (node.shortId) {
            "sand-page-header", "scroll-edge-fade-top", "paper-fade-top" -> top = maxOf(top, bounds.bottom)
            "scroll-edge-fade-bottom", "paper-fade-bottom", "roster-search-bar" -> bottom = minOf(bottom, bounds.top)
        }
        val name = node.botName() ?: return@forEachGrokNode
        if (!node.isVisibleToUser) return@forEachGrokNode
        node.findDescendant { it.contentDescription?.toString().equals("$name avatar", ignoreCase = true) }
            ?.let { avatar -> avatars[name] = Rect().also(avatar::getBoundsInScreen) }
    }
    // The fades are nearly transparent near their inner edge: allow a small overlap.
    return avatars.filterValues { it.top >= top - FADE_TOLERANCE && it.bottom <= bottom + FADE_TOLERANCE && !it.isEmpty }
}

private const val FADE_TOLERANCE = 12

/** The bot of the open chat, from its header picture ("<name> avatar"). */
internal fun List<AccessibilityNodeInfo>.chatBotName(): String? = firstNotNullOfOrNull { node ->
    val description = node.contentDescription?.toString() ?: return@firstNotNullOfOrNull null
    if (!description.endsWith(" avatar")) return@firstNotNullOfOrNull null
    val inHeader = generateSequence(node.parent) { it.parent }.take(4).any { it.shortId == "chat-title-avatar-seat" }
    if (inHeader) description.removeSuffix(" avatar").trim().takeIf { it.isNotEmpty() } else null
}

private fun forEachGrokNode(root: AccessibilityNodeInfo?, visit: (AccessibilityNodeInfo) -> Unit) {
    if (root?.packageName?.toString() != GROK) return
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    var seen = 0
    while (queue.isNotEmpty() && seen < 800) {
        val node = queue.removeFirst()
        seen++
        if (node.shortId == "transcript-scroll") continue
        visit(node)
        for (index in 0 until node.childCount) node.getChild(index)?.let(queue::addLast)
    }
}

private fun AccessibilityNodeInfo.hasDescendant(test: (AccessibilityNodeInfo) -> Boolean): Boolean =
    findDescendant(test) != null

private fun AccessibilityNodeInfo.findDescendant(test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    for (index in 0 until childCount) getChild(index)?.let(queue::addLast)
    var seen = 0
    while (queue.isNotEmpty() && seen < 40) {
        val node = queue.removeFirst()
        seen++
        if (test(node)) return node
        for (index in 0 until node.childCount) node.getChild(index)?.let(queue::addLast)
    }
    return null
}

internal fun List<AccessibilityNodeInfo>.composer() = firstOrNull { node ->
    node.className == "android.widget.EditText" &&
        (node.contentDescription?.toString()?.startsWith("Ask Grok Bot") == true ||
            generateSequence(node.parent) { it.parent }.take(8).any { it.shortId == "composer-input-frame" })
}
