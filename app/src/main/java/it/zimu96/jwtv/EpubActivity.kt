package it.zimu96.jwtv

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Xml
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.net.URLDecoder
import java.util.zip.ZipFile

/**
 * Lettore di EPUB scaricati, anche senza rete, senza librerie: l'EPUB è un archivio zip di pagine web.
 * Si legge `META-INF/container.xml` → il file `.opf` → l'ordine dei capitoli, e ogni capitolo si mostra in un
 * browser che non esce mai (le pagine, le immagini e gli stili escono direttamente dall'archivio, con un indirizzo
 * finto https://epub.local/...). Sinistra/destra = capitolo precedente/successivo, su/giù = scorre,
 * centro = pagina avanti (e a fine capitolo il successivo), Indietro = chiude.
 */
class EpubActivity : Activity() {
    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_TITLE = "title"
        private const val BASE = "https://epub.local/"

        // Stile pensato per la TV: sfondo scuro, testo grande, immagini che stanno nello schermo
        private const val CSS = "html,body{background:#14171c!important;color:#e6e6e6!important;font-size:26px!important;" +
            "line-height:1.55!important}body{max-width:900px;margin:0 auto!important;padding:24px 28px 90px!important}" +
            "a{color:#9fb9e4!important}img,svg{max-width:100%!important;height:auto!important}"
    }

    private val d by lazy { resources.displayMetrics.density }
    private val h = Handler(Looper.getMainLooper())
    private lateinit var web: WebView
    private lateinit var info: TextView
    private var zip: ZipFile? = null
    private var chapters: List<String> = emptyList()
    private var index = 0
    private val hideInfo = Runnable { info.visibility = View.GONE }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val path = intent.getStringExtra(EXTRA_PATH) ?: run { finish(); return }

        val ok = try {
            openEpub(path)
        } catch (e: Exception) {
            false
        }
        if (!ok || chapters.isEmpty()) {
            Toast.makeText(this, "Non riesco ad aprire questo EPUB", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF14171C.toInt()) }
        web = WebView(this)
        web.setBackgroundColor(0xFF14171C.toInt())
        with(web.settings) {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = entry(request.url)

            override fun onPageFinished(view: WebView, url: String?) {
                view.evaluateJavascript(
                    "(function(){var s=document.createElement('style');s.textContent='$CSS';document.head.appendChild(s)})()", null
                )
            }

            // I collegamenti dentro l'EPUB restano dentro l'EPUB; quelli esterni non si aprono
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.host != "epub.local"
        }
        root.addView(web, FrameLayout.LayoutParams(-1, -1))
        info = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding((22 * d).toInt(), (10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt())
            background = GradientDrawable().apply { setColor(0xCC000000.toInt()); cornerRadius = 12 * d }
        }
        root.addView(info, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (24 * d).toInt() })
        setContentView(root)
        WindowInsetsControllerCompat(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        showChapter(0)
        web.requestFocus()
    }

    // ------------------------------------------------------------------ lettura dell'archivio

    private fun openEpub(path: String): Boolean {
        val z = ZipFile(path)
        zip = z
        val container = z.getEntry("META-INF/container.xml") ?: return false
        val opfPath = z.getInputStream(container).use { rootFile(it) } ?: return false
        val opf = z.getEntry(opfPath) ?: return false
        val dir = opfPath.substringBeforeLast('/', "")
        chapters = z.getInputStream(opf).use { spine(it, dir) }
        return true
    }

    private fun rootFile(s: InputStream): String? {
        val p = Xml.newPullParser()
        p.setInput(s, null)
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && p.name.substringAfter(':') == "rootfile") {
                return p.getAttributeValue(null, "full-path")
            }
            ev = p.next()
        }
        return null
    }

    /** L'ordine dei capitoli (spine) come percorsi dentro l'archivio. */
    private fun spine(s: InputStream, dir: String): List<String> {
        val p = Xml.newPullParser()
        p.setInput(s, null)
        val manifest = HashMap<String, String>()
        val order = ArrayList<String>()
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                when (p.name.substringAfter(':')) {
                    "item" -> {
                        val id = p.getAttributeValue(null, "id")
                        val href = p.getAttributeValue(null, "href")
                        if (id != null && href != null) manifest[id] = href
                    }
                    "itemref" -> p.getAttributeValue(null, "idref")?.let { order.add(it) }
                }
            }
            ev = p.next()
        }
        return order.mapNotNull { manifest[it] }.map { normalize(dir, URLDecoder.decode(it, "UTF-8")) }
    }

    /** Unisce una cartella e un percorso relativo, risolvendo «..» e «.». */
    private fun normalize(dir: String, rel: String): String {
        val parts = ArrayList<String>()
        for (seg in (if (dir.isEmpty()) rel else "$dir/$rel").split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(seg)
            }
        }
        return parts.joinToString("/")
    }

    /** Una risorsa dell'EPUB (pagina, immagine, stile...) servita dall'archivio. */
    private fun entry(url: Uri): WebResourceResponse? {
        if (url.host != "epub.local") return null
        val z = zip ?: return null
        val name = normalize("", Uri.decode(url.path ?: return null))
        val e = z.getEntry(name) ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), "".byteInputStream())
        val ext = name.substringAfterLast('.', "").lowercase()
        val mime = when (ext) {
            "xhtml", "html", "htm" -> "text/html"
            "css" -> "text/css"
            "svg" -> "image/svg+xml"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
        return WebResourceResponse(mime, "utf-8", z.getInputStream(e))
    }

    // ------------------------------------------------------------------ capitoli e tasti

    private fun showChapter(i: Int) {
        index = i.coerceIn(0, chapters.size - 1)
        web.loadUrl(BASE + Uri.encode(chapters[index], "/"))
        info.text = "Capitolo ${index + 1} di ${chapters.size}     sinistra/destra: cambia capitolo     su/giù: scorri"
        info.visibility = View.VISIBLE
        h.removeCallbacks(hideInfo)
        h.postDelayed(hideInfo, 3500)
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
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (down && e.repeatCount == 0 && index > 0) showChapter(index - 1); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down && e.repeatCount == 0 && index < chapters.size - 1) showChapter(index + 1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (e.action == KeyEvent.ACTION_UP) {
                    if (web.canScrollVertically(1)) web.scrollBy(0, (web.height * 0.9f).toInt())
                    else if (index < chapters.size - 1) showChapter(index + 1)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        if (::web.isInitialized) web.destroy()
        try {
            zip?.close()
        } catch (e: Exception) {
            // non importante
        }
        super.onDestroy()
    }
}
