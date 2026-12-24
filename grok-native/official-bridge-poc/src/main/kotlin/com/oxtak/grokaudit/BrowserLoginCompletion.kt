package com.oxtak.grokaudit

import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque

private val completionHosts = setOf("cursor.com", "www.cursor.com")
private val whitespace = Regex("\\s+")
private const val COMPLETION_MESSAGE = "you can close this tab and return to grok bot"

/** Recognizes the official browser completion page without using its authentication data. */
internal fun AccessibilityNodeInfo.showsGrokBotLoginCompletion(): Boolean {
    val browser = packageName?.toString() ?: return false
    val toolbar = findAccessibilityNodeInfosByViewId("$browser:id/url_bar")
        .firstOrNull { it.isVisibleToUser && !it.isFocused } ?: return false
    val address = toolbar.text?.toString()?.trim()?.substringBefore('?')?.substringBefore('#')
        ?.takeIf { it.isNotEmpty() } ?: return false
    // Chromium can hide the HTTPS prefix in the unfocused address bar.
    val location = Uri.parse(if (address.contains("://")) address else "https://$address")
    if (location.scheme != "https" || location.host !in completionHosts ||
        location.userInfo != null || location.port !in setOf(-1, 443)) return false

    val nodes = ArrayDeque<AccessibilityNodeInfo>()
    nodes.add(this)
    repeat(240) {
        val node = nodes.pollFirst() ?: return false
        if (!node.isVisibleToUser || node.isPassword || node.isEditable) return@repeat
        if (node.labels.any { COMPLETION_MESSAGE in it.replace(whitespace, " ") }) return true
        for (index in 0 until node.childCount) node.getChild(index)?.let(nodes::addLast)
    }
    return false
}
