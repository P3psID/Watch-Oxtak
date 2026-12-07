package com.watchai.watchface

import android.content.Context

/** Réglages mémorisés sur la montre. */
object FaceSettings {

    private const val PREFS = "config"
    private const val KEY_TARGET = "target"
    private const val KEY_ENABLED = "enabled"

    /** L'app que la watchface lance quand on la déverrouille. */
    const val DEFAULT_TARGET = "ai.x.grok.bot"

    fun target(context: Context): String =
        prefs(context).getString(KEY_TARGET, null) ?: DEFAULT_TARGET

    fun setTarget(context: Context, packageName: String) {
        prefs(context).edit().putString(KEY_TARGET, packageName).apply()
    }

    /** Le mode watchface (service qui surveille l'écran) est-il activé ? Sert aussi au redémarrage. */
    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
