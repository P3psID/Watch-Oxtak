package com.oxtak.grokaudit

import android.view.accessibility.AccessibilityNodeInfo

internal data class GrokTranscriptionPrompt(val ok: AccessibilityNodeInfo?)

private val failureTitles = setOf(
    "transcription failed", "dictation failed", "transcription has failed",
    "échec de la transcription", "la transcription a échoué", "échec de la dictée",
)
private val okLabels = setOf("ok", "okay", "d’accord", "d'accord")
private val alertIds = setOf("parentPanel", "alertDialog", "alert_dialog", "presented-sheet")
private val alertTitleIds = setOf("alert_title", "alertTitle")

internal fun List<AccessibilityNodeInfo>.grokTranscriptionPrompt(): GrokTranscriptionPrompt? {
    val heading = firstOrNull { node ->
        node.packageName?.toString() == GROK && !node.isEditable && !node.isPassword &&
            node.labels.any { label ->
                val text = label.trimEnd('.', '!', ':').trim()
                text in failureTitles || failureTitles.any { text.startsWith("$it. ") }
            } && !node.isTranscriptContent()
    } ?: return null
    val buttons = asSequence().filter { node ->
        node.windowId == heading.windowId && !node.isEditable && !node.isPassword &&
            node.labels.any(okLabels::contains) && !node.isTranscriptContent()
    }.mapNotNull { it.clickableAncestor() }.distinct().toList()

    for (container in generateSequence(heading.parent) { it.parent }.take(7)) {
        val scoped = buttons.filter { button ->
            generateSequence(button) { it.parent }.take(10).any { it == container }
        }
        val isDialog = container.shortId in alertIds ||
            container.className?.toString()?.endsWith("Dialog") == true
        if (isDialog || scoped.any { it.shortId == "button1" }) {
            return GrokTranscriptionPrompt(scoped.singleOrNull { it.shortId == "button1" } ?: scoped.singleOrNull())
        }
        // Some native sheets expose a flat pair instead of an Android alert resource ID.
        val onlyOk = scoped.singleOrNull()
        if (onlyOk != null && onlyOk.parent == container && heading.parent == container && parentHasOnlyOk(container, onlyOk)) {
            return GrokTranscriptionPrompt(onlyOk)
        }
    }
    return if (heading.shortId in alertTitleIds) GrokTranscriptionPrompt(ok = null) else null
}

private fun parentHasOnlyOk(parent: AccessibilityNodeInfo, ok: AccessibilityNodeInfo): Boolean =
    (0 until parent.childCount).mapNotNull(parent::getChild).filter { it.isClickable || it.isEditable } == listOf(ok)
