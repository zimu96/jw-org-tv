package it.zimu96.jwtv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Choreographer
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.max

/**
 * JW.ORG TV: il sito jw.org a schermo intero, pensato per Android TV / Google TV (telecomando con D-pad).
 *
 * - Nessuna barra né menu in vista: solo la pagina, una sottile barra blu di caricamento in cima e la freccia.
 * - Il sito è bloccato su jw.org (anche hub.jw.org per l'accesso): i collegamenti verso altri siti non si aprono.
 * - D-pad = freccia del mouse: si muove in modo continuo e libero (come un mouse) e sparisce da ferma; il centro
 *   clicca (con una rotellina blu che conferma il clic); vicino ai bordi la pagina scorre come con un dito.
 * - I video del sito partono subito nel lettore nativo ([PlayerActivity]); le pagine dei video e i loro elenchi
 *   sono pagine veloci con l'aspetto e l'HTML del sito ([SiteHtml]); le immagini si ingrandiscono ([ImageActivity]).
 * - Accanto a ogni video e ai pulsanti di download del sito c'è l'icona «scaricato / da scaricare» ([Intercept]);
 *   un'etichetta discreta «Scaricati» (visibile con la freccia) apre l'elenco di tutto quello che è scaricato.
 * - Indietro torna alle pagine precedenti; dalla home chiede se uscire.
 * - Tasto Menu (o Indietro tenuto premuto) = menu nascosto: Home, Video, Scaricati, Ricarica, Freccia, Esci.
 */
class MainActivity : Activity() {
    companion object {
        const val HOME = "https://www.jw.org/it/"
        private const val REQ_CARD_PLAYER = 77

        /** Dal lettore: dopo il video, mostra la pagina di quel video (chiave). */
        const val EXTRA_SHOW_VIDEO = "showVideo"
        const val EXTRA_FROM_CARD = "fromCard"
    }

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var bar: View
    private lateinit var cursor: CursorView
    private lateinit var menu: LinearLayout
    private lateinit var menuScorre: android.widget.ScrollView
    private lateinit var arrowItem: TextView
    private lateinit var pill: TextView
    private val d by lazy { resources.displayMetrics.density }

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var arrowOn = true
    private var clickHeld = false
    private var clickDownTime = 0L
    private var longBack = false
    private var exitDialog: Dialog? = null
    private var lastRefreshMs = 0L

    // Movimento continuo della freccia: una direzione per asse (-1, 0, +1) e una velocità che segue con dolcezza
    private var dirX = 0
    private var dirY = 0
    private var velX = 0f
    private var velY = 0f
    private var moving = false
    private var moveStartMs = 0L
    private var lastFrameNs = 0L

    // Scorrimento della pagina vicino ai bordi: velocità che sale e scende con dolcezza (pixel al secondo)
    private var scrollVelX = 0f
    private var scrollVelY = 0f
    private var scrollRemX = 0f
    private var scrollRemY = 0f

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val dt = if (lastFrameNs == 0L) 0.016f else ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNs = frameTimeNanos
            // Parte lenta (per puntare con precisione) e accelera con dolcezza fino a una velocità massima contenuta
            val held = (SystemClock.uptimeMillis() - moveStartMs) / 1000f
            val maxSpeed = (150f + 480f * (held / 1.0f).coerceIn(0f, 1f)) * d // pixel al secondo
            val k = (dt * 14f).coerceAtMost(1f)
            velX += (dirX * maxSpeed - velX) * k
            velY += (dirY * maxSpeed - velY) * k

            val w = root.width
            val h = root.height
            cursor.place(cursor.cx + velX * dt, cursor.cy + velY * dt, w, h)
            // Ogni 60 ms circa si guarda cosa c'è sotto la freccia: arrivando su un video si prepara subito, uscendo si annulla
            val adesso = SystemClock.uptimeMillis()
            if (adesso - ultimoControllo >= 60) {
                ultimoControllo = adesso
                preparaSottoCursore.run()
            }

            // Vicino ai bordi, spingendo verso il bordo, la pagina scorre: lenta, e un po' più veloce verso il bordo
            val zone = 56f * d
            var targetY = 0f
            if (dirY > 0 && cursor.cy > h - zone) targetY = ((cursor.cy - (h - zone)) / zone).coerceIn(0f, 1f) * 520f * d
            if (dirY < 0 && cursor.cy < zone) targetY = -((zone - cursor.cy) / zone).coerceIn(0f, 1f) * 520f * d
            var targetX = 0f
            if (dirX > 0 && cursor.cx > w - zone) targetX = ((cursor.cx - (w - zone)) / zone).coerceIn(0f, 1f) * 420f * d
            if (dirX < 0 && cursor.cx < zone) targetX = -((zone - cursor.cx) / zone).coerceIn(0f, 1f) * 420f * d
            val ks = (dt * 9f).coerceAtMost(1f)
            scrollVelY += (targetY - scrollVelY) * ks
            scrollVelX += (targetX - scrollVelX) * ks
            scrollRemY += scrollVelY * dt
            scrollRemX += scrollVelX * dt
            val sy = scrollRemY.toInt()
            val sx = scrollRemX.toInt()
            if (sy != 0 || sx != 0) {
                web.scrollBy(sx, sy)
                scrollRemY -= sy
                scrollRemX -= sx
            }

