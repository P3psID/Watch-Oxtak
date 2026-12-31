package com.oxtak.grokaudit

import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import java.util.ArrayDeque

private val completionHosts = setOf("cursor.com", "www.cursor.com")
private val whitespace = Regex("\\s+")
private val bareAddress = Regex("^[a-z0-9.-]+\\.[a-z]{2,}(?::\\d+)?(?:[/?#].*)?$", RegexOption.IGNORE_CASE)
private const val COMPLETION_MESSAGE = "you can close this tab and return to grok bot"

/** Recognizes the official browser completion page without using its authentication data. */
internal fun AccessibilityNodeInfo.showsGrokBotLoginCompletion(): Boolean {
    val browser = packageName?.toString() ?: return false
    val chromiumBar = visibleAddressBar(browser, "url_bar")
    if (chromiumBar != null) {
        // Chromium browsers (Cromite): the address bar must show the completion site.
        val address = chromiumBar.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        if (!address.isCompletionAddress()) return false
    } else {
        // Fulguris shows the page title in its address bar once the page has loaded: the site is
        // checked only while it shows an address, and the completion sentence decides.
        val fulgurisBar = visibleAddressBar(browser, "search") ?: return false
        val shown = fulgurisBar.text?.toString()?.trim().orEmpty()
        if (shown.looksLikeAddress() && !shown.isCompletionAddress()) return false
    }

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

private fun AccessibilityNodeInfo.visibleAddressBar(browser: String, id: String): AccessibilityNodeInfo? =
    findAccessibilityNodeInfosByViewId("$browser:id/$id").firstOrNull { it.isVisibleToUser && !it.isFocused }

private fun String.looksLikeAddress() = contains("://") || (!contains(' ') && bareAddress.matches(this))

private fun String.isCompletionAddress(): Boolean {
    val address = substringBefore('?').substringBefore('#')
    // Chromium can hide the HTTPS prefix in the unfocused address bar.
    val location = Uri.parse(if (address.contains("://")) address else "https://$address")
    return location.scheme == "https" && location.host in completionHosts &&
        location.userInfo == null && location.port in setOf(-1, 443)
}
