package it.zimu96.jwtv

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Le pagine dei video fatte dall'app, ma con l'aspetto e il codice HTML del sito vero.
 *
 * Idea: dalla pagina vera dei video di jw.org si prende tutto quello che serve all'aspetto (stili, barra in alto con
 * il logo e il menu, piede della pagina) e si TOGLIE tutto il suo JavaScript, che è la parte pesante. Dentro la
 * pagina si mette il contenuto, scritto con le stesse classi HTML che usa il sito per schede, titoli e pulsanti
 * (copiate dai suoi modelli) e riempito con i dati del servizio pubblico dei video (meno di un secondo).
 * La pagina viene servita al posto della rete, con un indirizzo del sito (…/biblioteca-digitale/video/?jwtv=…):
 * Indietro e Avanti funzionano come sempre e le pagine già viste sono subito pronte.
 *
 * Indirizzi: …/video/ (elenco principale), ?jwtv=cat~CHIAVE (una categoria), ?jwtv=video~CHIAVE (pagina di un video),
 * ?jwtv=offline (i video e i file scaricati).
 */
object SiteHtml {
    const val PAGE = "https://www.jw.org/it/biblioteca-digitale/video/"
    const val ROOT_KEY = "VideoOnDemand"
    const val OFFLINE_KEY = "__scaricati__"
    const val OFFLINE_URL = "$PAGE?jwtv=offline"
    private val PAGE_RE = Regex("^https?://[^/]+/[A-Za-z-]+/biblioteca-digitale/video/?([?#].*)?$")
    private const val DAY = 24L * 60 * 60 * 1000

    fun catUrl(key: String) = "$PAGE?jwtv=cat~$key"
    fun videoUrl(key: String) = "$PAGE?jwtv=video~$key"

    /** L'indirizzo di una voce di elenco (chiave di categoria, o OFFLINE_KEY per gli scaricati). */
    fun urlFor(key: String) = when (key) {
        ROOT_KEY -> PAGE
        OFFLINE_KEY -> OFFLINE_URL
        else -> catUrl(key)
    }

    /** true se l'indirizzo è la pagina dei video del sito: la serve l'app, non la rete. */
    fun isOurs(url: String) = PAGE_RE.matches(url)

