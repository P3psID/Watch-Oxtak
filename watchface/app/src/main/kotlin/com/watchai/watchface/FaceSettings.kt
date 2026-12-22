package com.watchai.watchface

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** Réglages mémorisés sur la montre. */
object FaceSettings {

    private const val PREFS = "config"
    private const val KEY_PALETTE = "palette"
    private const val KEY_ENABLED = "enabled"

    fun palette(context: Context): FacePalette {
        val savedName = prefs(context).getString(KEY_PALETTE, null)
        return FacePalette.entries.firstOrNull { it.name == savedName } ?: FacePalette.ORIGINAL
    }

    fun setPalette(context: Context, palette: FacePalette) {
        prefs(context).edit().putString(KEY_PALETTE, palette.name).apply()
    }

    /** Le mode watchface (service qui surveille l'écran) est-il activé ? Sert aussi au redémarrage. */
    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun isDefaultHome(context: Context): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }

    fun shouldReturnOnWake(context: Context): Boolean = enabled(context) || isDefaultHome(context)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
