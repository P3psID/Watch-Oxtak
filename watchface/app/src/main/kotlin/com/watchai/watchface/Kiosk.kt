package com.watchai.watchface

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Verrouille la montre : l'utilisateur ne voit que la watchface et Oxtak. Chaque montre se verrouille
 * toute seule à chaque démarrage, sans PC.
 *
 * Applis récentes : un glissement depuis le bord bas, tenu un instant, les affiche. C'est le launcher
 * d'origine (Launcher3) qui les gère, avec le geste « retour à l'accueil ». On désactive UNIQUEMENT
 * l'activité des applis récentes : le glissement rapide ramène toujours à la watchface.
 * Ne PAS désactiver le launcher entier : ses gestes de navigation plantent en boucle (mesuré).
 * Réglage mémorisé par Android, donc l'appel suivant ne fait rien.
 *
 * Le bureau d'origine n'est pas accessible : aucun geste de la watchface n'y mène, et l'onboarding fait
 * de la watchface « l'appli d'accueil par défaut ». Le panneau du haut (réglages rapides) reste libre.
 * Il faut la permission CHANGE_COMPONENT_ENABLED_STATE, donc une appli système.
 */
object Kiosk {
    private const val TAG = "Kiosk"

    private val BLOCKED = listOf(
        ComponentName("com.android.launcher3", "com.android.quickstep.RecentsActivity"),
    )

    fun lockDown(context: Context) {
        val packageManager = context.packageManager
        for (component in BLOCKED) {
            try {
                if (packageManager.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) continue
                // Sans DONT_KILL_APP : le launcher d'origine redémarre et prend en compte le changement.
                packageManager.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, 0)
                Log.i(TAG, "désactivé : ${component.flattenToShortString()}")
            } catch (e: Exception) {
                // Composant absent (autre launcher) ou droit manquant : on ne bloque jamais la watchface pour ça.
                Log.w(TAG, "impossible de désactiver ${component.flattenToShortString()}", e)
            }
        }
    }
}
