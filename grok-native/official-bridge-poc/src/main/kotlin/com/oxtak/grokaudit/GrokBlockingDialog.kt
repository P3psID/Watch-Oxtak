package com.oxtak.grokaudit

import android.view.accessibility.AccessibilityNodeInfo

internal data class GrokBlockingDialog(val ok: AccessibilityNodeInfo?, val transcriptionFailed: Boolean = false)

private val informationalOkLabels = setOf("ok", "okay", "d’accord", "d'accord")
private val nativeDialogIds = setOf("parentPanel", "alertDialog", "alert_dialog", "presented-sheet")
private val confirmationText = Regex(
    "\\b(?:confirm|sign[ -]?out|log[ -]?out|signed out|delete|erase|remove|purchase|subscribe|" +
        "agree|accept|grant access|reset|unlink|switch account|update|terms of service|confirmer|confirmez|" +
        "déconnexion|déconnecter|supprimer|effacer|acheter|abonner|accepter|autoriser|réinitialiser|" +
        "changer de compte|mise à jour|mettre à jour|conditions d’utilisation)\\b",
)

internal fun List<AccessibilityNodeInfo>.grokBlockingDialog(): GrokBlockingDialog? {
    grokTranscriptionPrompt()?.let { return GrokBlockingDialog(it.ok, transcriptionFailed = true) }

    return asSequence().filter { node ->
        node.packageName?.toString() == GROK && !node.isEditable && !node.isPassword &&
            node.labels.any(informationalOkLabels::contains) && !node.isTranscriptContent()
    }.mapNotNull { it.clickableAncestor() }.distinct().firstNotNullOfOrNull { ok ->
        val dialog = generateSequence(ok.parent) { it.parent }.take(9).firstOrNull {
            it.shortId in nativeDialogIds || it.className?.toString()?.endsWith("Dialog") == true
        } ?: return@firstNotNullOfOrNull null
        val contents = filter { node ->
            node.packageName?.toString() == GROK && node.windowId == ok.windowId &&
                node != dialog && node.isInsideDialog(dialog)
        }
        if (contents.any { it.isEditable || it.isPassword || it.labels.any(confirmationText::containsMatchIn) }) {
            return@firstNotNullOfOrNull null
        }
        val actions = contents.filter { node -> node.isClickable && !node.isInsideDialog(ok) &&
            !ok.isInsideDialog(node) }
        val hasMessage = contents.any { node ->
            !node.isInsideDialog(ok) && !ok.isInsideDialog(node) && !node.isClickable && node.labels.isNotEmpty()
        }
        if (actions.isEmpty() && hasMessage) GrokBlockingDialog(ok) else null
    }
}

private fun AccessibilityNodeInfo.isInsideDialog(parent: AccessibilityNodeInfo): Boolean =
    generateSequence(this) { it.parent }.take(15).any { it == parent }

internal enum class GrokBlockingStep { WAIT, DISMISS, OPEN_CHAT, REOPEN, RESUMED, STALLED }

internal class GrokBlockingRecovery(private val startedAt: Long) {
    private var dismissAt: Long? = null
    private var reopenedAt: Long? = null
    private var openedChat = false

    fun nextStep(
        now: Long,
        dialogVisible: Boolean,
        okAvailable: Boolean,
        chatReady: Boolean,
        homeChatAvailable: Boolean,
    ): GrokBlockingStep {
        if (!dialogVisible && chatReady) return GrokBlockingStep.RESUMED
        val reopened = reopenedAt
        if (reopened != null && now - reopened >= 8_000) return GrokBlockingStep.STALLED
        if (dialogVisible && okAvailable && dismissAt == null) {
            dismissAt = now
            return GrokBlockingStep.DISMISS
        }
        if (reopened == null && now - (dismissAt ?: startedAt) >= 3_500) {
            reopenedAt = now
            dismissAt = null
            openedChat = false
            return GrokBlockingStep.REOPEN
        }
        if (!dialogVisible && homeChatAvailable && !openedChat) {
            openedChat = true
            return GrokBlockingStep.OPEN_CHAT
        }
        return GrokBlockingStep.WAIT
    }
}
