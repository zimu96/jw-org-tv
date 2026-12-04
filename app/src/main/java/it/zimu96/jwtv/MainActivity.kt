package it.zimu96.jwtv

import android.annotation.SuppressLint
import android.app.Activity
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
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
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
import kotlin.math.max
import kotlin.math.min

/**
 * JW-LibriX TV: il sito jw.org a schermo intero, pensato per Android TV / Google TV (telecomando con D-pad).
 *
 * - Nessuna barra né menu in vista: solo la pagina, una sottile barra blu di caricamento in cima e la freccia.
 * - Il sito è bloccato su jw.org: i collegamenti verso altri siti non si aprono.
 * - D-pad = freccia del mouse (sparisce da ferma), centro = clic, ai bordi scorre la pagina.
 * - Indietro torna alle pagine precedenti fino alla home del sito, e lì si ferma.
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
        root.addView(cursor, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        menu = buildMenu()
        root.addView(menu, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        setContentView(root)
        hideSystemBars()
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
            mediaPlaybackRequiresUserGesture = false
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
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                val host = u.host ?: return true
                val ok = (u.scheme == "https" || u.scheme == "http") && (host == HOST || host == "jw.org")
                if (!ok) {
                    Toast.makeText(this@MainActivity, "Collegamento esterno bloccato", Toast.LENGTH_SHORT).show()
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = showBar()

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
        val step = (10f + min(repeat, 20) * 2.5f) * d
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
        val w = cursor.width.toFloat()
        val h = cursor.height.toFloat()
        if (dy < 0 && cursor.cy <= margin) web.scrollBy(0, (dy * 2).toInt())
        if (dy > 0 && cursor.cy >= h - margin) web.scrollBy(0, (dy * 2).toInt())
        if (dx < 0 && cursor.cx <= margin) web.scrollBy((dx * 2).toInt(), 0)
        if (dx > 0 && cursor.cx >= w - margin) web.scrollBy((dx * 2).toInt(), 0)
        cursor.place(cursor.cx + dx, cursor.cy + dy)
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
            if (menu.visibility != View.VISIBLE && customView == null) showMenu()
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
            else -> {
                val atHome = isHome(web.url)
                // Si torna indietro fino alla home del sito e lì si ferma (niente uscita dall'app per sbaglio)
                if (!atHome && web.canGoBack()) web.goBack() else if (!atHome) web.loadUrl(HOME)
            }
        }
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
        root.removeAllViews()
        web.destroy()
        super.onDestroy()
    }
}
