package it.zimu96.jwtv

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.net.Uri
import android.text.Html
import java.net.HttpURLConnection
import java.net.URL
import androidx.tvprovider.media.tv.PreviewChannel
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import android.content.BroadcastReceiver

/**
 * Collegamento con la schermata iniziale di Android TV / Google TV.
 *
 * - **«Cosa c'è di nuovo»**: una fila di schede con le voci della sezione «Scopri cosa c'è di nuovo» del sito
 *   (articoli, notizie, riviste). Toccando una scheda si apre quella pagina del sito (indirizzo `jwtv://page?u=...`).
 * - **«Continua a guardare»**: un video interrotto a metà compare nella fila «Continua a guardare» della home.
 *
 * Android TV mostra volentieri le file di un'app; la Google TV più recente decide da sola cosa far vedere ed è meno
 * generosa con le app installate a mano: per questo si pubblicano tutte e due le cose. Ogni chiamata è protetta:
 * se la TV non supporta qualcosa, l'app prosegue senza errori.
 */
object HomeChannel {
    private const val PREFS = "home"
    private const val MIN_GAP = 15L * 60 * 1000

    /** Cosa è successo all'ultimo aggiornamento della fila (per la voce «Stato della fila» del menu). */
    fun status(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("status", "Nessun aggiornamento ancora.") ?: ""

    private fun setStatus(ctx: Context, s: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("status", s).apply()
    }

    /** null se nel sistema la fila [id] ha esattamente le schede [titoli] (stesso numero, primi titoli in ordine) */
    private fun confronta(ctx: Context, id: Long, titoli: List<String>): String? = try {
        val nelSistema = ArrayList<Pair<Int, String>>()
        ctx.contentResolver.query(
            TvContractCompat.PreviewPrograms.CONTENT_URI,
            arrayOf(
                TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID,
                TvContractCompat.PreviewPrograms.COLUMN_WEIGHT,
                TvContractCompat.PreviewPrograms.COLUMN_TITLE,
            ),
            null, null, null,
        )?.use { c -> while (c.moveToNext()) if (c.getLong(0) == id) nelSistema += c.getInt(1) to (c.getString(2) ?: "") }
        val ordinati = nelSistema.sortedByDescending { it.first }.map { it.second }
        val n = minOf(6, titoli.size)
        when {
            ordinati.size != titoli.size -> "nel sistema ${ordinati.size} schede, attese ${titoli.size}"
            ordinati.take(n) != titoli.take(n) -> "le prime schede nel sistema sono diverse da quelle nuove"
            else -> null
        }
    } catch (t: Throwable) {
        null // il sistema non si lascia leggere: niente controllo, resta l'aggiornamento normale
    }

    /** Quello che c'è davvero nel sistema: canali dell'app e schede del canale, con i primi titoli in ordine. */
    private fun nelSistema(ctx: Context, id: Long, attese: Int): String = try {
        var canali = 0
        ctx.contentResolver.query(TvContractCompat.Channels.CONTENT_URI, arrayOf(TvContractCompat.Channels._ID), null, null, null)
            ?.use { c -> canali = c.count }
        val titoli = ArrayList<Pair<Int, String>>()
        var altrove = 0
        ctx.contentResolver.query(
            TvContractCompat.PreviewPrograms.CONTENT_URI,
            arrayOf(
                TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID,
                TvContractCompat.PreviewPrograms.COLUMN_WEIGHT,
                TvContractCompat.PreviewPrograms.COLUMN_TITLE,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getLong(0) == id) titoli += c.getInt(1) to (c.getString(2) ?: "") else altrove++
            }
        }
        val primi = titoli.sortedByDescending { it.first }.take(6).joinToString("\n") { "  · " + it.second.take(45) }
        "Canali dell'app: $canali (in uso: $id)\n" +
            "Schede nella fila: ${titoli.size} (attese $attese)" + (if (altrove > 0) " · $altrove in altri canali" else "") + "\n" +
            "Prime schede nel sistema:\n$primi"
    } catch (t: Throwable) {
        "Non riesco a leggere il sistema: $t"
    }

