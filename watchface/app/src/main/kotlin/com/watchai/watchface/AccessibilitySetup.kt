package com.watchai.watchface

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager

/**
 * Allume les services d'accessibilité dont la montre a besoin, sans passer par les réglages :
 * - celui d'Oxtak, qui pilote l'appli Grok Bot. Android l'éteint quand Oxtak est réinstallée ;
 * - le nôtre, BackButtonService, qui fait du 2e bouton physique un bouton « retour ».
 *
 * Les services sont trouvés dans ce que chaque appli déclare à Android : rien n'est écrit en dur, un
 * renommage côté Oxtak ne casse rien. Appelé à chaque affichage du cadran : un service éteint (par
 * l'utilisateur ou par une réinstallation) est rallumé aussitôt. Il faut la permission WRITE_SECURE_SETTINGS,
 * donc une appli système.
 */
object AccessibilitySetup {
    private const val TAG = "AccessibilitySetup"
    private const val OXTAK = "com.oxtak.grokaudit"

    fun enableServices(context: Context) {
        try {
            val owners = setOf(OXTAK, context.packageName)
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return
            val wanted = manager.installedAccessibilityServiceList
                .map { it.resolveInfo.serviceInfo }
                .filter { it.packageName in owners }
                .map { ComponentName(it.packageName, it.name) }
            if (wanted.isEmpty()) return

            val resolver = context.contentResolver
            val enabled = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                .split(':')
                .mapNotNull { ComponentName.unflattenFromString(it) }
                .toMutableSet() // garde l'ordre et les services des autres applis
            val missing = wanted.filter { it !in enabled }
            val accessibilityOn = Settings.Secure.getInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            if (missing.isEmpty() && accessibilityOn) return

            enabled += missing
            Settings.Secure.putString(
                resolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                enabled.joinToString(":") { it.flattenToString() },
            )
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i(TAG, "services d'accessibilité activés : ${missing.joinToString { it.flattenToShortString() }}")
        } catch (e: Exception) {
            // Droit manquant (appli pas installée en appli système) : la watchface continue sans.
            Log.w(TAG, "impossible d'activer les services d'accessibilité", e)
        }
    }
}
