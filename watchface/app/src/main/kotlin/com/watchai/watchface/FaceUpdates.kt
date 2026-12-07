package com.watchai.watchface

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build

/**
 * Prévient quand quelque chose que la watchface affiche change : la minute, l'heure réglée à la main,
 * la batterie, le Wi-Fi. Partagé par le fond d'écran animé et par l'écran plein écran.
 *
 * On n'écoute que pendant que la watchface est visible, pour ne pas consommer de batterie pour rien.
 */
class FaceUpdates(context: Context, private val onChange: () -> Unit) {

    private val appContext = context.applicationContext
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onChange()
    }

    @Suppress("DEPRECATION")
    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)          // une fois par minute
            addAction(Intent.ACTION_TIME_CHANGED)       // l'heure a été réglée à la main
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(ConnectivityManager.CONNECTIVITY_ACTION)
            addAction(WifiManager.RSSI_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
        registered = true
    }

    fun stop() {
        if (!registered) return
        appContext.unregisterReceiver(receiver)
        registered = false
    }
}
