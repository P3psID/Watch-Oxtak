package com.watchai.watchface

/** Point d’entrée du cadran lorsqu’il est choisi comme écran d’accueil Android. */
class WatchfaceHomeActivity : WatchfaceActivity() {
    override val isHomeScreen: Boolean = true

    override fun onStart() {
        super.onStart()
        if (FaceSettings.shouldReturnOnWake(this)) WakeService.start(this)
    }
}
