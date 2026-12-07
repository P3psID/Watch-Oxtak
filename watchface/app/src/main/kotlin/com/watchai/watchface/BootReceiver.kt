package com.watchai.watchface

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Relance la surveillance de l'écran après un redémarrage de la montre, si elle était activée. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && FaceSettings.enabled(context)) {
            WakeService.start(context)
        }
    }
}
