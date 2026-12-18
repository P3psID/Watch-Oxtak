package com.watchai.watchface

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Verrouille la montre pour que l'utilisateur ne voie QUE la watchface.
 *
 * Problème : un glissement depuis le bord bas de l'écran, tenu un instant, ouvre l'écran des applis
 * récentes. Ce n'est pas notre appli qui l'affiche mais le launcher d'origine (Launcher3), qui gère aussi
 * le geste « retour à l'accueil ».
 *
 * Solution : on désactive UNIQUEMENT l'activité des applis récentes. Le geste d'accueil continue de
 * marcher (un glissement rapide ramène à la watchface), mais plus rien ne s'affiche en le maintenant.
 * Mesuré sur la montre : sans cette activité, aucun plantage, le glissement rapide revient à l'accueil.
 *
 * Il faut la permission CHANGE_COMPONENT_ENABLED_STATE, donc une appli installée en appli système.
 * Le réglage est mémorisé par Android : l'appel suivant ne fait rien. Après une remise à zéro d'usine,
 * il se réapplique tout seul au premier lancement.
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
