package com.watchai.watchface

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Le 2e bouton physique de la montre :
 * - dans Oxtak (et Grok Bot, qu'Oxtak affiche par-dessous) : retour au cadran, comme le glissement depuis
 *   le bas. Oxtak ne gère pas « retour » lui-même ;
 * - partout ailleurs (réglages, onboarding, fenêtres d'Android) : « retour ».
 *
 * Ce bouton (périphérique « rotary_key ») envoie la touche F1, qu'aucune appli n'utilise. Certaines ROM la
 * traduisent déjà en « retour » (mesuré sur la montre de Samuel : /system/usr/keylayout/rotary_key.kl
 * contient « key 59 BACK ») ; ce « retour » arrivait alors à Grok Bot, sous Oxtak, qui n'en fait rien.
 * Un service d'accessibilité voit les touches physiques AVANT les applis : on intercepte le bouton sous
 * ses deux formes et on demande à Android l'action voulue. Les autres touches, et le « retour » venu
 * d'ailleurs, passent sans changement. Le service ne lit ni l'écran ni le texte
 * (voir res/xml/back_button_service.xml).
 *
 * L'appli au premier plan est demandée à Android AU MOMENT de l'appui (permission système REAL_GET_TASKS).
 * Mesuré : suivre les changements de fenêtre ne suffisait pas, Android recrée parfois le service en cours de
 * route et il perdait cette information.
 *
 * Il est activé par la watchface elle-même (AccessibilitySetup), sans PC.
 */
class BackButtonService : AccessibilityService() {

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!event.isWatchButton()) return false // les autres touches suivent leur chemin
        // Un appui = une action, au relâchement ; l'enfoncement (et sa répétition si on le tient) est avalé.
        if (event.action == KeyEvent.ACTION_UP) {
            val app = foregroundApp()
            val home = app in GO_HOME_FROM
            Log.i(TAG, "bouton dans $app : ${if (home) "accueil" else "retour"}")
            performGlobalAction(if (home) GLOBAL_ACTION_HOME else GLOBAL_ACTION_BACK)
        }
        return true
    }

    /** Le 2e bouton : F1, ou « retour » quand la ROM le traduit ainsi (il vient alors de « rotary_key »). */
    private fun KeyEvent.isWatchButton(): Boolean =
        keyCode == KeyEvent.KEYCODE_F1 || (keyCode == KeyEvent.KEYCODE_BACK && device?.name == BUTTON_DEVICE)

    /** L'appli de la tâche au premier plan (le panneau du haut, par-dessus, n'en est pas une). */
    @Suppress("DEPRECATION") // limitée aux tâches de l'appli SAUF avec REAL_GET_TASKS, accordée aux applis système
    private fun foregroundApp(): String? = try {
        getSystemService(ActivityManager::class.java)?.getRunningTasks(1)?.firstOrNull()?.topActivity?.packageName
    } catch (e: SecurityException) {
        Log.w(TAG, "appli au premier plan illisible", e)
        null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private companion object {
        const val TAG = "BackButton"

        /** Le périphérique d'entrée du 2e bouton, d'après le noyau de la montre. */
        const val BUTTON_DEVICE = "rotary_key"

        /** Applis d'où le bouton ramène au cadran au lieu de faire « retour ». */
        val GO_HOME_FROM = setOf("com.oxtak.grokaudit", "ai.x.grok.bot")
    }
}
