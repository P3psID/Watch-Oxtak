package com.oxtak.grokaudit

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
        node.contentDescription?.toString()?.let { it.startsWith("Grok Bot to you, ") || it.startsWith("You to Grok Bot, ") } == true &&
        generateSequence(node.parent) { it.parent }.take(10).any { it.shortId == "home-search-results" }
}

internal fun List<AccessibilityNodeInfo>.composer() = firstOrNull { node ->
    node.className == "android.widget.EditText" &&
        (node.contentDescription?.toString()?.startsWith("Ask Grok Bot") == true ||
            generateSequence(node.parent) { it.parent }.take(8).any { it.shortId == "composer-input-frame" })
}
