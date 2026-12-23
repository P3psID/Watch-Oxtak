package com.watchai.watchface

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/**
 * Fait du 2e bouton physique de la montre un bouton « retour », dans toutes les applis.
 *
 * Ce bouton (périphérique « rotary_key ») envoie la touche F1, qu'aucune appli n'utilise. Un service
 * d'accessibilité voit les touches physiques AVANT les applis : on intercepte F1 et on demande à Android
 * l'action « retour », comme le geste habituel. Les autres touches passent sans changement. Le service ne
 * lit rien d'autre : ni l'écran, ni le texte (voir res/xml/back_button_service.xml).
 *
 * Il est activé par la watchface elle-même (AccessibilitySetup), sans PC.
 * Plus tard, dans la ROM, un fichier de touches (« key 59 BACK ») pourra remplacer ce service.
 */
class BackButtonService : AccessibilityService() {

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_F1) return false // les autres touches suivent leur chemin
        // Un appui = un « retour », au relâchement ; l'enfoncement (et sa répétition si on le tient) est avalé.
        if (event.action == KeyEvent.ACTION_UP) performGlobalAction(GLOBAL_ACTION_BACK)
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit
}
