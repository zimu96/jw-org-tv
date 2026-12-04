package it.zimu96.jwtv

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream

/**
 * Lettore di PDF scaricati, anche senza rete. Usa PDF.js (Apache 2.0, dentro l'app, in assets/pdfjs) dentro un
 * browser che non esce mai: la pagina del lettore, la libreria e il file PDF sono serviti dall'app stessa
 * con un indirizzo finto (https://pdf.local/...). Frecce su/giù = scorrono, centro = pagina avanti, Indietro = chiude.
 */
class DocActivity : Activity() {
    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_TITLE = "title"

        // Niente simbolo del dollaro qui dentro: è una stringa Kotlin
        private const val HTML = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>
html,body{margin:0;background:#2b2f36;color:#ddd;font-family:sans-serif}
#pages{display:flex;flex-direction:column;align-items:center;gap:10px;padding:10px 0 60px}
canvas{background:#fff;max-width:100%;box-shadow:0 2px 8px rgba(0,0,0,.6)}
#msg{padding:16px;text-align:center;font-size:24px;background:#202225}
</style></head><body><div id="msg">Carico il PDF...</div><div id="pages"></div>
<script type="module">
import * as pdfjs from '/pdfjs/pdf.min.mjs';
pdfjs.GlobalWorkerOptions.workerSrc = '/pdfjs/pdf.worker.min.mjs';
var msg = document.getElementById('msg'), box = document.getElementById('pages');
pdfjs.getDocument({ url: '/doc.pdf', disableRange: true, disableStream: true }).promise.then(function (doc) {
  msg.style.display = 'none';
  var W = Math.min(window.innerWidth - 20, 1100);
  var io = new IntersectionObserver(function (es) {
    es.forEach(function (e) {
      if (e.isIntersecting && !e.target.__d) { e.target.__d = 1; render(e.target); }
    });
  }, { rootMargin: '900px 0px' });
  function render(c) {
    doc.getPage(c.__n).then(function (p) {
      var v0 = p.getViewport({ scale: 1 });
      var s = (W / v0.width) * Math.min(window.devicePixelRatio || 1, 2);
      var v = p.getViewport({ scale: s });
      c.width = Math.floor(v.width);
      c.height = Math.floor(v.height);
      c.style.height = Math.floor(v0.height * (W / v0.width)) + 'px';
      return p.render({ canvasContext: c.getContext('2d'), viewport: v }).promise;
    });
  }
  doc.getPage(1).then(function (p1) {
    var v1 = p1.getViewport({ scale: 1 });
    var h1 = Math.floor(v1.height * (W / v1.width));
    for (var i = 1; i <= doc.numPages; i++) {
      var c = document.createElement('canvas');
      c.style.width = W + 'px'; c.style.height = h1 + 'px';
      c.width = 1; c.height = 1; c.__n = i;
      box.appendChild(c); io.observe(c);
    }
  });
}).catch(function () { msg.textContent = 'Non riesco ad aprire questo PDF'; });
</script></body></html>"""
    }

    private lateinit var web: WebView
    private var path = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        path = intent.getStringExtra(EXTRA_PATH) ?: run { finish(); return }

        web = WebView(this)
        web.setBackgroundColor(0xFF2B2F36.toInt())
        with(web.settings) {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val p = request.url.path ?: return null
                val cors = mapOf("Access-Control-Allow-Origin" to "*")
                return try {
                    when {
                        p == "/viewer.html" ->
                            WebResourceResponse("text/html", "utf-8", 200, "OK", cors, ByteArrayInputStream(HTML.toByteArray()))
                        p == "/pdfjs/pdf.min.mjs" || p == "/pdfjs/pdf.worker.min.mjs" ->
                            WebResourceResponse("text/javascript", "utf-8", 200, "OK", cors, assets.open("pdfjs/" + p.removePrefix("/pdfjs/")))
                        p == "/doc.pdf" ->
                            WebResourceResponse("application/pdf", null, 200, "OK", cors, FileInputStream(File(path)))
                        else -> null
                    }
                } catch (e: Exception) {
                    null
                }
            }
        }
        setContentView(web)
        WindowInsetsControllerCompat(window, web).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        web.loadUrl("https://pdf.local/viewer.html")
        web.requestFocus()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val step = (web.height * 0.35f).toInt()
        when (e.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (e.action == KeyEvent.ACTION_UP) finish()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> { if (down) web.scrollBy(0, -step); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) web.scrollBy(0, step); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) web.scrollBy(-step, 0); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) web.scrollBy(step, 0); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (e.action == KeyEvent.ACTION_UP) web.scrollBy(0, (web.height * 0.9f).toInt())
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onDestroy() {
        if (::web.isInitialized) web.destroy()
        super.onDestroy()
    }
}