            cursor.wake()
            val still = dirX == 0 && dirY == 0 && abs(velX) < 6f * d && abs(velY) < 6f * d &&
                abs(scrollVelX) < 8f && abs(scrollVelY) < 8f
            if (still) {
                velX = 0f
                velY = 0f
                scrollVelX = 0f
                scrollVelY = 0f
                moving = false
                return
            }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** Il sito chiama questi metodi (script iniettato, vedi [Intercept]). */
    inner class Bridge {
        @JavascriptInterface
        fun prefetch(key: String) {
            if (key.matches(Regex("pub-[A-Za-z0-9_\\-]+_VIDEO", RegexOption.IGNORE_CASE))) JwApi.prefetch(key)
        }

        /** Il cursore è uscito dal link o dalla miniatura: smette di preparare */
        @JavascriptInterface
        fun leave() {
            JwApi.lascia()
        }

        /** Tutti i link a video della pagina (liste, miniature, pubblicazioni): si preparano in sottofondo */
        @JavascriptInterface
        fun scan(json: String) {
            try {
                val a = org.json.JSONArray(json)
                for (i in 0 until minOf(a.length(), 16)) {
                    val u = a.getString(i)
                    val m = Regex("(pub-[A-Za-z0-9_\\-]+_VIDEO)", RegexOption.IGNORE_CASE).find(u)
                    if (m != null) JwApi.prefetchSfondo(m.groupValues[1])
                    else if (u.startsWith("https://www.jw.org/") && u.contains("/biblioteca-digitale/video/")) JwApi.prefetchPage(u)
                }
            } catch (e: Exception) { /* non importante */ }
        }

        @JavascriptInterface
        fun openVideo(key: String) {
            runOnUiThread { openPlayer(key) }
        }

        @JavascriptInterface
        fun openCategory(key: String) {
            runOnUiThread { openLibrary(key) }
        }

        @JavascriptInterface
        fun openImage(url: String) {
            runOnUiThread { showImage(url) }
        }

        @JavascriptInterface
        fun deleteItem(kind: String, id: String) {
            runOnUiThread { deleteDownloaded(kind, id) }
        }

        @JavascriptInterface
        fun openDoc(id: String) {
            runOnUiThread { Offline.getDoc(this@MainActivity, id)?.let { Viewer.open(this@MainActivity, it) } }
        }

        @JavascriptInterface
        fun toggleVideo(key: String) {
            runOnUiThread { toggleVideoDownload(key) }
        }

        @JavascriptInterface
        fun downloadFile(url: String, title: String) {
            runOnUiThread { handleFile(url, title) }
        }

        /** Cosa è scaricato e cosa si sta scaricando (JSON), per le icone accanto ai video. */
        @JavascriptInterface
        fun state(): String {
            val o = JSONObject()
            o.put("videos", JSONArray(Offline.list(this@MainActivity).map { it.key }))
            o.put("files", JSONArray(Offline.listDocs(this@MainActivity).map { it.url }))
            val act = JSONObject()
            Offline.activeVideos().forEach { (k, v) -> act.put(k, v) }
            o.put("active", act)
            return o.toString()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        web = buildWebView()
        root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Barra blu di caricamento, in cima: cresce da sinistra a destra
        bar = View(this).apply {
            setBackgroundColor(getColor(R.color.barra_blu))
            pivotX = 0f
            scaleX = 0f
            visibility = View.INVISIBLE
        }
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (6 * d).toInt(), Gravity.TOP))