    private fun esc(s: String?): String =
        (s ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun duration(s: Int): String =
        if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

    private fun size(bytes: Long): String {
        val mb = bytes / (1024 * 1024)
        return if (mb >= 1024) "%.1f GB".format(mb / 1024f) else "$mb MB"
    }

    // Disposizione di elenchi e file di schede (nel sito la fanno con JavaScript): qui con il solo CSS
    private const val STYLE = """<style>
.jwtvGrid{display:flex;flex-wrap:wrap;gap:22px;margin:14px 0 36px}
.jwtvGrid>.synopsis,.jwtvGrid>.jwtvItem{width:calc(25% - 17px);min-width:230px;margin:0!important}
.jwtvRow{display:flex;gap:22px;overflow-x:auto;padding:4px 0 14px}
.jwtvRow>.synopsis{flex:0 0 23%;min-width:240px;margin:0!important}
.jwtvRow::-webkit-scrollbar{height:0}
.jwtvGrid .synopsis,.jwtvRow .synopsis{width:auto}
.synopsis .syn-img{position:relative}
.synopsis .syn-img img{width:100%;height:auto;display:block}
.jwtvPoster{position:relative;background:#000;text-align:center}
.jwtvPoster a{display:block;position:relative}
.jwtvPoster img{width:100%;max-height:68vh;object-fit:contain;display:block;margin:0 auto}
.jwtvPlay{position:absolute;left:24px;bottom:24px;width:64px;height:64px;border-radius:8px;background:rgba(0,0,0,.65);
 color:#fff;font-size:34px;display:flex;align-items:center;justify-content:center}
.jwtvNote{padding:30px 0;font-size:1.25em}
.jwtvItem .secondaryButton{margin-top:8px}
</style>"""

    /** Pagina del sito (con gli stili e senza JavaScript) tagliata attorno al contenuto: (prima, dopo). */
    @Volatile private var shellMem: Pair<Long, Pair<String, String>>? = null

    /** Prepara in anticipo la cornice del sito (si chiama all'avvio): la prima pagina non aspetta. */
    fun warm(ctx: Context) {
        val app = ctx.applicationContext
        Thread { try { shell(app) } catch (e: Exception) { /* non importante */ } }.start()
    }

    private fun shell(ctx: Context): Pair<String, String> {
        shellMem?.let { if (System.currentTimeMillis() - it.first < DAY) return it.second }
        val cache = File(ctx.cacheDir, "site-shell.html")
        var html: String? = null
        if (cache.exists() && System.currentTimeMillis() - cache.lastModified() < DAY) html = cache.readText()
        if (html == null) {
            html = try {
                val c = URL(PAGE).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 10000
                    c.readTimeout = 20000
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12; Chromecast) Chrome/120 JW-ORG-TV")
                    if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                null
            }
            if (html != null) {
                try { cache.writeText(html) } catch (e: Exception) { /* non importante */ }
            } else if (cache.exists()) {
                html = cache.readText() // senza rete: l'ultima copia, anche se vecchia
            }
        }
        if (html != null) {
            // Via tutti gli script del sito: sono la parte pesante
            var h = html.replace(Regex("<script\\b[^>]*>[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            h = h.replace(Regex("<script\\b[^>]*/>", RegexOption.IGNORE_CASE), "")
            val i = h.indexOf("<main")
            val j = h.indexOf("</main>")
            if (i >= 0 && j > i) {
                val open = h.indexOf('>', i) + 1
                val res = h.substring(0, open).replace("</head>", "$STYLE</head>") to h.substring(j)
                shellMem = System.currentTimeMillis() to res
                return res
            }
        }
        // Senza la pagina del sito (nessuna rete e nessuna copia): una pagina semplice, scura
        return ("<!doctype html><html lang=\"it\"><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><base href=\"https://www.jw.org/\">" +
            "<style>body{background:#161616;color:#eee;font-family:sans-serif;margin:0;padding:24px}a{color:#9fb9e4}" +
            "h1{font-size:2em}.synopsis{color:#eee}</style>$STYLE</head><body><main id=\"content\">") to "</main></body></html>"
    }

    /** L'HTML completo della pagina richiesta (da chiamare fuori dal thread principale: può fare richieste di rete). */
    fun serve(ctx: Context, url: String): String {
        val (before, after) = shell(ctx)
        val q = Uri.parse(url).getQueryParameter("jwtv")
        val content = try {
            when {
                q == null -> rootPage(ctx)
                q == "offline" -> offlinePage(ctx)
                q.startsWith("cat~") -> categoryPage(ctx, q.removePrefix("cat~"))
                q.startsWith("video~") -> videoPage(ctx, q.removePrefix("video~"))
                else -> rootPage(ctx)
            }
        } catch (e: Exception) {
            note(ctx, "Non riesco a preparare la pagina. Controlla la rete.")
        }
        return before + content + after
    }

    // ------------------------------------------------------------------ pezzi di HTML (come i modelli del sito)

    /** Una scheda (modello «shared/_synopsis.html» del sito). */
    private fun card(link: String, img: String?, title: String, overlay: String?, ctxTtl: String? = null): String {
        val i = if (img != null) "<img src=\"${esc(img)}\" loading=\"lazy\" decoding=\"async\" />" else ""
        val o = if (overlay != null) {
            "<div class=\"syn-img-overlay\"><span class=\"syn-img-overlay-icon jwf-jw-icons-all jwi-play\"></span>" +
                "<span class=\"syn-img-overlay-text\">${esc(overlay)}</span></div>"
        } else ""
        val c = if (ctxTtl != null) "<p class=\"contextTtl\">${esc(ctxTtl)}</p>" else ""
        val ph = if (img == null) " placeholder" else ""
        return "<div class=\"synopsis wss jsLanguageAttributes\"><div class=\"syn-img wss$ph\"><a href=\"${esc(link)}\" aria-hidden=\"true\">$i$o</a></div>" +
            "<div class=\"syn-body\">$c<h3><a href=\"${esc(link)}\">${esc(title)}</a></h3></div></div>"
    }

    private fun mediaCard(cat: String, m: JwApi.Media): String =
        card("$PAGE#it/mediaitems/$cat/${m.lank}", m.image, m.title, if (m.seconds > 0) duration(m.seconds) else null)

    private fun catCard(link: String, img: String?, title: String, sub: String?): String = card(link, img, title, null, sub)

    /** Titolo di pagina e contenuto (modelli «containerOfItems» e «home»). */
    private fun article(title: String?, inner: String): String =
        "<article id=\"article\" class=\"jwac layout-landing jsLanguageAttributes\"><div class=\"contentArea\">" +
            (if (title != null) "<h1>${esc(title)}</h1>" else "") + inner + "</div></article>"

    private fun crumbs(name: String): String =
        "<div class=\"actionBar cmm jsActionBar\"><nav role=\"navigation\" class=\"breadcrumbs\"><ol class=\"breadcrumbMenu\">" +
            "<li class=\"breadcrumbItem\"><a href=\"$PAGE\">Video</a></li>" +
            "<li class=\"breadcrumbItem\"><span aria-current=\"page\">${esc(name)}</span></li></ol></nav></div>"

    /** Intestazione di una sezione con «Vedi tutto» (modello «shared/_carousel.html»). */
    private fun section(title: String, seeAll: String, row: String): String =
        "<div class=\"pageSectionContainer\"><div class=\"sectionSynopsis jsDirection\"><div class=\"sect-syn-header\">" +
            "<div class=\"sect-syn-header-text\"><h2 class=\"sectSynHdg\">${esc(title)}</h2></div>" +
            "<div class=\"sect-syn-header-button\"><a href=\"${esc(seeAll)}\" class=\"primaryButton\"><span class=\"buttonText\">Vedi tutto</span></a></div>" +
            "</div><div class=\"jwtvRow\">$row</div></div></div>"

    private fun hasOffline(ctx: Context) = Offline.list(ctx).isNotEmpty() || Offline.listDocs(ctx).isNotEmpty()

    private fun note(ctx: Context, msg: String): String {
        val link = if (hasOffline(ctx)) "<p><a href=\"$OFFLINE_URL\" class=\"primaryButton\"><span class=\"buttonText\">Video scaricati</span></a></p>" else ""
        return article(null, "<p class=\"jwtvNote\">${esc(msg)}</p>$link")
    }

    // ------------------------------------------------------------------ le pagine

    /** L'elenco principale: le categorie dei video. */
    private fun rootPage(ctx: Context): String {
        val cat = JwApi.categorySync(ROOT_KEY)
        val cards = StringBuilder()
        if (hasOffline(ctx)) cards.append(catCard(OFFLINE_URL, null, "Scaricati", "Funzionano anche senza rete"))
        if (cat == null) {
            return if (hasOffline(ctx)) article("Video", "<p class=\"jwtvNote\">Senza rete restano i video scaricati.</p><div class=\"jwtvGrid\">$cards</div>")
            else note(ctx, "Non riesco a caricare l'elenco. Controlla la rete.")
        }
        cards.append(catCard(catUrl("LatestVideos"), null, "Ultimi video", null))
        cards.append(catCard(catUrl("FeaturedLibraryVideos"), null, "In primo piano", null))
        cat.subs.forEach { cards.append(catCard(catUrl(it.key), it.image, it.name, null)) }
        return article("Video", "<div class=\"pageSectionContainer noSectionHeading\"><div class=\"jwtvGrid\">$cards</div></div>")
    }

    /** Una categoria: tutti i video (se ha video) oppure le sue sottocategorie, ognuna con una fila di video. */
    private fun categoryPage(ctx: Context, key: String): String {
        val c = JwApi.categorySync(key) ?: return note(ctx, "Non riesco a caricare l'elenco. Controlla la rete.")
        if (c.media.isNotEmpty()) {
            val grid = c.media.joinToString("") { mediaCard(key, it) }
            return crumbs(c.name) + article(c.name, "<div class=\"pageSectionContainer noSectionHeading\"><div class=\"jwtvGrid\">$grid</div></div>")
        }
        val sb = StringBuilder()
        for (s in c.subs) {
            val items = JwApi.cachedCategory(s.key)?.media.orEmpty().take(12)
            val row = if (items.isNotEmpty()) items.joinToString("") { mediaCard(s.key, it) } else catCard(catUrl(s.key), s.image, s.name, null)
            sb.append(section(s.name, catUrl(s.key), row))
        }
        return crumbs(c.name) + article(c.name, sb.toString())
    }

    /** La pagina di un video (modello «springboardVideoItem»): locandina, titolo, durata, scarica, correlati. */
    private fun videoPage(ctx: Context, key: String): String {
        val info = JwApi.videoSync(key)
        val off = Offline.get(ctx, key)
        val title = info?.title ?: off?.title ?: return note(ctx, "Non riesco a caricare il video. Controlla la rete.")
        val cat = info?.category ?: off?.category
        val poster = info?.imageLarge ?: info?.image ?: off?.image
        val secs = info?.seconds ?: off?.seconds ?: 0
        val link = "$PAGE#it/mediaitems/${cat ?: ROOT_KEY}/$key"
        val file = info?.qualities?.firstOrNull()?.url?.substringBefore('?')?.substringAfterLast('/')
            ?.replace(Regex("_r[0-9]+P"), "") ?: ""

        val sb = StringBuilder()
        sb.append("<div class=\"videoPlayerWrapper\"><div class=\"videoContainer jwtvPoster\"><a href=\"${esc(link)}\">")
        if (poster != null) sb.append("<img src=\"${esc(poster)}\" />")
        sb.append("<span class=\"jwtvPlay jwf-jw-icons-all jwi-play\"></span></a></div></div>")
        sb.append("<article id=\"article\" class=\"jwac layout-landing springboard isVideo jsLanguageAttributes\"><div class=\"contentArea\"><div class=\"jsItemContainer\">")
        sb.append("<header class=\"mediaItemHeaderContainer\"><div class=\"mediaItemLanguage\">Italiano</div>")
        sb.append("<div class=\"mediaItemTitleContainer\"><div class=\"mediaItemTitleLanguageStyle\"><h1 class=\"mediaItemTitle\">${esc(title)}</h1></div>")
        sb.append("<p class=\"mediaItemDuration\">${if (secs > 0) "Durata: " + duration(secs) else ""}</p></div></header>")
        sb.append("<div class=\"mediaItemShareDownload\"><div class=\"fileTypeButtons\">")
        sb.append("<a href=\"#\" class=\"secondaryButton __jwtv_dl\" data-k=\"${esc(key)}\"><span class=\"buttonIcon\" aria-hidden=\"true\">")
        sb.append("<i class=\"jwf-jw-icons-all jwi-cloud-arrow-down\"></i></span><span class=\"buttonText\">Scarica</span></a></div>")
        sb.append("<div class=\"mediaCitation\">${esc(file)}</div></div></div>")
        val rel = cat?.let { JwApi.categorySync(it) }
        if (rel != null) {
            val items = rel.media.filter { it.lank != key }.take(20)
            if (items.isNotEmpty()) sb.append(section(rel.name, catUrl(rel.key), items.joinToString("") { mediaCard(rel.key, it) }))
        }
        sb.append("</div></article>")
        return sb.toString()
    }

    /** I video e i file scaricati, dal più recente, con lo spazio occupato e il pulsante per eliminarli. */
    private fun offlinePage(ctx: Context): String {
        val videos = Offline.list(ctx)
        val docs = Offline.listDocs(ctx)
        if (videos.isEmpty() && docs.isEmpty()) {
            return crumbs("Scaricati") + article("Scaricati", "<p class=\"jwtvNote\">Niente di scaricato. Accanto a ogni video, e nella pagina del video, c'è il tasto di download.</p>")
        }
        val items = ArrayList<Pair<Long, String>>()
        for (v in videos) {
            val link = "$PAGE#it/mediaitems/${v.category ?: ROOT_KEY}/${v.key}"
            val c = card(link, v.image, v.title, if (v.seconds > 0) duration(v.seconds) else null, "Scaricato · " + size(v.file.length()))
            val del = "<a href=\"#\" class=\"secondaryButton __jwtv_del\" data-t=\"v\" data-k=\"${esc(v.key)}\"><span class=\"buttonText\">Elimina</span></a>"
            items.add(v.file.lastModified() to "<div class=\"jwtvItem\">$c$del</div>")
        }
        for (d in docs) {
            val c = card("#", null, d.title, d.ext.uppercase(), "Scaricato · " + size(d.file.length()))
            val del = "<a href=\"#\" class=\"secondaryButton __jwtv_del\" data-t=\"d\" data-k=\"${esc(d.id)}\"><span class=\"buttonText\">Elimina</span></a>"
            items.add(d.file.lastModified() to "<div class=\"jwtvItem __jwtv_open\" data-k=\"${esc(d.id)}\">$c$del</div>")
        }
        val grid = items.sortedByDescending { it.first }.joinToString("") { it.second }
        val total = "${items.size} " + (if (items.size == 1) "elemento" else "elementi") + " · " + size(Offline.sizeBytes(ctx))
        return crumbs("Scaricati") + article("Scaricati", "<p class=\"mediaItemDuration\">$total</p><div class=\"pageSectionContainer noSectionHeading\"><div class=\"jwtvGrid\">$grid</div></div>")
    }
}
