package com.watchai.watchface

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Relance la surveillance si le cadran est l'accueil ou si le mode est activé. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && FaceSettings.shouldReturnOnWake(context)) {
            WakeService.start(context)
        }
    }
}
