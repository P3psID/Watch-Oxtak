package com.oxtak.grokaudit

import android.view.accessibility.AccessibilityNodeInfo

internal data class GrokAccountInfo(val email: String?, val usage: String?)

private val accountEmail = Regex("[A-Z0-9._%+'-]+@[A-Z0-9.-]+\\.[A-Z]{2,}", RegexOption.IGNORE_CASE)
private val usageLabel = Regex(
    "^(?:usage|utilisation|uso|nutzung|使用量|使用状況|사용량)[\\s,:：·]+([0-9]+(?:[.,][0-9]+)?[ \\u00a0]*[%％])$",
    RegexOption.IGNORE_CASE,
)

internal fun List<AccessibilityNodeInfo>.accountMenuControl(): AccessibilityNodeInfo? =
    nativeAccountControl(
        "account", "my account", "account menu", "open account menu",
        "profile", "open profile", "compte", "profil",
    )

internal fun List<AccessibilityNodeInfo>.accountScroller(): AccessibilityNodeInfo? =
    firstOrNull { node ->
        node.shortId == "sand-sheet-scroll" &&
            generateSequence(node.parent) { it.parent }.take(8).any { it.shortId == "presented-sheet" }
    }

internal fun List<AccessibilityNodeInfo>.showsAccountSheet(): Boolean =
    accountScroller() != null && (accountInfo() != null ||
        nativeAccountControl("the x subscription", "sign out", "log out", "se déconnecter") != null)

private fun AccessibilityNodeInfo.isInside(ancestor: AccessibilityNodeInfo): Boolean =
    generateSequence(this) { it.parent }.take(16).any { it == ancestor }

internal fun List<AccessibilityNodeInfo>.workspaceMenuControl(): AccessibilityNodeInfo? {
    if (workspaceMenuCloseControl() != null) return null
    val menu = singleOrNull { it.shortId == "ezmode-menu-button" } ?: return null
    return menu.clickableAncestor() ?: singleOrNull { it.isEnabled && it.isClickable && it.isInside(menu) }
}

private fun List<AccessibilityNodeInfo>.workspaceMenuCloseControl(): AccessibilityNodeInfo? =
    singleOrNull { it.shortId == "ezmode-close-rail" && it.isEnabled && it.isClickable }

internal fun List<AccessibilityNodeInfo>.accountInfo(): GrokAccountInfo? {
    val sheet = accountScroller() ?: return null
    val rows = filter { it.isInside(sheet) && !it.isPassword && !it.isEditable }
    val email = rows.firstNotNullOfOrNull { node ->
        (accountEmail.find(node.text ?: "") ?: accountEmail.find(node.contentDescription ?: ""))?.value
    }
    val usage = rows.firstNotNullOfOrNull { node ->
        (node.contentDescription ?: node.text)?.toString()?.trim()?.let(usageLabel::matchEntire)
            ?.groupValues?.get(1)
    }
    return if (email != null || usage != null) GrokAccountInfo(email, usage) else null
}

internal class GrokAccountRead(private val startedAt: Long) {
    private enum class Phase { FIND_ACCOUNT, READ_ACCOUNT, RETURN_TO_CHAT }

    private var phase = Phase.FIND_ACCOUNT
    private var nextActionAt = startedAt
    var info: GrokAccountInfo? = null
        private set

    fun expired(now: Long): Boolean = now - startedAt >= 12_000

    /** Reads the native Account sheet and navigates back to the chat. */
    fun advance(nodes: List<AccessibilityNodeInfo>, now: Long): Boolean {
        if (now - startedAt >= 7_000) phase = Phase.RETURN_TO_CHAT
        val sheet = nodes.accountScroller()
        val closeWorkspaceMenu = nodes.workspaceMenuCloseControl()
        val chat = nodes.composer() != null && sheet == null && closeWorkspaceMenu == null
        if (phase == Phase.RETURN_TO_CHAT && chat) return true
        if (now < nextActionAt || expired(now)) return false

        val moved = when (phase) {
            Phase.FIND_ACCOUNT -> when {
                sheet != null && nodes.showsAccountSheet() -> {
                    phase = Phase.READ_ACCOUNT
                    false
                }
                nodes.accountMenuControl().press() -> {
                    phase = Phase.READ_ACCOUNT
                    true
                }
                chat -> (nodes.workspaceMenuControl() ?: nodes.nativeAccountControl("back", "go back", "retour"))
                    .press()
                else -> false
            }
            Phase.READ_ACCOUNT -> {
                nodes.accountInfo()?.let { details ->
                    info = GrokAccountInfo(
                        details.email ?: info?.email,
                        details.usage ?: info?.usage,
                    )
                }
                if (info?.email != null && info?.usage != null) {
                    phase = Phase.RETURN_TO_CHAT
                    false
                } else {
                    sheet?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
                }
            }
            Phase.RETURN_TO_CHAT -> when {
                sheet != null -> nodes.nativeAccountControl("close", "fermer").press()
                closeWorkspaceMenu != null -> closeWorkspaceMenu.press()
                else -> nodes.control("chat with grok bot").press()
            }
        }
        if (moved) nextActionAt = now + 650
        return false
    }
}
