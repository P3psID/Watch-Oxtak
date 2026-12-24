package com.oxtak.grokaudit

import android.view.accessibility.AccessibilityNodeInfo

private val subscriptionHeadings = setOf(
    "subscription required", "choose a plan", "choose your plan", "select a plan",
    "get started with grok bot", "get access to grok bot", "subscribe to grok bot",
    "abonnement requis", "choisissez un forfait", "choisissez une offre",
)
private val subscriptionMessages = setOf(
    "a subscription is required to use grok bot",
    "you need a subscription to use grok bot",
    "an active subscription is required to use grok bot",
    "this account doesn’t have access to grok bot",
    "un abonnement est requis pour utiliser grok bot",
)
private val accessActions = arrayOf(
    "subscribe", "subscribe to grok bot", "choose a plan", "view plans", "see plans",
    "start trial", "restore purchases", "s’abonner", "s'abonner", "voir les offres",
    "démarrer l’essai", "démarrer l'essai", "restaurer les achats",
)
private val whitespace = Regex("\\s+")

internal fun List<AccessibilityNodeInfo>.showsGrokSubscriptionScreen(): Boolean {
    if (any { it.shortId == "access-paywall-account-menu" } &&
        any { it.shortId == "commerce-webview-safe-frame" || it.shortId == "commerce-web-view" }) return true
    if (control(*accessActions) == null) return false
    if (control("link grok account", "associer le compte grok") != null) return true
    return any { node ->
        !node.isEditable && !node.isPassword && !node.isTranscriptContent() &&
            node.labels.any { label ->
                val normalized = label.replace(whitespace, " ").trimEnd('.', ':')
                normalized in subscriptionMessages ||
                    (!node.isClickable && normalized in subscriptionHeadings)
            }
    }
}

internal fun List<AccessibilityNodeInfo>.openSubscriptionAccountMenu(): Boolean {
    val menu = firstOrNull { it.shortId == "access-paywall-account-menu" } ?: return false
    val account = control("account", "compte")
    if (account.press()) return true
    return menu != account && menu.isEnabled && menu.isClickable && menu.press()
}

internal fun List<AccessibilityNodeInfo>.switchSubscriptionAccountControl(): AccessibilityNodeInfo? =
    control("switch account", "changer de compte")?.takeIf { control ->
        generateSequence(control) { it.parent }.take(12).any { it.shortId == "android-menu-panel" }
    }

internal fun List<AccessibilityNodeInfo>.confirmSubscriptionAccountSwitch(): AccessibilityNodeInfo? {
    val title = any { it.shortId == "alert_title" &&
        it.labels.any { label -> label in setOf("switch account?", "changer de compte ?") } }
    val message = any { it.shortId == "message" && it.labels.any { label ->
        label.startsWith("you'll be signed out of this account") ||
            label.startsWith("you’ll be signed out of this account") ||
            label.startsWith("vous serez déconnecté de ce compte")
    } }
    if (!title || !message || control("cancel", "annuler") == null) return null
    return firstNotNullOfOrNull { node ->
        if ((node.shortId == "button1" || node.shortId == "button2") &&
            node.labels.any { it == "switch account" || it == "changer de compte" }) {
            node.clickableAncestor()
        } else null
    }
}

internal fun List<AccessibilityNodeInfo>.nativeAccountControl(vararg names: String): AccessibilityNodeInfo? =
    nativeAccountControls(names).firstOrNull()

private fun List<AccessibilityNodeInfo>.nativeAccountControls(names: Array<out String>) =
    asSequence().mapNotNull { node ->
        if (node.labels.none { it in names } || node.isTranscriptContent() ||
            generateSequence(node) { it.parent }.take(20).any {
                it.className == "android.webkit.WebView" || it.shortId == "commerce-web-view"
            }) return@mapNotNull null
        node.clickableAncestor()
    }

private val signOutLabels = arrayOf(
    "sign out", "log out", "logout", "se déconnecter", "déconnexion", "cerrar sesión", "abmelden",
    "sair", "disconnetti", "ログアウト", "退出登录", "登出", "로그아웃",
)
private val cancelLabels = arrayOf("cancel", "annuler")

internal fun List<AccessibilityNodeInfo>.signOutMenuControl(): AccessibilityNodeInfo? =
    if (nativeAccountControl(*cancelLabels) == null) nativeAccountControl(*signOutLabels) else null

internal fun List<AccessibilityNodeInfo>.confirmSignOutControl(): AccessibilityNodeInfo? {
    if (nativeAccountControl(*cancelLabels) == null) return null
    return firstNotNullOfOrNull { heading ->
        if (heading.isEditable || heading.isPassword || heading.isTranscriptContent() ||
            heading.labels.none(::isSignOutPrompt)) return@firstNotNullOfOrNull null

        // Use the nearest container shared by the prompt and Cancel, so a menu behind the dialog
        // cannot supply the confirmation action.
        val choices = generateSequence(heading.parent) { it.parent }.take(8)
            .map { container ->
                filter { node ->
                    node.windowId == heading.windowId &&
                        generateSequence(node) { it.parent }.take(12).any { it == container }
                }
            }
            .firstOrNull { it.nativeAccountControl(*cancelLabels) != null }
            ?: return@firstNotNullOfOrNull null
        val cancel = choices.nativeAccountControl(*cancelLabels)
        val buttons = choices.nativeAccountControls(signOutLabels).filter { it != cancel }.distinct().toList()
        buttons.singleOrNull() ?: buttons.singleOrNull { it.shortId == "button1" }
    }
}

private fun isSignOutPrompt(label: String): Boolean {
    val normalized = label.replace(whitespace, " ").trim()
    return (normalized.endsWith("?") &&
        normalized.dropLast(1).trimEnd() in setOf("sign out", "log out", "se déconnecter", "déconnexion")) ||
        normalized.startsWith("are you sure you want to sign out") ||
        normalized.startsWith("are you sure you want to log out") ||
        normalized.startsWith("voulez-vous vraiment vous déconnecter")
}
