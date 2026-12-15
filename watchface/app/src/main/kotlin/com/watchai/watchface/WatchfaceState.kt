package com.watchai.watchface

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import java.util.TimeZone

/**
 * Tout ce que la watchface affiche, regroupé en un seul objet.
 * Le dessin ne lit jamais le système lui-même : il reçoit cet objet. Ça permet de fabriquer
 * n'importe quel état à la main (aperçu, tests) sans avoir à vider la batterie ou couper le Wi-Fi.
 */
data class WatchfaceState(
    val timeMillis: Long,
    val zone: TimeZone = TimeZone.getDefault(),
    val batteryPercent: Int,
    val charging: Boolean,
    /** -1 = pas connecté en Wi-Fi ; 1 à 4 = nombre de barres de signal allumées. */
    val wifiLevel: Int,

    val palette: FacePalette = FacePalette.ORIGINAL,
)

/** Lit l'état réel de l'appareil : heure, batterie, Wi-Fi. */
object SystemState {

    fun read(context: Context): WatchfaceState {
        val app = context.applicationContext

        // La batterie est une diffusion « collante » : registerReceiver(null, ...) renvoie
        // directement le dernier état connu, sans installer d'écouteur.
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else 100
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

        return WatchfaceState(
            timeMillis = System.currentTimeMillis(),
            batteryPercent = percent.coerceIn(0, 100),
            charging = charging,
            wifiLevel = readWifiLevel(app),
            palette = FaceSettings.palette(app),
        )
    }

    // connectionInfo est marqué « obsolète » depuis Android 12 mais reste la lecture la plus simple
    // de la force du signal sans permission de localisation.
    @Suppress("DEPRECATION")
    private fun readWifiLevel(context: Context): Int {
        try {
            val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return -1
            val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return -1
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return -1

            // Connecté : au moins une barre allumée, même si le signal est très faible.
            val rssi = context.getSystemService(WifiManager::class.java)?.connectionInfo?.rssi ?: return 1
            return when {
                rssi >= -55 -> 4
                rssi >= -65 -> 3
                rssi >= -75 -> 2
                else -> 1
            }
        } catch (e: SecurityException) {
            return -1
        }
    }
}
