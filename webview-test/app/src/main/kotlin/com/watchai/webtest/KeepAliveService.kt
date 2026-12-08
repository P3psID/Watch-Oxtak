package com.watchai.webtest

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Service au premier plan dont le seul rôle est de garder le PROCESSUS de l'appli en vie.
 *
 * Pourquoi : la page grok.com est conservée dans [PageHolder], donc dans la mémoire du processus.
 * Sans ce service, quand l'activité n'est plus affichée, Android classe le processus « en cache » et le
 * tue dès que la mémoire manque (la montre est en mode low_ram, 1,9 Go) : on perdrait la page et on
 * repayerait ~49 s de chargement. Un service au premier plan est le dernier processus qu'Android tue.
 *
 * Contrepartie : une notification permanente (discrète : importance minimale).
 */
class KeepAliveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "WatchAI actif", NotificationManager.IMPORTANCE_MIN),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("WatchAI")
            .setContentText("Grok est prêt")
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        return START_STICKY // si le système arrête quand même le service, il le relance
    }

    private companion object {
        const val CHANNEL = "keepalive"
        const val NOTIFICATION_ID = 1
    }
}
