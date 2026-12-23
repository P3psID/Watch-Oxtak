package com.watchai.watchface.onboarding

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.icu.text.TimeZoneNames
import android.icu.util.TimeZone
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.watchai.watchface.R
import com.watchai.watchface.WatchfaceHomeActivity
import java.util.Locale

/**
 * Assistant du premier démarrage : langue, Wi-Fi (passable), fuseau horaire (passable).
 *
 * COMMENT IL PASSE AVANT LES AUTRES ÉCRANS D'ACCUEIL : dans le manifeste, il se déclare écran
 * d'accueil avec une priorité plus haute. Android n'accepte cette priorité que d'une application
 * système. Une fois terminé, il SE DÉSACTIVE lui-même : la watchface reprend sa place.
 *
 * Pour le rejouer : glissement vers la droite sur la watchface, puis « Reset » (voir [restart]).
 */
class OnboardingActivity : Activity() {

    /** L'ordre des étapes. HOME_ROLE n'a pas d'écran à nous : c'est une fenêtre d'Android (voir askHomeRole). */
    private enum class Step { WELCOME, LANGUAGE, WIFI, TIMEZONE, HOME_ROLE }

    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private var step = Step.WELCOME
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        resetIfRequested(intent)
        // L'étape est mémorisée : un changement de langue recrée l'écran, et la montre peut redémarrer.
        step = Step.entries.firstOrNull { it.name == prefs.getString(KEY_STEP, null) } ?: Step.WELCOME
        render()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null && resetIfRequested(intent)) goTo(Step.WELCOME)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        // Au retour des réglages Wi-Fi, ou dès que le réseau change, l'écran Wi-Fi se met à jour.
        val manager = getSystemService(ConnectivityManager::class.java)
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refreshWifi()
            override fun onLost(network: Network) = refreshWifi()
        }.also { manager.registerDefaultNetworkCallback(it) }
        if (step == Step.WIFI) render()
    }

    override fun onPause() {
        networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        networkCallback = null
        super.onPause()
    }

    private var shownWifiConnected = false

    private fun refreshWifi() = runOnUiThread {
        if (step == Step.WIFI && DeviceSettings.isWifiConnected(this) != shownWifiConnected) render()
    }

    /** « Retour » revient à l'étape précédente ; on ne quitte jamais l'assistant en cours de route. */
    @Deprecated("Suffisant ici : pas de navigation prédictive sur la montre.")
    override fun onBackPressed() {
        if (step != Step.WELCOME) goTo(Step.entries[step.ordinal - 1])
    }

    private fun resetIfRequested(intent: Intent): Boolean {
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable || !intent.getBooleanExtra("reset", false)) return false
        prefs.edit().clear().apply()
        return true
    }

    private fun goTo(next: Step) {
        step = next
        prefs.edit().putString(KEY_STEP, next.name).apply()
        render()
    }

    private fun next() {
        val following = Step.entries.getOrNull(step.ordinal + 1)
        if (following == null) completeOnboarding() else goTo(following)
    }

    /**
     * Dernière étape : faire de la watchface « l'appli d'accueil par défaut » d'Android (rôle HOME). Sans ce
     * réglage, le glissement rapide depuis le bas mène au bureau d'origine. L'appli n'a pas le droit de se
     * l'attribuer : Android affiche sa propre fenêtre de confirmation.
     *
     * Piège mesuré : après « Set as default », Android relance lui-même l'écran d'accueil de l'appli, c'est-à-dire
     * cet assistant, dans un NOUVEL écran ; l'ancien ne reçoit jamais la réponse. D'où l'étape mémorisée : le
     * nouvel écran revient ici, voit que c'est fait, et termine. La question n'est posée qu'une fois.
     */
    private fun askHomeRole() {
        val request = DeviceSettings.homeRoleRequest(this)
        if (request == null || prefs.getBoolean(KEY_ROLE_ASKED, false)) {
            completeOnboarding()
            return
        }
        prefs.edit().putBoolean(KEY_ROLE_ASKED, true).commit() // écrit tout de suite : l'écran peut être remplacé
        screen(title = null, content = View(this)) // fond noir derrière la fenêtre d'Android
        try {
            @Suppress("DEPRECATION") // suffisant ici : un seul résultat, dans cette activité
            startActivityForResult(request, REQUEST_HOME_ROLE)
        } catch (e: Exception) {
            Log.w(TAG, "fenêtre « appli d'accueil » indisponible", e)
            completeOnboarding()
        }
    }

    /** Réponse de la fenêtre d'Android, si cet écran est encore là pour la recevoir. */
    @Deprecated("Voir askHomeRole.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_HOME_ROLE) return
        Log.i(TAG, if (resultCode == RESULT_OK) "watchface = accueil par défaut" else "accueil par défaut refusé")
        completeOnboarding()
    }

    private fun completeOnboarding() {
        if (isFinishing) return // la réponse et la relance d'Android peuvent arriver toutes les deux
        Log.i(TAG, "assistant terminé (accueil par défaut : ${DeviceSettings.homeRoleRequest(this) == null})")
        prefs.edit().clear().apply()
        packageManager.setComponentEnabledSetting(
            ComponentName(this, OnboardingActivity::class.java),
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        startActivity(Intent(this, WatchfaceHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishAndRemoveTask()
    }

    // ---------------------------------------------------------------- les écrans

    private fun render() {
        when (step) {
            Step.WELCOME -> renderWelcome()
            Step.LANGUAGE -> renderLanguage()
            Step.WIFI -> renderWifi()
            Step.TIMEZONE -> renderTimeZone()
            Step.HOME_ROLE -> askHomeRole()
        }
    }

    private fun renderWelcome() {
        val greeting = text("Hello\nBonjour\nHola\n你好", 30f).apply { setLineSpacing(0f, 1.15f) }
        screen(title = null, content = greeting, primary = getString(R.string.onboarding_start) to { next() })
    }

    private fun renderLanguage() {
        val current = resources.configuration.locales[0]
        val rows = DeviceSettings.availableLanguages().map { locale ->
            val name = if (locale.language == "zh") locale.getDisplayName(locale) else locale.getDisplayLanguage(locale)
            val selected = locale.language == current.language &&
                (locale.language != "zh" || locale.country == current.country)
            row(name.replaceFirstChar { it.titlecase(locale) }, selected) { chooseLanguage(locale) }
        }
        screen(title = getString(R.string.onboarding_language_title), content = list(rows))
    }

    private fun chooseLanguage(locale: Locale) {
        if (locale.toLanguageTag() == resources.configuration.locales[0].toLanguageTag()) {
            next()
            return
        }
        // On mémorise l'étape SUIVANTE avant : le changement de langue recrée cet écran.
        prefs.edit().putString(KEY_STEP, Step.WIFI.name).apply()
        if (!DeviceSettings.setSystemLocale(locale)) showFailure()
        goTo(Step.WIFI)
    }

    private fun renderWifi() {
        shownWifiConnected = DeviceSettings.isWifiConnected(this)
        val status = text(
            getString(if (shownWifiConnected) R.string.onboarding_wifi_connected else R.string.onboarding_wifi_disconnected),
            18f,
        )
        val choose = row(getString(R.string.onboarding_wifi_choose), selected = false) {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status, MATCH_PARENT, WRAP_CONTENT)
            addView(choose, rowParams(top = 16))
        }
        screen(
            title = getString(R.string.onboarding_wifi_title),
            content = content,
            primary = getString(if (shownWifiConnected) R.string.onboarding_next else R.string.onboarding_later) to { next() },
        )
    }

    private fun renderTimeZone() {
        val locale = resources.configuration.locales[0]
        val names = TimeZoneNames.getInstance(locale)
        val now = System.currentTimeMillis()
        val current = TimeZone.getDefault().id
        val rows = DeviceSettings.zonesFor(locale.country).map { id ->
            val city = names.getExemplarLocationName(id) ?: id.substringAfterLast('/').replace('_', ' ')
            val minutes = TimeZone.getTimeZone(id).getOffset(now) / 60_000
            val offset = "GMT%+d".format(minutes / 60) +
                if (minutes % 60 != 0) ":%02d".format(Math.abs(minutes % 60)) else ""
            row("$city  ·  $offset", selected = id == current) {
                if (!DeviceSettings.setTimeZone(this, id)) showFailure()
                next()
            }
        }
        screen(
            title = getString(R.string.onboarding_timezone_title),
            content = list(rows),
            primary = getString(R.string.onboarding_later) to { next() },
        )
    }

    private fun showFailure() =
        Toast.makeText(this, R.string.onboarding_failed, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- briques d'affichage

    /** Mise en page commune : titre en haut, contenu défilant au milieu, bouton principal en bas. */
    private fun screen(title: String?, content: View, primary: Pair<String, () -> Unit>? = null) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        if (title != null) {
            root.addView(
                text(title, 19f).apply { typeface = Typeface.DEFAULT_BOLD },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) },
            )
        }
        val scroller = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(content, MATCH_PARENT, WRAP_CONTENT)
                },
            )
        }
        root.addView(scroller, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        if (primary != null) {
            val button = text(primary.first, 17f).apply {
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.BLACK)
                background = rounded(Color.WHITE)
                gravity = Gravity.CENTER
                isClickable = true
                setOnClickListener { primary.second() }
            }
            root.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })
        }
        setContentView(root)
        hideSystemBars()
    }

    private fun list(rows: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        rows.forEach { addView(it, rowParams(top = 0, bottom = 8)) }
    }

    private fun rowParams(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun row(label: String, selected: Boolean, onClick: () -> Unit) = text(label, 17f).apply {
        minHeight = dp(48)
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = rounded(if (selected) Color.rgb(21, 96, 189) else Color.rgb(34, 34, 34))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun text(value: String, size: Float) = TextView(this).apply {
        text = value
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(24).toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    companion object {
        private const val TAG = "Onboarding"
        private const val PREFS = "onboarding"
        private const val KEY_STEP = "step"
        private const val KEY_ROLE_ASKED = "home_role_asked"
        private const val REQUEST_HOME_ROLE = 1

        /**
         * Relance l'assistant depuis le début. Il s'était désactivé à la fin du premier passage : on le
         * réactive, ce qui le remet aussi devant la watchface jusqu'à ce qu'il soit terminé.
         */
        fun restart(context: Context) {
            Log.i(TAG, "assistant relancé depuis la watchface")
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, OnboardingActivity::class.java),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            context.startActivity(
                Intent(context, OnboardingActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
        }
    }
}
