package com.watchai.watchface

import android.os.Bundle

/** Point d’entrée du cadran lorsqu’il est choisi comme écran d’accueil Android. */
class WatchfaceHomeActivity : WatchfaceActivity() {
    override val isHomeScreen: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // L'écran d'accueil est lancé par le système à chaque démarrage : la montre se verrouille toute seule.
        Kiosk.lockDown(this)
    }

    override fun onStart() {
        super.onStart()
        if (FaceSettings.shouldReturnOnWake(this)) WakeService.start(this)
    }

    override fun onResume() {
        super.onResume()
        // À chaque retour sur le cadran : rattrape une réinstallation d'Oxtak sans attendre un redémarrage.
        OxtakSetup.enableAccessibility(this)
    }
}