        // Etichetta «Scaricati»: piccola, discreta, compare insieme alla freccia
        pill = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding((14 * d).toInt(), (7 * d).toInt(), (14 * d).toInt(), (7 * d).toInt())
            background = GradientDrawable().apply {
                setColor(0xD91E232B.toInt())
                cornerRadius = 20 * d
                setStroke((2 * d).toInt(), getColor(R.color.barra_blu))
            }
            alpha = 0f
            visibility = View.GONE
        }
        root.addView(
            pill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                setMargins(0, 0, (22 * d).toInt(), (18 * d).toInt())
            }
        )

        cursor = CursorView(this)
        cursor.onShow = { pillShow() }
        cursor.onHide = { pillHide() }
        root.addView(cursor, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))

        menu = buildMenu()
        // Il menu scorre con Su/Giù se non sta tutto nello schermo (altezza massima: il 90%)
        menuScorre = object : android.widget.ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) {
                val max = (resources.displayMetrics.heightPixels * 0.9f).toInt()
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST))
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
            isFocusable = false // il focus lo prendono le voci, non il contenitore
            visibility = View.GONE
        }
        menuScorre.addView(menu)
        root.addView(menuScorre, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        setContentView(root)
        hideSystemBars()
        root.post { cursor.place(root.width / 2f, root.height / 2f, root.width, root.height) }
        // Cache su disco con tetto fisso (20 MB) per le richieste di rete dell'app (elenchi e miniature)
        try {
            android.net.http.HttpResponseCache.install(java.io.File(cacheDir, "http"), 20L * 1024 * 1024)
        } catch (e: Exception) {
            // non importante
        }
        // L'elenco principale dei video si scarica in anticipo: il primo clic sarà immediato
        JwApi.prefetch()
        SiteHtml.warm(this)
        // Ogni apertura: se su GitHub c'è una versione più nuova chiede se aggiornare
        zoomPct = prefsUi().getInt("zoom", 100).coerceIn(50, 300)
        Updater.cleanup(this)
        root.postDelayed({ Updater.check(this) }, 2500)
        // La fila «Ultime novità» nella schermata iniziale della TV (in sottofondo, al massimo ogni 6 ore)
        HomeChannel.publishLatest(this)
        val startKey = intent?.data?.takeIf { it.scheme == "jwtv" && it.host == "video" }?.lastPathSegment
        val startPage = intent?.data?.takeIf { it.scheme == "jwtv" && it.host == "page" }?.getQueryParameter("u")
        val showKey = intent?.getStringExtra(EXTRA_SHOW_VIDEO)
        if (showKey != null) {
            // Dopo un video aperto dal launcher: la pagina di quel video con i correlati; Indietro da lì torna al launcher
            fromCard = intent.getBooleanExtra(EXTRA_FROM_CARD, false)
            cardVideoFlow = fromCard
            clearHistoryAt = SiteHtml.videoUrl(showKey)
            web.loadUrl(clearHistoryAt!!)
        } else if (startKey == null && startPage == null) web.loadUrl(HOME) // da una scheda del launcher parte direttamente quella pagina
        web.requestFocus()
        updatePill()
        // Aperta da una scheda della schermata iniziale (jwtv://video/<chiave>)
        handleLink(intent)

        // Se l'app si era chiusa per un errore, lo dice (così si capisce cosa è successo)
        App.takeCrash(this)?.let { txt ->
            root.postDelayed({
                Panel.confirm(this, "L'app si era chiusa per un errore", txt.take(650), "Ok", "Chiudi") {}
            }, 1200)
        }
    }

    // ------------------------------------------------------------------ WebView

    private fun isJwHost(host: String?): Boolean = host == "jw.org" || (host != null && host.endsWith(".jw.org"))

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView {
        val w = WebView(this)
        w.setBackgroundColor(Color.BLACK)
        with(w.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            loadWithOverviewMode = true
            useWideViewPort = true
            // Lo zoom lo decide l'app (finestra Zoom): niente gesti né pulsanti, ma la scala del viewport va rispettata
            setSupportZoom(true)
            builtInZoomControls = false
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }
        // Accesso (Accedi) e cookie: la sessione resta anche dopo la chiusura dell'app
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.isLongClickable = false
        w.setOnLongClickListener { true }
        w.isHapticFeedbackEnabled = false
        w.addJavascriptInterface(Bridge(), "JwTv")
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                // Un collegamento diretto a un video: lo prende il lettore dell'app
                Intercept.videoKey(u.toString())?.let {
                    openPlayer(it)
                    return true
                }
                val ok = (u.scheme == "https" || u.scheme == "http") && isJwHost(u.host)
                if (!ok) {
                    Toast.makeText(this@MainActivity, "Collegamento esterno bloccato", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
            }

            // Lo script di Google Cast serve solo per mandare il video a un'altra TV: sulla Chromecast è solo
            // lavoro inutile a ogni pagina, quindi non lo si scarica.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url.toString()
                if (request.isForMainFrame && SiteHtml.isOurs(u)) {
                    val html = try { SiteHtml.serve(this@MainActivity, u) } catch (e: Exception) { null }
                    if (html != null) return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray()))
                }
                if (u.contains("gstatic.com/cv/js/sender")) {
                    return WebResourceResponse("text/javascript", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
                applicaZoom()
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                applicaZoom()
                // Dopo un video dal launcher, navigando in sezioni del sito non collegate la regola salta: si torna alla home per l'uscita
                if (cardVideoFlow && clearHistoryAt == null && url != null && !SiteHtml.isOurs(url)) {
                    cardVideoFlow = false
                    fromCard = false
                }
                showBar()
                view.evaluateJavascript(Intercept.SCRIPT, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                applicaZoom()
                clearHistoryAt?.let { if (url != null && url.startsWith(it.trimEnd('/'))) { view.clearHistory(); clearHistoryAt = null } }
                view.evaluateJavascript(Intercept.SCRIPT, null)
                persistCookies(url)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // Il processo del browser è stato chiuso da Android (poca memoria): si riparte pulito
                runOnUiThread { recreate() }
                return true
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) = progress(newProgress)

            // Video a schermo intero del sito (se non è stato preso dal lettore dell'app)
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                customView = view
                customCallback = callback
                stopMove()
                cursor.hideNow()
                pill.animate().cancel()
                pill.alpha = 0f
                pill.visibility = View.GONE
                bar.visibility = View.INVISIBLE
                root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }

            override fun onHideCustomView() = closeCustomView()
        }
        return w
    }

    /** Rende persistenti i cookie del sito (30 giorni): così l'accesso resta anche dopo la chiusura dell'app. */
    private fun persistCookies(url: String?) {
        val u = url ?: return
        if (!isJwHost(Uri.parse(u).host)) return
        try {
            val cm = CookieManager.getInstance()
            val raw = cm.getCookie(u) ?: return
            for (c in raw.split("; ")) {
                val i = c.indexOf('=')
                if (i <= 0) continue
                cm.setCookie(u, "${c.substring(0, i)}=${c.substring(i + 1)}; Max-Age=2592000; Path=/; Secure")
            }
            cm.flush()
        } catch (e: Exception) {
            // non importante
        }
    }

    // ------------------------------------------------------------------ apertura delle schermate native

    /** Apre il lettore nativo per il video [key]: parte subito; con Indietro si vede la pagina del video. */
    private fun openPlayer(key: String, fromCard: Boolean = false) {
        stopMove()
        cursor.hideNow()
        val onItsPage = web.url?.contains("jwtv=video~$key") == true
        val i = Intent(this, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_KEY, key)
            .putExtra(PlayerActivity.EXTRA_T0, SystemClock.uptimeMillis())
            .putExtra(PlayerActivity.EXTRA_FROM_PAGE, onItsPage || fromCard)
        // Da una scheda del launcher: quando il lettore si chiude (Indietro) si chiude anche l'app e si torna al launcher
        if (fromCard) startActivityForResult(i, REQ_CARD_PLAYER) else startActivity(i)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CARD_PLAYER) finish()
    }

    /** Mostra la pagina veloce (stile del sito) di una categoria dei video, della radice o degli scaricati. */
    private fun openLibrary(key: String) {
        web.loadUrl(SiteHtml.urlFor(key))
    }

    /** Dopo un video: mostra la pagina di quel video (già pronta in cache). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_SHOW_VIDEO)?.let {
            if (intent.getBooleanExtra(EXTRA_FROM_CARD, false)) {
                fromCard = true
                cardVideoFlow = true
                clearHistoryAt = SiteHtml.videoUrl(it) // la storia riparte da questa pagina: un Indietro e si torna al launcher
            }
            web.loadUrl(SiteHtml.videoUrl(it))
        }
        handleLink(intent)
    }

    /** Una scheda della schermata iniziale: jwtv://video/<chiave> fa partire il video, jwtv://page?u=<indirizzo> apre una pagina del sito. */
    private fun handleLink(i: Intent?) {
        val u = i?.data ?: return
        if (u.scheme != "jwtv") return
        i?.data = null
        if (u.host == "page") {
            val target = u.getQueryParameter("u") ?: return
            // Solo pagine di jw.org
            if (target.startsWith("https://www.jw.org/")) { fromCard = true; cardVideoFlow = false; clearHistoryAt = target; web.loadUrl(target) }
            return
        }
        val key = u.lastPathSegment ?: return
        fromCard = true
        // Un video (o un audio) toccato nella fila del launcher parte subito; con Indietro si torna al launcher
        if (key == "library") openLibrary(SiteHtml.ROOT_KEY) else root.post { openPlayer(key, fromCard = true) }
    }

    /** Elimina un video (kind «v») o un file (kind «d») scaricato, dopo conferma, e ricarica la pagina. */
    private fun deleteDownloaded(kind: String, id: String) {
        Panel.confirm(this, "Eliminare il download?", "Verrà tolto dalla TV.", "Elimina", "Tieni") {
            if (kind == "v") Offline.delete(this, id) else Offline.deleteDoc(this, id)
            toast("Download eliminato")
            web.reload()
            updatePill()
        }
    }

    /** Apre un'immagine del sito in un visualizzatore ingrandibile. */
    private fun showImage(url: String) {
        stopMove()
        cursor.hideNow()
        startActivity(Intent(this, ImageActivity::class.java).putExtra(ImageActivity.EXTRA_URL, url))
    }

    private fun closeCustomView() {
        val v = customView ?: return
        root.removeView(v)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        web.requestFocus()
        updatePill()
    }

    // ------------------------------------------------------------------ download dal sito

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    /** Fa ridisegnare le icone «scaricato» dentro la pagina. */
    private fun refreshWeb() {
        web.evaluateJavascript("window.__jwtvRefresh&&window.__jwtvRefresh()", null)
    }

    private fun afterChange() {
        refreshWeb()
        updatePill()
    }

    private fun throttledRefresh() {
        val now = SystemClock.uptimeMillis()
        if (now - lastRefreshMs > 700) {
            lastRefreshMs = now
            afterChange()
        }
    }

    /** Icona accanto a un video: scarica, annulla o (dopo conferma) elimina. */
    private fun toggleVideoDownload(key: String) {
        when {
            Offline.has(this, key) -> Panel.confirm(
                this, "Eliminare il download?", "Il video scaricato verrà tolto dalla TV.", "Elimina", "Tieni"
            ) {
                Offline.delete(this, key)
                toast("Download eliminato")
                afterChange()
            }
            Offline.isActive(key) -> {
                Offline.cancel(key)
                toast("Download annullato")
                afterChange()
            }
            else -> {
                toast("Preparo il download...")
                JwApi.fetchVideo(key) { info ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        val q = info?.qualities?.firstOrNull { it.height in 1..720 } ?: info?.qualities?.lastOrNull()
                        if (info == null || q == null) {
                            toast("Non riesco a scaricare questo video. Controlla la rete.")
                        } else {
                            toast("Scarico a ${q.label}")
                            Offline.download(this, key, info, q, { throttledRefresh() }, { ok, msg ->
                                toast(if (ok) "Video scaricato: ora si vede anche offline" else (msg ?: "Download non riuscito"))
                                afterChange()
                            })
                            afterChange()
                        }
                    }
                }
            }
        }
    }

    /** Pulsante di download del sito (MP3, PDF, EPUB...): scarica dentro l'app; se è già scaricato lo apre. */
    private fun handleFile(url: String, title: String) {
        val doc = Offline.docFor(this, url)
        val id = Offline.docId(url)
        when {
            doc != null -> Viewer.open(this, doc)
            Offline.isActive(id) -> {
                Offline.cancel(id)
                toast("Download annullato")
            }
            else -> {
                toast("Scarico: ${title.ifBlank { "file" }}")
                Offline.downloadDoc(this, url, title, { throttledRefresh() }, { ok, msg ->
                    toast(if (ok) "Scaricato: ${title.ifBlank { "file" }}" else (msg ?: "Download non riuscito"))
                    afterChange()
                })
                updatePill()
            }
        }
    }

    // ------------------------------------------------------------------ etichetta «Scaricati»

    private fun downloadsCount(): Int = Offline.list(this).size + Offline.listDocs(this).size

    /** Aggiorna il testo dell'etichetta; resta sempre visibile mentre c'è un download in corso. */
    private fun updatePill() {
        if (customView != null) return
        val active = Offline.activeVideos()
        val n = downloadsCount()
        when {
            active.isNotEmpty() -> {
                pill.text = "Scarico ${active.values.first()}%"
                pill.visibility = View.VISIBLE
                pill.animate().cancel()
                pill.alpha = 0.92f
            }
            n > 0 -> {
                pill.text = "Scaricati: $n"
                pill.visibility = View.VISIBLE
                if (cursor.alpha < 0.5f) {
                    pill.animate().cancel()
                    pill.alpha = 0f
                }
            }
            else -> {
                pill.animate().cancel()
                pill.alpha = 0f
                pill.visibility = View.GONE
            }
        }
    }

    private fun pillShow() {
        if (pill.visibility == View.VISIBLE && customView == null) pill.animate().alpha(0.92f).setDuration(150).start()
    }

    private fun pillHide() {
        if (Offline.activeVideos().isEmpty() && pill.visibility == View.VISIBLE) pill.animate().alpha(0f).setDuration(250).start()
    }

    private fun pillContains(x: Float, y: Float): Boolean {
        if (pill.visibility != View.VISIBLE || pill.alpha < 0.3f) return false
        val r = Rect()
        pill.getGlobalVisibleRect(r)
        val pad = (10 * d).toInt()
        r.inset(-pad, -pad)
        return r.contains(x.toInt(), y.toInt())
    }

    // ------------------------------------------------------------------ barra blu di caricamento

    private fun showBar() {
        bar.animate().cancel()
        bar.alpha = 1f
        bar.scaleX = 0.05f
        bar.visibility = View.VISIBLE
    }

    private fun progress(p: Int) {
        if (customView != null) return
        if (p < 100) {
            if (bar.visibility != View.VISIBLE) showBar()
            bar.animate().scaleX(max(0.05f, p / 100f)).setDuration(150).start()
        } else {
            bar.animate().scaleX(1f).setDuration(120).withEndAction {
                bar.animate().alpha(0f).setDuration(250).withEndAction {
                    bar.visibility = View.INVISIBLE
                    bar.scaleX = 0f
                    bar.alpha = 1f
                }.start()
            }.start()
        }
    }

    // ------------------------------------------------------------------ menu nascosto

    private fun buildMenu(): LinearLayout {
        val l = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
            background = GradientDrawable().apply {
                setColor(0xF01E1E1E.toInt())
                cornerRadius = 16 * d
            }
        }
        fun item(text: String, action: () -> Unit): TextView = TextView(this).apply {
            this.text = text
            textSize = 22f
            setTextColor(Color.WHITE)
            minWidth = (320 * d).toInt()
            setPadding((24 * d).toInt(), (14 * d).toInt(), (24 * d).toInt(), (14 * d).toInt())
            isFocusable = true
            isFocusableInTouchMode = true // anche dopo aver usato la freccia (che fa dei tocchi sullo schermo)
            isClickable = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(getColor(R.color.barra_blu))
                    cornerRadius = 10 * d
                })
                addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
            }
            setOnClickListener { action() }
        }
        // Dopo aver rifatto le voci la voce premuta non c'è più e Android darebbe il focus alla pagina: lo si rimette alle voci
        fun focusAlleVoci(daIndice: Int) {
            fun prova() {
                if (menu.visibility != View.VISIBLE) return
                (l.getChildAt(daIndice) ?: l.getChildAt(0))?.requestFocus()
            }
            prova()
            l.post { if (menu.visibility == View.VISIBLE && l.findFocus() == null) prova() }
            l.postDelayed({ if (menu.visibility == View.VISIBLE && l.findFocus() == null) prova() }, 120)
        }
        fun diagnostica() {
            l.removeAllViews()
            l.addView(item("‹ Torna al menu") { menuPrincipale?.invoke() })
            l.addView(item("Aggiorna la fila della schermata iniziale") { hideMenu(); toast("Aggiorno la fila…"); HomeChannel.publishLatest(this, force = true) { toast(it) } })
            l.addView(item("Stato della fila") { hideMenu(); showFilaStatus() })
            l.addView(item("Tempi di avvio dei video") { hideMenu(); showTempi() })
            focusAlleVoci(0)
        }
        fun principale() {
            l.removeAllViews()
            l.addView(item("Zoom della pagina (+ / −)") { hideMenu(); showZoomDialog() })
            l.addView(item("Home") { hideMenu(); web.loadUrl(HOME) })
            l.addView(item("Video (elenco veloce)") { hideMenu(); openLibrary(SiteHtml.ROOT_KEY) })
            l.addView(item("Scaricati") { hideMenu(); openLibrary(SiteHtml.OFFLINE_KEY) })
            l.addView(item("Ricarica") { hideMenu(); web.reload() })
            l.addView(item("Controlla aggiornamenti dell'app") { hideMenu(); Updater.check(this, manual = true) })
            arrowItem = item("") { arrowOn = !arrowOn; updateArrowItem(); if (!arrowOn) { stopMove(); cursor.hideNow() } }
            updateArrowItem()
            l.addView(arrowItem)
            l.addView(item("Diagnostica") { diagnostica() })
            l.addView(item("Esci") { hideMenu(); askExit() })
            // Tornando dal sottomenu il focus riparte dalla voce «Diagnostica»
            focusAlleVoci(l.childCount - 2)
        }
        menuPrincipale = { principale() }
        principale()
        return l
    }

    /** Tempi di avvio dei video, dal menu (nessun avviso a schermo) */
    private fun showTempi() {
        val d = resources.displayMetrics.density
        val dlg = Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val testo = TextView(this).apply {
            text = Tempi.righe(this@MainActivity)
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding((24 * d).toInt(), (20 * d).toInt(), (24 * d).toInt(), (20 * d).toInt())
        }
        val scorre = android.widget.ScrollView(this).apply { addView(testo) }
        dlg.setContentView(scorre)
        dlg.show()
        dlg.window?.setLayout((560 * d).toInt(), (resources.displayMetrics.heightPixels * 0.8f).toInt())
        scorre.requestFocus()
    }

    /** Diagnosi della fila nel launcher: la scheda dell'argomento come l'ha disegnata l'app e cosa è successo all'ultimo aggiornamento. */
    private fun showFilaStatus() {
        val d = resources.displayMetrics.density
        val dlg = android.app.Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(24, 24, 28))
            val pad = (24 * d).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val f = java.io.File(filesDir, "topic.png")
        if (f.exists()) {
            val bmp = android.graphics.BitmapFactory.decodeFile(f.path)
            if (bmp != null) col.addView(android.widget.ImageView(this).apply {
                setImageBitmap(bmp)
                layoutParams = LinearLayout.LayoutParams((520 * d).toInt(), (292 * d).toInt()).apply { bottomMargin = (16 * d).toInt() }
            })
        }
        col.addView(TextView(this).apply {
            text = HomeChannel.status(this@MainActivity)
            textSize = 15f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams((520 * d).toInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        // Testo lungo: la finestra scorre con Su/Giù del telecomando, così non resta niente tagliato
        val scorre = android.widget.ScrollView(this).apply {
            isFocusable = true
            isVerticalScrollBarEnabled = true
            addView(col)
        }
        dlg.setContentView(scorre)
        dlg.show()
        dlg.window?.setLayout(
            android.view.WindowManager.LayoutParams.WRAP_CONTENT,
            (resources.displayMetrics.heightPixels * 0.9f).toInt(),
        )
        scorre.requestFocus()
    }

    private fun updateArrowItem() {
        arrowItem.text = if (arrowOn) "Freccia: accesa" else "Freccia: spenta (si naviga con i tasti)"
    }

    /** Zoom di tutta la pagina (testo, immagini, tutto), come Ctrl + / Ctrl − in un browser da PC */
    private fun applicaZoom() {
        // Come lo zoom di un browser da PC: la pagina si impagina più stretta (il sito si riadatta) e viene ingrandita
        // per riempire lo schermo. Così tutto è più grande ma niente esce dai bordi. A 100% torna il viewport del sito.
        val z = zoomPct / 100f
        val js = "(function(z){var d=document;var m=d.querySelector('meta[name=viewport]');" +
            "if(!m){m=d.createElement('meta');m.name='viewport';(d.head||d.documentElement).appendChild(m);}" +
            "if(!m.hasAttribute('data-jwtv-orig'))m.setAttribute('data-jwtv-orig',m.getAttribute('content')||'');" +
            "d.documentElement.style.zoom='';" +
            "if(z==1){m.setAttribute('content',m.getAttribute('data-jwtv-orig')||'width=device-width, initial-scale=1');return;}" +
            "var w=Math.round(screen.width/z);" +
            "m.setAttribute('content','width='+w+', initial-scale='+z+', minimum-scale='+z+', maximum-scale='+z);})($z)"
        web.evaluateJavascript(js, null)
    }

    /**
     * Finestra dello zoom, piccola, con uno slider: Sinistra/Destra spostano lo zoom (10% a ogni pressione, anche tenendo
     * premuto), Su/Giù fanno lo stesso, il centro torna al 100%, Indietro chiude. Lo zoom scelto resta salvato.
     */
    private fun showZoomDialog() {
        stopMove()
        cursor.hideNow()
        val d = resources.displayMetrics.density
        val dlg = Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setDimAmount(0.35f)
        val valore = TextView(this).apply {
            textSize = 28f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        val slider = android.widget.SeekBar(this).apply {
            max = 25 // 50%..300% a passi del 10%
            keyProgressIncrement = 1
            progress = ((zoomPct - 50) / 10).coerceIn(0, 25)
            progressTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.barra_blu))
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66FFFFFF)
            isFocusable = true
        }
        fun mostra() { valore.text = "Zoom $zoomPct%" }
        mostra()
        slider.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                zoomPct = 50 + p * 10
                prefsUi().edit().putInt("zoom", zoomPct).apply()
                applicaZoom()
                mostra()
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar) {}
        })
        val aiuto = TextView(this).apply {
            text = "◀ ▶  cambia  ·  Centro: normale  ·  Indietro: chiudi"
            textSize = 13f
            setTextColor(0xFFBBBBBB.toInt())
            gravity = Gravity.CENTER
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply { setColor(0xF01E1E22.toInt()); cornerRadius = 14 * d }
            val p = (18 * d).toInt()
            setPadding(p, (14 * d).toInt(), p, (14 * d).toInt())
            addView(valore)
            addView(slider, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, (10 * d).toInt(), 0, (8 * d).toInt()) })
            addView(aiuto)
        }
        dlg.setContentView(col)
        dlg.setOnKeyListener { _, code, ev ->
            if (ev.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> { slider.progress = (slider.progress + 1).coerceAtMost(25); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { slider.progress = (slider.progress - 1).coerceAtLeast(0); true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { slider.progress = 5; true }
                else -> false
            }.also { gestito ->
                // Su/Giù/Centro non passano dall'ascoltatore dello slider: si aggiorna a mano
                if (gestito) {
                    zoomPct = 50 + slider.progress * 10
                    prefsUi().edit().putInt("zoom", zoomPct).apply()
                    applicaZoom()
                    mostra()
                }
            }
        }
        dlg.show()
        // Larghezza contenuta: la metà dello schermo al massimo, così non esce dai bordi
        val schermo = resources.displayMetrics.widthPixels
        dlg.window?.setLayout(minOf((420 * d).toInt(), schermo / 2), android.view.WindowManager.LayoutParams.WRAP_CONTENT)
        slider.requestFocus()
    }

    /** Ricostruisce il menu principale (dopo un sottomenu) */
    private var menuPrincipale: (() -> Unit)? = null

    private fun showMenu() {
        stopMove()
        cursor.hideNow()
        menuScorre.visibility = View.VISIBLE
        menu.visibility = View.VISIBLE
        // Il focus lascia la pagina e va alla prima voce; riprovo dopo il disegno, per sicurezza
        web.clearFocus()
        menu.getChildAt(0).requestFocus()
        menu.post { if (menu.visibility == View.VISIBLE && menu.findFocus() == null) menu.getChildAt(0)?.requestFocus() }
    }

    private fun hideMenu() {
        menu.visibility = View.GONE
        menuScorre.visibility = View.GONE
        menuPrincipale?.invoke() // la prossima volta il menu si apre dalle voci principali
        web.requestFocus()
    }

    // ------------------------------------------------------------------ tasti del telecomando

    private fun imeVisible(): Boolean =
        ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        // Domanda «uscire?» aperta: i tasti sono suoi
        if (exitDialog?.isShowing == true) return super.dispatchKeyEvent(e)
        // Menu aperto: i tasti navigano tra le voci; il tasto Menu lo chiude
        if (menu.visibility == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_MENU) {
                if (e.action == KeyEvent.ACTION_UP) hideMenu()
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        // Video a schermo intero del sito: tasti normali, niente freccia
        if (customView != null) return super.dispatchKeyEvent(e)
        if (code == KeyEvent.KEYCODE_MENU) {
            if (e.action == KeyEvent.ACTION_UP) showMenu()
            return true
        }
        if (!arrowOn || imeVisible()) return super.dispatchKeyEvent(e)
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                handleDirection(code, e)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                clickCursor(e.action)
                return true
            }
            // Se il telecomando ha i tasti pagina o canale: scorrono la pagina di un tratto
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (e.action == KeyEvent.ACTION_DOWN) web.scrollBy(0, (root.height * 0.75f).toInt())
                return true
            }
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (e.action == KeyEvent.ACTION_DOWN) web.scrollBy(0, -(root.height * 0.75f).toInt())
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    /** Premuto = la freccia parte e continua a muoversi finché tieni premuto; rilasciato = rallenta e si ferma. */
    private fun handleDirection(code: Int, e: KeyEvent) {
        if (e.action == KeyEvent.ACTION_DOWN) {
            if (e.repeatCount > 0) return // le ripetizioni del tasto non servono: il movimento è continuo
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> dirY = -1
                KeyEvent.KEYCODE_DPAD_DOWN -> dirY = 1
                KeyEvent.KEYCODE_DPAD_LEFT -> dirX = -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> dirX = 1
            }
            cursor.wake()
            startMove()
        } else if (e.action == KeyEvent.ACTION_UP) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> if (dirY == -1) dirY = 0
                KeyEvent.KEYCODE_DPAD_DOWN -> if (dirY == 1) dirY = 0
                KeyEvent.KEYCODE_DPAD_LEFT -> if (dirX == -1) dirX = 0
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (dirX == 1) dirX = 0
            }
        }
    }

    /** Cosa c'è sotto la freccia: all'arrivo su un video lo si prepara subito, all'uscita si smette */
    private var ultimoControllo = 0L
    private val preparaSottoCursore = Runnable {
        val s = web.scale.takeIf { it > 0f } ?: 1f
        web.evaluateJavascript("window.__jwtvAt && window.__jwtvAt(${cursor.cx / s},${cursor.cy / s})", null)
    }

    private fun startMove() {
        root.removeCallbacks(preparaSottoCursore)
        if (moving) return
        moving = true
        moveStartMs = SystemClock.uptimeMillis()
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun stopMove() {
        root.removeCallbacks(preparaSottoCursore)
        root.postDelayed(preparaSottoCursore, 120) // posizione finale, appena si ferma
        dirX = 0
        dirY = 0
        velX = 0f
        velY = 0f
        moving = false
        scrollVelX = 0f
        scrollVelY = 0f
        scrollRemX = 0f
        scrollRemY = 0f
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    /** Il centro del telecomando = tocco sullo schermo dove sta la freccia (con la rotellina blu di conferma). */
    private fun clickCursor(action: Int) {
        when (action) {
            KeyEvent.ACTION_DOWN -> if (!clickHeld) {
                clickHeld = true
                cursor.wake()
                // Sopra l'etichetta «Scaricati»: apre l'elenco invece di cliccare sulla pagina
                if (pillContains(cursor.cx, cursor.cy)) {
                    clickHeld = false
                    openLibrary(SiteHtml.OFFLINE_KEY)
                    return
                }
                clickDownTime = SystemClock.uptimeMillis()
                cursor.pressStart()
                sendTouch(MotionEvent.ACTION_DOWN)
            }
            KeyEvent.ACTION_UP -> if (clickHeld) {
                clickHeld = false
                cursor.pressEnd()
                sendTouch(MotionEvent.ACTION_UP)
            }
        }
    }

    private fun sendTouch(action: Int) {
        val ev = MotionEvent.obtain(clickDownTime, SystemClock.uptimeMillis(), action, cursor.cx, cursor.cy, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        web.dispatchTouchEvent(ev)
        ev.recycle()
    }

    // ------------------------------------------------------------------ tasto Indietro

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            event.startTracking()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            longBack = true
            if (menu.visibility != View.VISIBLE && customView == null && exitDialog?.isShowing != true) showMenu()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (longBack) {
                longBack = false
                return true
            }
            handleBack()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun isHome(url: String?): Boolean {
        val u = url?.substringBefore('#')?.substringBefore('?')?.trimEnd('/') ?: return false
        return u == HOME.trimEnd('/')
    }

    /** Aperta da una scheda del launcher: con Indietro dalla prima pagina si torna al launcher. */
    private var fromCard = false

    /** Zoom della pagina in percento, come quello di un browser da PC (50..300): resta anche chiudendo l'app */
    private var zoomPct = 100
    private fun prefsUi() = getSharedPreferences("jwtv_ui", MODE_PRIVATE)
    /** La pagina di partenza è quella di un video aperto dal launcher: se si naviga altrove nel sito la regola «un Indietro e compare l'uscita» non vale più. */
    private var cardVideoFlow = false
    private var clearHistoryAt: String? = null

    private fun handleBack() {
        when {
            fromCard && !web.canGoBack() -> askExit()
            menu.visibility == View.VISIBLE -> hideMenu()
            customView != null -> closeCustomView()
            isHome(web.url) -> askExit()
            web.canGoBack() -> goBackFast()
            else -> web.loadUrl(HOME)
        }
    }

    /** Indietro usando le pagine già scaricate (cache): molto più veloce che ricaricarle dalla rete. */
    private fun goBackFast() {
        web.settings.cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
        web.goBack()
        web.postDelayed({ web.settings.cacheMode = WebSettings.LOAD_DEFAULT }, 6000)
    }

    /** Dalla home, Indietro chiede se uscire dall'app (con un pannello in stile app). */
    private fun askExit() {
        if (exitDialog?.isShowing == true) return
        stopMove()
        cursor.hideNow()
        exitDialog = Panel.confirm(this, "Uscire dall'app?", "Vuoi uscire da JW.ORG TV?", "Sì, esci", "Resta") { finishAffinity() }
    }

    // ------------------------------------------------------------------ schermo intero e ciclo di vita

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        Updater.resume(this)
        // Tornando da un video o da un elenco: le icone «scaricato» e l'etichetta si aggiornano
        updatePill()
        refreshWeb()
    }

    override fun onPause() {
        // Se si apre un altro schermo mentre un tasto è premuto, la freccia non deve restare in movimento
        stopMove()
        clickHeld = false
        CookieManager.getInstance().flush()
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        stopMove()
        exitDialog?.dismiss()
        root.removeAllViews()
        web.destroy()
        super.onDestroy()
    }
}
