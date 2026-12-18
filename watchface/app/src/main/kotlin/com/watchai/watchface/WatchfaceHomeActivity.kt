package com.watchai.watchface

import android.os.Bundle

/** Point d’entrée du cadran lorsqu’il est choisi comme écran d’accueil Android. */
class WatchfaceHomeActivity : WatchfaceActivity() {
    override val isHomeScreen: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // L'écran d'accueil est lancé par le système au démarrage et après un « forcer l'arrêt » :
        // c'est le bon endroit pour (re)lancer, SANS intervention de l'utilisateur, le service qui remet la
        // watchface devant à chaque extinction de l'écran. Avant, il fallait l'activer à la main.
        FaceSettings.setEnabled(this, true)
        WakeService.start(this)
        Kiosk.lockDown(this)
    }
}
