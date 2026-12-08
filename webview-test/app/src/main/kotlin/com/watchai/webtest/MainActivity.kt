package com.watchai.webtest

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.http.SslError
import android.os.Bundle
import android.os.Message
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject

/**
 * Appli de TEST : affiche grok.com en plein écran dans la WebView du système (celle de la montre
 * est en version 109) et journalise tout ce qui peut empêcher le site de marcher :
 * erreurs de chargement, erreurs JavaScript, permission du micro, fenêtres de connexion (popups).
 *
 * Aucun contenu de page n'est lu ni envoyé ailleurs : on ne journalise que des adresses et des erreurs.
 * Journal : adb logcat -s WebTest
 */
class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var overlay: TextView
    private var popup: WebView? = null
    private var pendingMicRequest: PermissionRequest? = null
    private val lines = ArrayDeque<String>()
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }

    /** L'encart de diagnostic est éteint par défaut : am start --ez overlay true pour l'allumer. */
    private var overlayEnabled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // Inspection à distance (chrome://inspect) : seulement pour une version de débogage.
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debuggable) WebView.setWebContentsDebuggingEnabled(true)

        // La WebView (et donc la page) n'appartient pas à l'activité : elle vit dans PageHolder, tant que
        // le processus vit. Une activité neuve la RATTACHE ; seule la toute première la crée et charge grok.com.
        val acquired = PageHolder.acquire(this)
        web = acquired.web
        if (acquired.fresh) {
            configure(web)
            web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        } else {
            // Page déjà chargée : seuls les clients (liés à CETTE activité) sont à remettre.
            web.webViewClient = pageClient()
            web.webChromeClient = chromeClient()
            Log.i(TAG, "page conservée rattachée : pas de rechargement")
        }
        keepProcessAlive()

        overlay = TextView(this).apply {
            textSize = 9f
            setTextColor(Color.WHITE)
            setBackgroundColor(0xCC000000.toInt())
            typeface = Typeface.MONOSPACE
            setPadding(6, 4, 6, 4)
            visibility = View.GONE
            setOnClickListener { visibility = View.GONE }
        }

        root = FrameLayout(this)
        root.addView(web, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.addView(
            overlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP),
        )
        // Deux bandes tactiles étroites sur les bords, car la montre n'a pas forcément de touche Retour :
        // balayage vers la droite depuis le bord gauche = retour ; depuis le bord droit vers la gauche = accueil.
        addEdgeStrip(Gravity.START) { goBackOrHome() }
        addEdgeStrip(Gravity.END) { closePopup(); web.loadUrl(HOME) }
        setContentView(root)

        overlayEnabled = intent.getBooleanExtra("overlay", false)
        val pkg = WebView.getCurrentWebViewPackage()
        log("WebView ${pkg?.packageName} ${pkg?.versionName}; debug=$debuggable", show = true)

        if (acquired.fresh) web.loadUrl(targetUrl(intent))
        else intent.getStringExtra("url")?.let { web.loadUrl(it) }
    }

    /** Service au premier plan : empêche Android de tuer le processus, donc de perdre la page conservée. */
    private fun keepProcessAlive() {
        try {
            startForegroundService(Intent(this, KeepAliveService::class.java))
        } catch (e: Exception) {
            Log.w(TAG, "service de maintien non démarré", e)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        overlayEnabled = intent.getBooleanExtra("overlay", overlayEnabled)
        intent.getStringExtra("url")?.let { web.loadUrl(targetUrl(intent)) }
    }

    /**
     * Adresse sans paramètres ni fragment : lors d'une connexion, ils peuvent contenir des codes
     * ou des jetons, qui ne doivent jamais finir dans le journal.
     */
    private fun safe(url: String?): String {
        if (url == null) return "?"
        val cut = url.indexOfFirst { it == '?' || it == '#' }
        return if (cut < 0) url else url.substring(0, cut) + "?[masqué]"
    }

    private val queryInText = Regex("""[?#][^\s'")]*""")

    private fun targetUrl(i: Intent): String = i.getStringExtra("url") ?: HOME

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun addEdgeStrip(side: Int, action: () -> Unit) {
        val strip = View(this)
        var startX = 0f
        strip.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> startX = e.rawX
                MotionEvent.ACTION_UP -> {
                    val moved = e.rawX - startX
                    val inward = if (side == Gravity.START) moved else -moved
                    if (inward > dp(60)) action()
                }
            }
            true
        }
        root.addView(strip, FrameLayout.LayoutParams(dp(20), ViewGroup.LayoutParams.MATCH_PARENT, side))
    }

    private fun goBackOrHome() {
        when {
            popup != null -> closePopup()
            web.canGoBack() -> web.goBack()
            else -> web.loadUrl(HOME)
        }
    }

    // ---------------------------------------------------------------- configuration de la WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure(w: WebView) {
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = false
        }
        // Les cookies (y compris tiers) sont indispensables à une connexion par X.
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(w, true)
        }
        w.webViewClient = pageClient()
        w.webChromeClient = chromeClient()
        installCompat(w)
    }

    // ---------------------------------------------------------------- rustines et style injectés

    /** Rustine JavaScript + feuille de style maison, lues dans assets/. */
    private val compatScript: String by lazy {
        val js = listOf("polyfills.js", "dom-tweaks.js").joinToString("\n") { name ->
            runCatching { assets.open(name).bufferedReader().use { it.readText() } }.getOrDefault("")
        }
        val css = runCatching { assets.open("override.css").bufferedReader().use { it.readText() } }.getOrDefault("")
        // La feuille de style est ajoutée par la CSSOM (adoptedStyleSheets), que la politique de sécurité
        // du site (CSP) n'empêche pas, contrairement à une balise <style> ajoutée en ligne.
        val cssLoader = if (css.isBlank()) "" else
            "try{const s=new CSSStyleSheet();s.replaceSync(${JSONObject.quote(css)});" +
                "document.adoptedStyleSheets=[...document.adoptedStyleSheets,s];}catch(e){}"
        "$js\n;(()=>{$cssLoader})();"
    }

    // Si la WebView ne sait pas exécuter un script au démarrage du document, le repli (onPageStarted)
    // est mémorisé dans PageHolder.fallbackScript : il doit survivre à l'activité, comme la page.
    private fun installCompat(w: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(w, compatScript, COMPAT_ORIGINS)
            Log.i(TAG, "rustine : exécutée au démarrage du document")
        } else {
            PageHolder.fallbackScript = compatScript
            log("rustine : repli (onPageStarted), moins fiable", show = true)
        }
    }

    private fun pageClient() = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme
            if (scheme == "http" || scheme == "https") return false
            log("schéma bloqué : $scheme", show = true)
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            log("début ${safe(url)}")
            PageHolder.fallbackScript?.let { view.evaluateJavascript(it, null) }
        }

        override fun onPageFinished(view: WebView, url: String) {
            log("fini ${safe(url)}")
            CookieManager.getInstance().flush()
            probe(view)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            val msg = "ERREUR ${error.errorCode} ${error.description} ${safe(request.url.toString())}"
            if (request.isForMainFrame) log(msg, show = true) else Log.w(TAG, msg)
        }

        // Toutes les réponses d'erreur (4xx/5xx), pas seulement celles de la page : c'est ainsi qu'on voit
        // quelle requête d'une connexion échoue.
        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            val msg = "HTTP ${response.statusCode} ${request.method} ${safe(request.url.toString())}"
            if (request.isForMainFrame) log(msg, show = true) else Log.w(TAG, msg)
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel() // on ne passe jamais outre une erreur de certificat
            log("SSL ${error.primaryError} ${safe(error.url)}", show = true)
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            log("processus de rendu arrêté (crash=${detail.didCrash()})", show = true)
            // Page irrécupérable : on la détruit pour que l'activité recréée en fabrique une neuve.
            runOnUiThread { PageHolder.discard(view); recreate() }
            return true
        }
    }

    private fun chromeClient() = object : WebChromeClient() {
        override fun onConsoleMessage(m: ConsoleMessage): Boolean {
            // Seulement dans le journal Android (jamais à l'écran) : la plupart de ces erreurs sont du bruit
            // (publicités et mesures bloquées par la politique de sécurité du site).
            val text = m.message().replace(queryInText, "?[masqué]")
            Log.d(TAG, "console ${m.messageLevel()} $text (${safe(m.sourceId())}:${m.lineNumber()})")
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            runOnUiThread { handleWebPermission(request) }
        }

        // Fenêtre de connexion (popup) : on l'affiche PAR-DESSUS la page, ce qui garde le lien
        // window.opener dont dépendent la plupart des connexions OAuth.
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val child = WebView(this@MainActivity)
            configure(child)
            popup?.let { closePopup() }
            popup = child
            // Juste sous l'encart de diagnostic, donc au-dessus de la page.
            root.addView(
                child,
                root.indexOfChild(overlay),
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
            log("fenêtre popup ouverte", show = true)
            val transport = resultMsg.obj as WebView.WebViewTransport
            transport.webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            if (window === popup) closePopup()
        }
    }

    private fun closePopup() {
        val p = popup ?: return
        popup = null
        root.removeView(p)
        p.destroy()
        log("fenêtre popup fermée")
    }

    // ---------------------------------------------------------------- micro

    /** Le site demande le micro : on n'accepte que pour grok.com / x.ai, et seulement l'audio. */
    private fun handleWebPermission(req: PermissionRequest) {
        val host = req.origin.host ?: ""
        val trusted = host == "grok.com" || host.endsWith(".grok.com") || host == "x.ai" || host.endsWith(".x.ai")
        val onlyAudio = req.resources.all { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
        if (!trusted || !onlyAudio) {
            log("permission web refusée : ${req.resources.joinToString()} pour $host", show = true)
            req.deny()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            req.grant(req.resources)
            log("micro accordé à $host", show = true)
        } else {
            pendingMicRequest = req
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        val req = pendingMicRequest ?: return
        pendingMicRequest = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            req.grant(req.resources)
            log("micro accordé après demande Android", show = true)
        } else {
            req.deny()
            log("micro refusé par l'utilisateur", show = true)
        }
    }

    // ---------------------------------------------------------------- diagnostic

    /** Que sait faire cette WebView ? Résultat dans le journal et dans l'encart. */
    private fun probe(w: WebView) {
        val js = """(function(){try{return JSON.stringify({
            w:innerWidth,h:innerHeight,dpr:devicePixelRatio,
            speech:typeof (window.SpeechRecognition||window.webkitSpeechRecognition),
            getUserMedia:!!(navigator.mediaDevices&&navigator.mediaDevices.getUserMedia),
            has:CSS.supports('selector(:has(a))'),
            title:document.title.slice(0,40)})}catch(e){return 'erreur '+e}})()"""
        w.evaluateJavascript(js) { log("sonde $it", show = false) }
    }

    private fun log(msg: String, show: Boolean = false) {
        Log.i(TAG, msg)
        runOnUiThread {
            lines.addLast(msg)
            while (lines.size > 4) lines.removeFirst()
            overlay.text = lines.joinToString("\n")
            if (show && overlayEnabled) {
                overlay.visibility = View.VISIBLE
                overlay.removeCallbacks(hideOverlay)
                overlay.postDelayed(hideOverlay, 8000)
            }
        }
    }

    // ---------------------------------------------------------------- cycle de vie

    @Deprecated("Retour : d'abord la popup, puis l'historique de la page.")
    override fun onBackPressed() {
        when {
            popup != null -> closePopup()
            web.canGoBack() -> web.goBack()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    override fun onPause() {
        super.onPause()
        web.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onDestroy() {
        popup?.destroy()
        // On NE détruit PAS la WebView : elle garde la page vivante pour la prochaine activité.
        // (Si elle a déjà été détruite parce que son processus de rendu est mort, owns() est faux.)
        // Et seulement si la page est encore dans NOTRE vue : si une activité plus récente l'a déjà
        // rattachée à la sienne, il ne faut surtout pas la lui retirer.
        if (PageHolder.owns(web) && web.parent === root) PageHolder.release(web)
        super.onDestroy()
    }

    private companion object {
        const val TAG = "WebTest"
        const val HOME = "https://grok.com"

        /** Sites où la rustine s'applique (jamais ailleurs). */
        val COMPAT_ORIGINS = setOf(
            "https://grok.com", "https://*.grok.com", "https://x.ai", "https://*.x.ai",
            "https://x.com", "https://*.x.com", "https://twitter.com", "https://*.twitter.com",
        )
        const val REQ_MIC = 1
    }
}
