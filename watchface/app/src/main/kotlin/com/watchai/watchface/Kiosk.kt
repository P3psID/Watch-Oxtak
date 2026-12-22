package com.watchai.watchface

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log

/**
 * Verrouille la montre : l'utilisateur ne voit que la watchface et Oxtak. Remplace l'ancien script adb,
 * chaque montre se verrouille toute seule à chaque démarrage, sans PC.
 *
 * 1. Applis récentes : un glissement depuis le bord bas, tenu un instant, les affiche. C'est le launcher
 *    d'origine (Launcher3) qui les gère, avec le geste « retour à l'accueil ». On désactive UNIQUEMENT
 *    l'activité des applis récentes : le glissement rapide ramène toujours à la watchface.
 *    Ne PAS désactiver le launcher entier : ses gestes de navigation plantent en boucle (mesuré).
 *    Réglage mémorisé par Android, donc l'appel suivant ne fait rien.
 * 2. Panneau du haut (notifications, réglages rapides) : on interdit de le dérouler. Android oublie ce
 *    blocage quand notre processus s'arrête ou que la montre redémarre : d'où l'appel depuis l'écran
 *    d'accueil ET depuis WakeService, qui sont relancés dans ces deux cas.
 *
 * Le bureau d'origine n'est plus accessible : aucun geste de la watchface n'y mène.
 * Il faut les permissions CHANGE_COMPONENT_ENABLED_STATE et STATUS_BAR, donc une appli système.
 */
object Kiosk {
    private const val TAG = "Kiosk"

    private val BLOCKED = listOf(
        ComponentName("com.android.launcher3", "com.android.quickstep.RecentsActivity"),
    )

    /** StatusBarManager.DISABLE_EXPAND : constante d'une API cachée d'Android. */
    private const val DISABLE_EXPAND = 0x00010000

    fun lockDown(context: Context) {
        disableRecents(context)
        blockStatusBar(context)
    }

    private fun disableRecents(context: Context) {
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

    private fun blockStatusBar(context: Context) {
        try {
            // Le contexte de l'APPLICATION : le blocage reste actif tant que le processus vit, pas seulement
            // tant que l'écran qui l'a demandé est ouvert. Méthode cachée : autorisée par le fichier sysconfig.
            val statusBar = context.applicationContext.getSystemService("statusbar") ?: return
            statusBar.javaClass.getMethod("disable", Int::class.javaPrimitiveType).invoke(statusBar, DISABLE_EXPAND)
            Log.i(TAG, "panneau du haut bloqué")
        } catch (e: Exception) {
            Log.w(TAG, "impossible de bloquer le panneau du haut", e)
        }
    }
}
