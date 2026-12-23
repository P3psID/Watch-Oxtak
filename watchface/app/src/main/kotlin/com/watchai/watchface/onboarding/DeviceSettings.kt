package com.watchai.watchface.onboarding

import android.app.AlarmManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.icu.util.TimeZone
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.LocaleList
import android.provider.Settings
import android.util.Log
import java.util.Locale

/**
 * Les réglages SYSTÈME que l'onboarding modifie : langue et fuseau horaire de la montre.
 *
 * Une application ordinaire n'a pas le droit de les changer. Ça ne marche que si l'appli est installée
 * en application système (/system/priv-app) avec ses permissions déclarées : voir le dossier
 * `watchface/system/`. Chaque fonction renvoie false au lieu de planter quand le droit manque.
 */
object DeviceSettings {
    private const val TAG = "Onboarding"

    /**
     * La demande à présenter pour devenir l'appli d'accueil par défaut (rôle HOME), ou null si la
     * watchface l'est déjà, ou si Android ne gère pas ce rôle (avant Android 10).
     */
    fun homeRoleRequest(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roles = context.getSystemService(RoleManager::class.java) ?: return null
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return null
        return roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
    }

    /** Langues proposées en premier, dans cet ordre (si la ROM les contient). */
    private val MAIN_LANGUAGES = listOf(
        "en-US", "fr-FR", "es-ES", "de-DE", "it-IT", "pt-BR", "zh-CN", "zh-TW", "ja-JP", "ko-KR",
    )

    /** Fuseaux proposés après ceux du pays de la langue choisie. */
    private val MAIN_ZONES = listOf(
        "Pacific/Honolulu", "America/Anchorage", "America/Los_Angeles", "America/Denver",
        "America/Chicago", "America/New_York", "America/Sao_Paulo", "Europe/London",
        "Europe/Paris", "Europe/Berlin", "Europe/Athens", "Europe/Moscow", "Africa/Cairo",
        "Asia/Dubai", "Asia/Kolkata", "Asia/Bangkok", "Asia/Shanghai", "Asia/Tokyo",
        "Australia/Sydney", "Pacific/Auckland",
    )

    /** Les langues réellement présentes dans le système, les principales d'abord. */
    fun availableLanguages(): List<Locale> {
        val inRom = Resources.getSystem().assets.locales
            .filter { it.isNotEmpty() && !it.endsWith("XA") && !it.endsWith("XB") } // pseudo-langues de test
            .map { Locale.forLanguageTag(it) }
        val main = MAIN_LANGUAGES.map { Locale.forLanguageTag(it) }.filter { wanted ->
            inRom.any { it.language == wanted.language }
        }
        val mainCodes = main.map { it.language }.toSet()
        val others = inRom.filter { it.language !in mainCodes }
            .distinctBy { it.language }
            .sortedBy { it.getDisplayLanguage(it).lowercase(it) }
        return main + others
    }

    /** Change la langue de toute la montre. Android recrée ensuite les écrans dans la nouvelle langue. */
    fun setSystemLocale(locale: Locale): Boolean = try {
        // Aucune API publique ne fait ça : on appelle celle des Réglages Android. L'appli doit être
        // système ET exemptée des restrictions d'API cachées (fichier sysconfig).
        Class.forName("com.android.internal.app.LocalePicker")
            .getMethod("updateLocales", LocaleList::class.java)
            .invoke(null, LocaleList(locale))
        true
    } catch (e: Exception) {
        Log.e(TAG, "impossible de changer la langue système en ${locale.toLanguageTag()}", e)
        false
    }

    /** Fuseaux à proposer : ceux du pays d'abord, puis les grandes villes, triées par décalage. */
    fun zonesFor(country: String): List<String> {
        val local = if (country.length == 2) {
            MAIN_ZONES.filter { TimeZone.getRegion(it) == country }
                .ifEmpty { TimeZone.getAvailableIDs(country).filter { '/' in it }.take(1) }
        } else {
            emptyList()
        }
        val now = System.currentTimeMillis()
        val others = MAIN_ZONES.filter { it !in local }.sortedBy { TimeZone.getTimeZone(it).getOffset(now) }
        return local + others
    }

    /** Applique le fuseau et coupe le réglage automatique, qui pourrait l'écraser. */
    fun setTimeZone(context: Context, id: String): Boolean = try {
        Settings.Global.putInt(context.contentResolver, Settings.Global.AUTO_TIME_ZONE, 0)
        context.getSystemService(AlarmManager::class.java).setTimeZone(id)
        true
    } catch (e: Exception) {
        Log.e(TAG, "impossible de changer le fuseau en $id", e)
        false
    }

    fun isWifiConnected(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }
}