    /** L'indirizzo che apre un video dalla schermata iniziale. */
    fun linkFor(key: String): Uri = Uri.parse("jwtv://video/$key")

    /**
     * Pubblica (o aggiorna) la fila. Si chiama a ogni apertura dell'app (al massimo ogni 15 minuti) e subito dopo un
     * aggiornamento dell'app; da sola ogni ora ci pensa [HomeRefreshJob], senza aprire l'app. In sottofondo.
     */
    /**
     * [fatto]: solo per «Aggiorna la fila» premuto a mano — riceve il riassunto da mostrare quando ha finito.
     * Gli aggiornamenti automatici non lo passano e restano silenziosi.
     */
    fun publishLatest(ctx: Context, force: Boolean = false, gap: Long = MIN_GAP, fatto: ((String) -> Unit)? = null) {
        val app = ctx.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ver = try { app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "" } catch (t: Throwable) { "" }
        val newVersion = p.getString("ver", "") != ver
        if (!force && !newVersion && System.currentTimeMillis() - p.getLong("last", 0L) < gap) return
        Thread {
            try {
                val esito = publish(app, forzaLauncher = fatto != null)
                p.edit().putString("ver", ver).apply()
                fatto?.let { f -> android.os.Handler(android.os.Looper.getMainLooper()).post { f(esito) } }
            } catch (t: Throwable) {
                setStatus(app, "Errore nell'aggiornamento: $t")
                fatto?.let { f -> android.os.Handler(android.os.Looper.getMainLooper()).post { f("La fila non si è aggiornata: ${t.message ?: t.javaClass.simpleName}") } }
                // la TV non supporta i canali, o non si può scrivere: nessun problema
            }
        }.start()
        HomeRefreshJob.schedule(app)
    }

    /** Come [publishLatest] ma aspetta la fine (per il lavoro periodico, che è già in un altro thread). */
    fun publishNow(ctx: Context) {
        try { publish(ctx.applicationContext) } catch (t: Throwable) { setStatus(ctx.applicationContext, "Errore nell'aggiornamento: $t") }
    }

    private data class News(val title: String, val url: String, val image: String?, val square: Boolean = false, val video: String? = null, val seconds: Int = 0, val published: String = "", val docId: String? = null,
                           val eyebrow: String? = null, val desc: String? = null, val style: String? = null)

