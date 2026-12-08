package com.watchai.webtest

import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Garde la page grok.com VIVANTE, même quand l'activité est détruite.
 *
 * Pourquoi : sur cette montre, charger grok.com coûte ~49 s de calcul JavaScript (mesuré), à chaque
 * chargement, cache ou non. Le seul moyen de ne pas payer ces 49 s est de ne PAS recharger la page.
 * Or une WebView créée dans une activité disparaît avec elle (retour, recréation, arrêt par le système).
 *
 * Principe : la WebView vit dans ce singleton, donc aussi longtemps que le processus de l'appli
 * (que [KeepAliveService] protège). Chaque nouvelle activité la RATTACHE à sa vue, puis la DÉTACHE en
 * se détruisant, sans appeler web.destroy().
 *
 * Le piège : une WebView garde une référence à son Context. On la crée donc avec un
 * [MutableContextWrapper] dont on change la base : l'activité tant qu'elle est affichée, puis le
 * contexte de l'application, pour ne pas retenir une activité détruite (fuite de mémoire).
 */
object PageHolder {
    private const val TAG = "WebTest"

    private var web: WebView? = null
    private var appContext: Context? = null

    /** Script de rustine à injecter à la main si WebView ne sait pas le faire au démarrage du document. */
    @Volatile var fallbackScript: String? = null

    class Acquired(val web: WebView, val fresh: Boolean)

    /** Rend la WebView conservée (rattachée à [activity]) ou en crée une nouvelle (fresh = true). */
    fun acquire(activity: Activity): Acquired {
        appContext = activity.applicationContext
        val existing = web
        if (existing != null) {
            // Android crée parfois la NOUVELLE activité AVANT de détruire l'ancienne (relance avec
            // clear-task, par exemple) : la page est alors encore dans la vue de l'ancienne. On l'en retire.
            (existing.parent as? ViewGroup)?.removeView(existing)
            (existing.context as MutableContextWrapper).baseContext = activity
            return Acquired(existing, fresh = false)
        }
        val created = WebView(MutableContextWrapper(activity))
        web = created
        return Acquired(created, fresh = true)
    }

    fun owns(w: WebView): Boolean = w === web

    /** À l'arrêt de l'activité : on garde la page en vie, mais on coupe tout lien avec l'activité. */
    fun release(w: WebView) {
        if (w !== web) return
        (w.parent as? ViewGroup)?.removeView(w)
        (w.context as? MutableContextWrapper)?.baseContext = appContext ?: return
        // Plus d'activité : ces clients sont sans lien avec elle. Surtout onRenderProcessGone, qui DOIT
        // être traité, sinon Android arrête toute l'appli quand le processus de rendu meurt.
        w.webViewClient = detachedClient
        w.webChromeClient = WebChromeClient()
    }

    /** Page irrécupérable (processus de rendu mort) : on la détruit ; la prochaine activité en crée une neuve. */
    fun discard(w: WebView) {
        if (w === web) web = null
        (w.parent as? ViewGroup)?.removeView(w)
        runCatching { w.destroy() }
        Log.w(TAG, "page conservée détruite")
    }

    private val detachedClient = object : WebViewClient() {
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "processus de rendu arrêté pendant qu'aucune activité n'était affichée (crash=${detail.didCrash()})")
            Handler(Looper.getMainLooper()).post { discard(view) }
            return true
        }
    }
}
