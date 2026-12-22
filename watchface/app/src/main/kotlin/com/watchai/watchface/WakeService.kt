package com.watchai.watchface

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import android.util.Log

/**
 * Garantit que la watchface est la première chose vue quand on rallume la montre.
 *
 * - Écran qui S'ÉTEINT : on remet la watchface devant. L'écran est noir à ce moment-là : l'utilisateur
 *   ne voit rien (état 1), mais la watchface est prête pour le prochain appui sur le bouton (état 2).
 * - Écran qui S'ALLUME : on vérifie une seconde fois, au cas où le premier lancement aurait échoué.
 *
 * Android interdit d'écouter ces deux événements depuis le manifeste : il faut un service qui reste
 * en vie, d'où la notification obligatoire (service « au premier plan »).
 */
class WakeService : Service() {

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val isHome = FaceSettings.isDefaultHome(context)
            if (!isHome && !FaceSettings.enabled(context)) {
                stopSelf()
                return
            }
            Log.i(TAG, "${intent.action} -> watchface")
            WatchfaceActivity.show(context, asHome = isHome)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification())
        registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
        )
        // Le service redémarre aussi seul après un arrêt du processus : on reverrouille à ce moment-là.
        Kiosk.lockDown(this)
        Log.i(TAG, "service démarré")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        unregisterReceiver(receiver)
        Log.i(TAG, "service arrêté")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Watchface", NotificationManager.IMPORTANCE_MIN)
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("Watchface active")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "WakeService"
        private const val CHANNEL_ID = "watchface"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            context.startForegroundService(Intent(context, WakeService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeService::class.java))
        }
    }
}