    private fun download(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12; Chromecast) Chrome/120 JW-ORG-TV")
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            c.disconnect()
        }
    }

    private fun clean(t: String): String =
        Html.fromHtml(t.replace(Regex("<[^>]+>"), " "), Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()

    private fun abs(href: String) = if (href.startsWith("http")) href else "https://www.jw.org$href"

    /** Le schede (synopsis) di un pezzo di pagina del sito: titolo, collegamento, immagine grande. */
    private fun parseSynopses(m: String, max: Int): List<News> {
        val out = ArrayList<News>()
        for (part in m.split("<div class=\"synopsis").drop(1)) {
            val p = part.take(3000)
            val h = Regex("<h3[^>]*>\\s*<a[^>]*href=['\"]([^'\"]+)['\"][^>]*>([\\s\\S]*?)</a>").find(p) ?: continue
            val href = h.groupValues[1]
            if (href.startsWith("/it/cosa-nuovo") || href.startsWith("/it/articoli-primo-piano")) continue
            val title = clean(h.groupValues[2])
            if (title.isEmpty()) continue
            // Immagine grande (lg) già scritta nella pagina; ripiego: la miniatura del noscript portata a lg
            var img = Regex("data-img-size-lg=['\"]([^'\"]+)['\"]").find(p)?.groupValues?.get(1)
            if (img == null) {
                img = Regex("<img[^>]+(?:src|data-src)=['\"]([^'\"]+)['\"]").find(p)?.groupValues?.get(1)
                    ?.replace("assetsnffrgf-a.akamaihd.net", "cms-imgp.jw-cdn.org")?.replace("_xs.jpg", "_lg.jpg")
            }
            if (img != null && !img.startsWith("http")) img = null
            val docId = Regex("docId-(\\d+)").find(p.take(400))?.groupValues?.get(1)
                ?: Regex("data-page-id=['\"]mid(\\d+)").find(p)?.groupValues?.get(1)
            val square = Regex("data-img-type=['\"](sqr|sqs)['\"]").containsMatchIn(p)
            out.add(News(title, abs(href), img, square, docId = docId))
            if (out.size >= max) break
        }
        return out
    }

    /** Le voci della sezione «Scopri cosa c'è di nuovo» del sito (articoli, notizie, riviste...), le prime 12. */
    private fun fetchWhatsNew(): List<News> {
        val html = download("https://www.jw.org/it/cosa-nuovo/") ?: return emptyList()
        val i = html.indexOf("<main")
        val j = html.indexOf("</main>")
        return parseSynopses(if (i >= 0 && j > i) html.substring(i, j) else html, 12)
    }

    /**
     * «In primo piano» della home: i riquadri grandi in alto (`billboard`, cercati per classe e non per posizione) e la griglia «In primo piano». Cambiano quando cambia il sito.
     */
    private fun fetchFeatured(): Pair<List<News>, List<News>> {
        val html = download("https://www.jw.org/it/") ?: return Pair(emptyList(), emptyList())
        val out = ArrayList<News>()
        val start = Regex("<div class=\"billboard(?![-\\w])")
        val starts = start.findAll(html).map { it.range.first }.toList()
        for ((k, s) in starts.withIndex()) {
            val e = if (k + 1 < starts.size) starts[k + 1] else minOf(html.length, s + 20000)
            val block = html.substring(s, e)
            val t = Regex("<h3 class=\"billboardTitle[^\"]*\">\\s*<a href=\"([^\"]+)\"[^>]*>([\\s\\S]*?)</a>").find(block) ?: continue
            val title = clean(t.groupValues[2])
            if (title.isEmpty()) continue
            val img = Regex("class=\"billboard-media-image\"[^>]*background-image:\\s*url\\(([^)]+)\\)").find(block)?.groupValues?.get(1)
            val im = img?.trim('\'', '"')
            val eyebrow = Regex("<p class=\"contextTitle[^\"]*\">([\\s\\S]*?)</p>").find(block)?.groupValues?.get(1)?.let { clean(it) }
            val dStart = block.indexOf("billboardDescription")
            val dEnd = block.indexOf("class=\"primaryButton", dStart.coerceAtLeast(0))
            val desc = if (dStart >= 0) clean(block.substring(dStart, if (dEnd > dStart) dEnd else minOf(block.length, dStart + 1200))
                .substringAfter('>').substringBeforeLast("<a ")) else null
            val style = Regex("^<div class=\"billboard ([A-Za-z-]+)\"").find(block)?.groupValues?.get(1)
            out.add(News(title, abs(t.groupValues[1]), im, docId = im?.let { Regex("/img/p/(\\d+)/").find(it)?.groupValues?.get(1) },
                eyebrow = eyebrow, desc = desc?.takeIf { it.isNotBlank() }, style = style))
        }
        val g = html.indexOf("homeFeaturedGrid")
        var gEnd = minOf(html.length, g + 30000)
        if (g >= 0) {
            // Solo la sezione «In primo piano»: la sezione dopo («Video») ha un altro titolo
            val next = html.indexOf("class=\"sectSynHdg\"", html.indexOf("class=\"sectSynHdg\"", g) + 10)
            if (next in (g + 1) until gEnd) gEnd = next
        }
        val grid = if (g >= 0) parseSynopses(html.substring(g, gEnd), 6)
            .filterNot { it.url.contains("bibbia-per-lo-studio") || it.title.contains("Bibbia online", true) } else emptyList()
        return Pair(out, grid)
    }

    /** Il logo della fila accanto al titolo: quadrato (l'icona dell'app) e non il banner orizzontale. */
    private fun squareLogo(ctx: Context): Bitmap = try {
        val size = 320
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(ctx.getColor(R.color.ic_launcher_background))
        val fg = BitmapFactory.decodeResource(ctx.resources, R.drawable.ic_launcher_foreground)
        c.drawBitmap(fg, null, Rect(0, 0, size, size), null)
        out
    } catch (t: Throwable) {
        BitmapFactory.decodeResource(ctx.resources, R.drawable.banner)
    }

    private fun norm(t: String) = t.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

    /** Se la voce è la pagina di un video del sito (se ne ricava il codice del documento), diventa un video che parte subito. */
    private fun asVideo(n: News): News {
        if (n.video != null || n.docId == null || !n.url.contains("video", true)) return n
        val key = "docid-${n.docId}_1_VIDEO"
        val v = try { JwApi.videoSync(key) } catch (t: Throwable) { null } ?: return n
        return n.copy(video = key, seconds = v.seconds, image = n.image ?: v.imageLarge ?: v.image)
    }

    private fun publish(ctx: Context, rifatta: String? = null, forzaLauncher: Boolean = false): String {
        val (topic0, grid0) = try { fetchFeatured() } catch (t: Throwable) { Pair(emptyList<News>(), emptyList<News>()) }
        val videos = try {
            JwApi.categoryFresh("LatestVideos")?.media.orEmpty().take(8).map {
                News(it.title, "", it.image, false, it.lank, it.seconds, it.published)
            }
        } catch (t: Throwable) { emptyList() }
        val news0 = try { fetchWhatsNew() } catch (t: Throwable) { emptyList() }
        // I video che arrivano da riquadri, novità e «In primo piano» partono subito nel lettore (non aprono la pagina)
        val topic = topic0.map { asVideo(it) }
        val news = news0.map { asVideo(it) }
        val grid = grid0.map { asVideo(it) }
        // Audio uscito di recente (ultimi 60 giorni); se esiste anche il video con lo stesso titolo si tiene solo il video
        val videoTitles = (videos + topic + news + grid).filter { it.video != null }.map { norm(it.title) }.toSet()
        val cutoff = java.time.LocalDate.now().minusDays(60).toString()
        val audio = try {
            JwApi.latestAudio(40).filter { it.published.take(10) >= cutoff && norm(it.title) !in videoTitles }.take(6).map {
                News(it.title, "", it.image, false, it.lank, it.seconds, it.published)
            }
        } catch (t: Throwable) { emptyList() }
        // La scheda dell'argomento è disegnata dall'app: bordo grosso nel colore della foto e stile del riquadro del sito
        val topicCard = topic.firstOrNull()?.let { t ->
            t.image?.let { img -> TopicCard.build(ctx, img, t.eyebrow, t.title, t.desc, t.style) }?.let { uri -> t to uri }
        }
        // Video e audio recenti insieme, dal più nuovo a sinistra
        val recent = (videos + audio).sortedByDescending { it.published }
        // Ordine: argomento (primo riquadro), video e audio recenti, novità, «In primo piano», in fondo i riquadri a rotazione della home
        // Niente doppioni: una voce già messa in alto non torna nelle sezioni dopo (stesso indirizzo, video o titolo)
        val seenKeys = HashSet<String>()
        val items = (topic.take(1) + recent + news + grid + topic.drop(1)).filter { n ->
            val t = "t:" + norm(n.title)
            val u = n.video?.let { "v:$it" } ?: "u:" + n.url.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
            seenKeys.add(u) and seenKeys.add(t)
        }
        // La prima scheda (l'argomento) usa l'immagine disegnata dall'app
        val finalItems = items.mapIndexed { i, n -> if (i == 0 && topicCard != null && n.url == topicCard.first.url) n.copy(image = topicCard.second.toString(), square = false) else n }
        if (items.isEmpty()) return "Dal sito non è arrivato niente: la fila resta com'era"
        val helper = PreviewChannelHelper(ctx)
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var id = p.getLong("channel", -1L)
        val passi = ArrayList<String>()
        if (rifatta != null) passi += "la fila non corrispondeva ($rifatta): rifatta da sola"
        // Canali dell'app che ci sono davvero nel sistema: quello salvato deve esistere, gli altri sono residui
        val canali = ArrayList<Long>()
        try {
            ctx.contentResolver.query(TvContractCompat.Channels.CONTENT_URI, arrayOf(TvContractCompat.Channels._ID), null, null, null)
                ?.use { c -> while (c.moveToNext()) canali += c.getLong(0) }
        } catch (t: Throwable) { passi += "lettura canali: $t" }
        if (id != -1L && canali.isNotEmpty() && id !in canali) {
            passi += "il canale salvato non c'era più: lo ricreo"
            id = -1L
        }
        for (cid in canali) if (cid != id && id != -1L) {
            try {
                ctx.contentResolver.delete(TvContractCompat.buildChannelUri(cid), null, null)
                passi += "tolto un canale vecchio ($cid)"
            } catch (t: Throwable) { passi += "canale vecchio $cid: $t" }
        }
        if (id == -1L) {
            val logo = squareLogo(ctx)
            val channel = PreviewChannel.Builder()
                .setDisplayName("JW.ORG: in primo piano e novità")
                .setDescription("Le novità del sito jw.org")
                .setAppLinkIntentUri(Uri.parse("jwtv://page?u=" + Uri.encode("https://www.jw.org/it/cosa-nuovo/")))
                .setLogo(logo)
                .build()
            // Il primo canale di un'app è «predefinito»: compare senza chiedere conferma
            id = try { helper.publishDefaultChannel(channel) } catch (t: Throwable) { helper.publishChannel(channel) }
            p.edit().putLong("channel", id).putInt("logo", 2).apply()
            passi += "canale creato ($id)"
        }
        // Logo quadrato anche per la fila già creata dalle versioni precedenti (una volta sola)
        if (p.getInt("logo", 0) < 2) {
            try {
                ctx.contentResolver.openOutputStream(TvContractCompat.buildChannelLogoUri(id))?.use { squareLogo(ctx).compress(Bitmap.CompressFormat.PNG, 100, it) }
                p.edit().putInt("logo", 2).apply()
            } catch (t: Throwable) {
                // non importante: resta il logo di prima
            }
        }
        // Schede già nel sistema (tutte quelle dell'app): si aggiornano quelle che restano, si tolgono una per una le altre.
        // Prima si cancellava tutto il canale in un colpo e il risultato non veniva controllato: se il sistema non
        // cancellava, le schede vecchie restavano davanti a quelle nuove e la fila sembrava ferma.
        fun chiaveDi(n: News) = n.video ?: n.url
        class Esistente(val pid: Long, val chiave: String?, val canale: Long, val immagine: String?, val titolo: String?)
        val esistenti = ArrayList<Esistente>()
        try {
            ctx.contentResolver.query(
                TvContractCompat.PreviewPrograms.CONTENT_URI,
                arrayOf(
                    TvContractCompat.PreviewPrograms._ID,
                    TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
                    TvContractCompat.PreviewPrograms.COLUMN_CHANNEL_ID,
                    TvContractCompat.PreviewPrograms.COLUMN_POSTER_ART_URI,
                    TvContractCompat.PreviewPrograms.COLUMN_TITLE,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) esistenti += Esistente(
                    c.getLong(0), if (c.isNull(1)) null else c.getString(1), c.getLong(2),
                    if (c.isNull(3)) null else c.getString(3), if (c.isNull(4)) null else c.getString(4),
                )
            }
        } catch (t: Throwable) { passi += "lettura schede: $t" }
        val perChiave = finalItems.associateBy { chiaveDi(it) }
        val usate = HashMap<String, Long>()
        var cancellate = 0
        var aggiornate = 0
        var aggiunte = 0
        var cambiate = 0
        for (e in esistenti) {
            val k = e.chiave
            val n = k?.let { perChiave[it] }
            // Si tiene (e si aggiorna) solo se immagine e titolo sono gli stessi: se sono cambiati la scheda si toglie
            // e se ne mette una nuova, perché il launcher tiene in memoria l'immagine di una scheda e non la ricarica.
            val uguale = n != null && e.immagine == n.image && e.titolo == n.title
            if (e.canale == id && k != null && n != null && k !in usate && uguale) {
                usate[k] = e.pid
            } else {
                if (n != null && !uguale) cambiate++
                val pid = e.pid
                try {
                    cancellate += ctx.contentResolver.delete(TvContractCompat.buildPreviewProgramUri(pid), null, null)
                } catch (t: Throwable) { passi += "cancellazione scheda $pid: $t" }
            }
        }
        for ((idx, n) in finalItems.withIndex()) {
            val b = PreviewProgram.Builder()
                .setWeight(1000 - idx)
                .setChannelId(id)
                .setInternalProviderId(chiaveDi(n))
                .setType(if (n.video?.endsWith("_AUDIO") == true) TvContractCompat.PreviewPrograms.TYPE_TRACK else TvContractCompat.PreviewPrograms.TYPE_CLIP)
                .setTitle(n.title)
                .setPosterArtAspectRatio(
                    if (n.square) TvContractCompat.PreviewPrograms.ASPECT_RATIO_1_1 else TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9
                )
                .setIntentUri(if (n.video != null) linkFor(n.video) else Uri.parse("jwtv://page?u=" + Uri.encode(n.url)))
            if (n.video != null && n.seconds > 0) b.setDurationMillis(n.seconds * 1000)
            n.image?.let { b.setPosterArtUri(Uri.parse(it)) }
            val pid = usate[chiaveDi(n)]
            try {
                if (pid != null) {
                    helper.updatePreviewProgram(pid, b.build())
                    aggiornate++
                } else {
                    helper.publishPreviewProgram(b.build())
                    aggiunte++
                }
            } catch (t: Throwable) { passi += "scheda «${n.title.take(30)}»: $t" }
        }
        passi.add(0, "schede: $aggiunte aggiunte, $aggiornate aggiornate, $cancellate tolte (prima ce n'erano ${esistenti.size}; $cambiate rifatte perché cambiate)")
        // Controllo: si rilegge dal sistema quello che c'è davvero nella fila. Se non è quello atteso (schede vecchie
        // rimaste, numero diverso, primi titoli diversi) si toglie il canale e lo si rifà subito, da solo, una volta.
        val problema = confronta(ctx, id, finalItems.map { it.title })
        if (problema != null && rifatta == null) {
            runCatching { ctx.contentResolver.delete(TvContractCompat.buildChannelUri(id), null, null) }
            p.edit().remove("channel").remove("logo").apply()
            return publish(ctx, problema, forzaLauncher)
        }
        if (problema != null) passi += "anche dopo averla rifatta: $problema"
        p.edit().putLong("last", System.currentTimeMillis()).apply()
        // Se qualcosa è cambiato (o l'aggiornamento è stato chiesto a mano) si avvisa il sistema che il canale è
        // cambiato: molti launcher lo usano per ridisegnare subito la fila invece di aspettare il loro giro.
        if (aggiunte + cancellate > 0 || forzaLauncher) spingiLauncher(ctx, id, passi)
        val hhmm = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.ITALY).format(java.util.Date())
        setStatus(ctx, "Ultimo aggiornamento: $hhmm\n" +
            "Schede pubblicate: ${finalItems.size} (riquadri ${topic.size}, video ${videos.size}, audio ${audio.size}, novità ${news.size}, in primo piano ${grid.size})\n" +
            "Argomento: ${topic.firstOrNull()?.title ?: "non trovato"}" + (topic.firstOrNull()?.let { " [rubrica: ${it.eyebrow ?: "-"}, stile: ${it.style ?: "-"}]" } ?: "") + "\n" +
            "Scheda disegnata: " + (if (topicCard != null) "sì" else "NO — " + (TopicCard.lastError ?: "nessuna foto del riquadro")) + "\n" +
            "Immagine per il launcher: " + (topicCard?.second?.toString() ?: "foto originale") + "\n" +
            "— Ultimo aggiornamento, passo per passo —\n" + passi.joinToString("\n") + "\n" +
            "— Nel sistema adesso —\n" + nelSistema(ctx, id, finalItems.size))
        // Dati dei video della fila preparati in anticipo (e salvati su disco): toccandone uno, il lettore parte subito
        for (n in items.take(16)) n.video?.let { try { JwApi.videoSync(it) } catch (t: Throwable) { /* non importante */ } }
        return if (aggiunte + cancellate > 0) "Fila aggiornata: $aggiunte nuove, $cancellate tolte"
        else "Fila già aggiornata: niente di nuovo sul sito"
    }

    /** Segnale al launcher: il canale ha un numero di versione nuovo e il sistema avvisa chi guarda canali e schede */
    private fun spingiLauncher(ctx: Context, id: Long, passi: MutableList<String>) {
        try {
            val v = android.content.ContentValues().apply {
                put(TvContractCompat.Channels.COLUMN_VERSION_NUMBER, (System.currentTimeMillis() / 1000).toInt())
            }
            ctx.contentResolver.update(TvContractCompat.buildChannelUri(id), v, null, null)
        } catch (t: Throwable) { passi += "segnale al launcher (canale): $t" }
        for (u in listOf(TvContractCompat.buildChannelUri(id), TvContractCompat.Channels.CONTENT_URI, TvContractCompat.PreviewPrograms.CONTENT_URI)) {
            try { ctx.contentResolver.notifyChange(u, null) } catch (t: Throwable) { passi += "segnale al launcher: $t" }
        }
        passi += "segnale al launcher inviato"
    }


    /** Mette (o aggiorna) il video interrotto a metà nella fila «Continua a guardare». */
    fun updateWatchNext(ctx: Context, key: String, title: String, image: String?, posMs: Long, durMs: Long) {
        try {
            removeWatchNext(ctx, key)
            val b = WatchNextProgram.Builder()
                .setType(TvContractCompat.WatchNextPrograms.TYPE_CLIP)
                .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                .setLastEngagementTimeUtcMillis(System.currentTimeMillis())
                .setTitle(title)
                .setInternalProviderId(key)
                .setPosterArtAspectRatio(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_16_9)
                .setIntentUri(linkFor(key))
                .setLastPlaybackPositionMillis(posMs.toInt())
                .setDurationMillis(durMs.toInt())
            image?.let { b.setPosterArtUri(Uri.parse(it)) }
            PreviewChannelHelper(ctx.applicationContext).publishWatchNextProgram(b.build())
        } catch (t: Throwable) {
            // la TV non supporta «Continua a guardare»: nessun problema
        }
    }

    /** Toglie un video da «Continua a guardare» (finito, o non più interrotto a metà). */
    fun removeWatchNext(ctx: Context, key: String) {
        try {
            val cr = ctx.applicationContext.contentResolver
            cr.query(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                arrayOf(TvContractCompat.WatchNextPrograms._ID, TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == key) cr.delete(TvContractCompat.buildWatchNextProgramUri(c.getLong(0)), null, null)
                }
            }
        } catch (t: Throwable) {
            // non importante
        }
    }
}

/** Riceve dal sistema la richiesta «prepara le schede per la schermata iniziale» (dopo l'installazione o un riavvio). */
class HomeInitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        HomeChannel.publishLatest(context, force = true)
    }
}

/** Lavoro periodico del sistema: ogni 15 minuti (il minimo permesso da Android, con la rete) aggiorna la fila nel launcher anche se l'app è chiusa. */
class HomeRefreshJob : android.app.job.JobService() {
    override fun onStartJob(params: android.app.job.JobParameters): Boolean {
        Thread {
            HomeChannel.publishNow(this)
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: android.app.job.JobParameters) = true

    companion object {
        private const val ID = 4712

        fun schedule(ctx: Context) {
            try {
                val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as android.app.job.JobScheduler
                js.cancel(4711) // il vecchio lavoro (ogni mezz'ora) delle versioni precedenti
                if (js.getPendingJob(ID) != null) return
                js.schedule(
                    android.app.job.JobInfo.Builder(ID, android.content.ComponentName(ctx, HomeRefreshJob::class.java))
                        .setPeriodic(15L * 60 * 1000)
                        .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build()
                )
            } catch (t: Throwable) {
                // non importante
            }
        }
    }
}
