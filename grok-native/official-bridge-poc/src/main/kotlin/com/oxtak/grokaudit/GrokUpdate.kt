package com.oxtak.grokaudit

import android.view.accessibility.AccessibilityNodeInfo

internal const val PLAY_STORE = "com.android.vending"

internal data class GrokUpdatePrompt(val later: AccessibilityNodeInfo?)

private val updateLabels = setOf(
    "update", "update now", "update app", "update grok bot",
    "mise à jour", "mettre à jour", "mettre à jour maintenant", "mettre à jour grok bot",
    "mettre à jour l’application", "mettre à jour l'application",
)
private val laterLabels = setOf(
    "later", "not now", "maybe later", "remind me later",
    "plus tard", "pas maintenant", "me le rappeler plus tard",
)
private val updateHeadings = setOf(
    "update available", "app update available", "grok bot update available", "new version available",
    "a new version is available", "a new version of grok bot is available",
    "mise à jour disponible", "mise à jour de grok bot disponible", "nouvelle version disponible",
    "une mise à jour est disponible", "une nouvelle version est disponible",
    "une nouvelle version de grok bot est disponible",
)
private val requiredHeadings = setOf(
    "update required", "app update required", "grok bot update required", "mandatory update",
    "mise à jour requise", "mise à jour obligatoire", "mise à jour nécessaire",
    "mise à jour de grok bot requise", "mise à jour de grok bot obligatoire",
)
private val requiredMessages = listOf(
    "please update grok bot to continue", "update grok bot to continue",
    "you must update grok bot", "a newer version of grok bot is required",
    "veuillez mettre à jour grok bot pour continuer", "vous devez mettre à jour grok bot",
    "mettez à jour grok bot pour continuer",
)
private val modalIds = setOf(
    "parentPanel", "alert_title", "alertTitle", "presented-sheet", "update-dialog", "update_dialog",
)
private val spaces = Regex("[\\s\\u00a0\\u202f]+")

internal fun List<AccessibilityNodeInfo>.grokUpdatePrompt(owner: String = GROK): GrokUpdatePrompt? {
    if (none { node ->
            !node.isEditable && !node.isPassword && node.updateText().any { label ->
                label in updateLabels || label in requiredHeadings || requiredMessages.any(label::startsWith)
            } && !node.isTranscriptContent()
        }) return null
    val nodes = filter {
        it.packageName?.toString() == owner && !it.isEditable && !it.isPassword && !it.isTranscriptContent()
    }
    for (window in nodes.groupBy { it.windowId }.values) {
        val labels = window.asSequence().flatMap { it.updateText().asSequence() }
        if (owner == PLAY_STORE && labels.none {
                it == "grok bot" || it == "update grok bot" || it == "mettre à jour grok bot" ||
                    it == "grok bot update available" || it == "mise à jour de grok bot disponible"
            }) continue

        val required = labels.any { label -> label in requiredHeadings || requiredMessages.any(label::startsWith) }
        val updates = window.updateActions(updateLabels, owner)
        if (updates.isEmpty()) {
            if (required) return GrokUpdatePrompt(later = null)
            continue
        }
        val later = window.updateActions(laterLabels, owner)
        val paired = later.singleOrNull()?.takeIf { postpone ->
            updates.any { update ->
                val container = generateSequence(postpone.parent) { it.parent }.take(6)
                    .firstOrNull { update.isWithin(it) } ?: return@any false
                generateSequence(container) { it.parent }.take(8).any {
                    it.shortId in modalIds || it.className?.toString()?.endsWith("Dialog") == true
                } || generateSequence(container) { it.parent }.take(3).any { scope ->
                    window.any { node ->
                        node.isWithin(scope) && node.updateText().any { it in updateHeadings || it in requiredHeadings }
                    }
                } || (postpone.parent == update.parent && window.count {
                        it.isWithin(container) && it.isClickable
                    } == 2)
            }
        }
        if (paired != null) return GrokUpdatePrompt(paired)

        val updateHeading = window.any { node ->
            node.updateText().any(updateHeadings::contains) ||
                (node.shortId in setOf("alert_title", "alertTitle") && node.updateText().any(updateLabels::contains))
        }
        if (required || updateHeading) return GrokUpdatePrompt(later = null)
    }
    return null
}

private fun List<AccessibilityNodeInfo>.updateActions(labels: Set<String>, owner: String): List<AccessibilityNodeInfo> {
    val actions = mapNotNull { node ->
        if (node.updateText().any(labels::contains)) node.clickableAncestor(owner) else null
    }.distinct()
    return actions.filter { candidate -> actions.none { it != candidate && candidate.isWithin(it) } }
}

private fun AccessibilityNodeInfo.updateText() =
    labels.map { it.replace(spaces, " ").trimEnd('.', '!', '?', ':').trimEnd() }

private fun AccessibilityNodeInfo.isWithin(ancestor: AccessibilityNodeInfo): Boolean =
    generateSequence(this) { it.parent }.take(14).any { it == ancestor }
