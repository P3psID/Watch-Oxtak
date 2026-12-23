package com.watchai.watchface

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager

/**
 * Oxtak pilote l'appli Grok Bot grâce à un service d'accessibilité. Android l'éteint quand Oxtak est
 * réinstallée, et il fallait le rallumer à la main dans les réglages. La watchface le rallume elle-même.
 *
 * Le service est trouvé dans ce qu'Oxtak déclare à Android : rien n'est écrit en dur, un renommage côté
 * Oxtak ne casse rien. Il faut la permission WRITE_SECURE_SETTINGS, donc une appli système.
 */
object OxtakSetup {
    private const val TAG = "OxtakSetup"
    private const val OXTAK = "com.oxtak.grokaudit"

    fun enableAccessibility(context: Context) {
        try {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return
            val oxtakServices = manager.installedAccessibilityServiceList
                .map { it.resolveInfo.serviceInfo }
                .filter { it.packageName == OXTAK }
                .map { ComponentName(it.packageName, it.name) }
            if (oxtakServices.isEmpty()) return // Oxtak absente : rien à faire

            val resolver = context.contentResolver
            val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':')
                .mapNotNull { ComponentName.unflattenFromString(it) }
                .toMutableSet() // garde l'ordre et les services des autres applis
            val missing = oxtakServices.filter { it !in enabled }
            val accessibilityOn = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            if (missing.isEmpty() && accessibilityOn) return

            enabled += missing
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                enabled.joinToString(":") { it.flattenToString() },
            )
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "accessibilité d'Oxtak activée : ${missing.joinToString { it.flattenToShortString() }}")
        } catch (e: Exception) {
            // Droit manquant (appli pas installée en appli système) : la watchface continue sans.
            Log.w(TAG, "impossible d'activer l'accessibilité d'Oxtak", e)
        }
    }
}
