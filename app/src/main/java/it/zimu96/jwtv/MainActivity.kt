package it.zimu96.jwtv

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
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
import java.io.ByteArrayInputStream
import kotlin.math.max
import kotlin.math.min

/**
 * JW.ORG TV: il sito jw.org a schermo intero, pensato per Android TV / Google TV (telecomando con D-pad).
 *
 * - Nessuna barra né menu in vista: solo la pagina, una sottile barra blu di caricamento in cima e la freccia.
 * - Il sito è bloccato su jw.org: i collegamenti verso altri siti non si aprono.
 * - D-pad = freccia del mouse (sparisce da ferma), centro = clic, ai bordi scorre la pagina.
 * - I video del sito si aprono nel lettore nativo dell'app ([PlayerActivity]), molto più veloce.
 * - Indietro torna alle pagine precedenti; dalla home chiede se uscire.
 * - Tasto Menu (o Indietro tenuto premuto) = menu nascosto: Home, Ricarica, Freccia, Esci.
 */
class MainActivity : Activity() {
    companion object {
        const val HOME = "https://www.jw.org/it/"
        private const val HOST = "www.jw.org"
    }

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private lateinit var bar: View
    private lateinit var cursor: CursorView
    private lateinit var menu: LinearLayout
    private lateinit var arrowItem: TextView
    private val d by lazy { resources.displayMetrics.density }

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var arrowOn = true
    private var clickHeld = false
    private var clickDownTime = 0L
    private var longBack = false
    private var exitDialog: AlertDialog? = null

    /** Il sito chiama questi metodi (script iniettato, vedi [Intercept]). */
    inner class Bridge {
        @JavascriptInterface
        fun openVideo(key: String) {
            runOnUiThread { openPlayer(key) }
        }

        @JavascriptInterface
        fun openCategory(key: String) {
            runOnUiThread { openLibrary(key) }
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

        cursor = CursorView(this)
        root.addView(cursor, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))

        menu = buildMenu()
        root.addView(menu, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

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
        web.loadUrl(HOME)
        web.requestFocus()
    }

    // ------------------------------------------------------------------ WebView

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
            setSupportZoom(false)
            builtInZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }
        w.addJavascriptInterface(Bridge(), "JwTv")
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                // Un collegamento diretto a un video: lo prende il lettore dell'app
                Intercept.videoKey(u.toString())?.let {
                    openPlayer(it)
                    return true
                }
                // La pagina dei video o un suo elenco: lo fa l'app, veloce, al posto del sito
                Intercept.libraryKey(u.toString())?.let {
                    openLibrary(it)
                    return true
                }
                val host = u.host ?: return true
                val ok = (u.scheme == "https" || u.scheme == "http") && (host == HOST || host == "jw.org")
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
                if (u.contains("gstatic.com/cv/js/sender")) {
                    return WebResourceResponse("text/javascript", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                showBar()
                view.evaluateJavascript(Intercept.SCRIPT, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(Intercept.SCRIPT, null)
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
                cursor.hideNow()
                bar.visibility = View.INVISIBLE
                root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }

            override fun onHideCustomView() = closeCustomView()
        }
        return w
    }

    /** Apre il lettore nativo per il video [key]. */
    private fun openPlayer(key: String) {
        cursor.hideNow()
        startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_KEY, key))
    }

    /** Apre gli elenchi nativi dei video, partendo dalla categoria [key]. */
    private fun openLibrary(key: String) {
        cursor.hideNow()
        startActivity(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.EXTRA_KEY, key))
    }

    private fun closeCustomView() {
        val v = customView ?: return
        root.removeView(v)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        web.requestFocus()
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
        l.addView(item("Home") { hideMenu(); web.loadUrl(HOME) })
        l.addView(item("Video (elenco veloce)") { hideMenu(); openLibrary(LibraryActivity.ROOT) })
        l.addView(item("Ricarica") { hideMenu(); web.reload() })
        arrowItem = item("") { arrowOn = !arrowOn; updateArrowItem(); if (!arrowOn) cursor.hideNow() }
        updateArrowItem()
        l.addView(arrowItem)
        l.addView(item("Esci") { finishAffinity() })
        return l
    }

    private fun updateArrowItem() {
        arrowItem.text = if (arrowOn) "Freccia: accesa" else "Freccia: spenta (si naviga con i tasti)"
    }

    private fun showMenu() {
        cursor.hideNow()
        menu.visibility = View.VISIBLE
        menu.getChildAt(0).requestFocus()
    }

    private fun hideMenu() {
        menu.visibility = View.GONE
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
                if (e.action == KeyEvent.ACTION_DOWN) moveCursor(code, e.repeatCount)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                clickCursor(e.action)
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun moveCursor(code: Int, repeat: Int) {
        // Il passo aumenta tenendo premuto
        val step = (12f + min(repeat, 24) * 3f) * d
        var dx = 0f
        var dy = 0f
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> dy = -step
            KeyEvent.KEYCODE_DPAD_DOWN -> dy = step
            KeyEvent.KEYCODE_DPAD_LEFT -> dx = -step
            KeyEvent.KEYCODE_DPAD_RIGHT -> dx = step
        }
        // Ai bordi dello schermo la freccia non va oltre e scorre la pagina
        val margin = 28f * d
        val w = root.width
        val h = root.height
        if (dy < 0 && cursor.cy <= margin) web.scrollBy(0, (dy * 2).toInt())
        if (dy > 0 && cursor.cy >= h - margin) web.scrollBy(0, (dy * 2).toInt())
        if (dx < 0 && cursor.cx <= margin) web.scrollBy((dx * 2).toInt(), 0)
        if (dx > 0 && cursor.cx >= w - margin) web.scrollBy((dx * 2).toInt(), 0)
        cursor.place(cursor.cx + dx, cursor.cy + dy, w, h)
        cursor.wake()
    }

    /** Il centro del telecomando = tocco sullo schermo dove sta la freccia. */
    private fun clickCursor(action: Int) {
        when (action) {
            KeyEvent.ACTION_DOWN -> if (!clickHeld) {
                clickHeld = true
                clickDownTime = SystemClock.uptimeMillis()
                cursor.wake()
                sendTouch(MotionEvent.ACTION_DOWN)
            }
            KeyEvent.ACTION_UP -> if (clickHeld) {
                clickHeld = false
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

    private fun handleBack() {
        when {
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

    /** Dalla home, Indietro chiede se uscire dall'app. */
    private fun askExit() {
        if (exitDialog?.isShowing == true) return
        cursor.hideNow()
        val dlg = AlertDialog.Builder(this)
            .setTitle("Uscire dall'app?")
            .setMessage("Vuoi uscire da JW.ORG TV?")
            .setPositiveButton("Sì") { _, _ -> finishAffinity() }
            .setNegativeButton("No", null)
            .create()
        exitDialog = dlg
        dlg.show()
        // Il tasto «No» è quello selezionato: un Indietro di troppo non fa uscire
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.requestFocus()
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
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        exitDialog?.dismiss()
        root.removeAllViews()
        web.destroy()
        super.onDestroy()
    }
}
