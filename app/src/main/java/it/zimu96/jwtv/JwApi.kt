package it.zimu96.jwtv

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Il servizio pubblico dei video di jw.org (il «mediator», lo stesso che usa il sito).
 * Risponde in meno di un secondo con gli elenchi e con tutte le risoluzioni di un video; il sito, invece, prima di
 * mostrare l'elenco o il video fa girare molto JavaScript e sulla Chromecast HD ci mette anche uno o due minuti.
 */
object JwApi {
    private const val BASE = "https://b.jw-cdn.org/apis/mediator/v1"
    private const val LINGUA = "I" // italiano, come lo chiama il servizio
    private const val VALIDITA_MS = 60L * 60 * 1000

    /** Una risoluzione di un video: etichetta («720p»), altezza, indirizzo del file e dei sottotitoli. */
    data class Quality(val label: String, val height: Int, val url: String, val subs: String?)

    /** Un video con le sue risoluzioni (dalla più alta alla più bassa), descrizione, categoria e miniatura. */
    data class VideoInfo(
        val title: String,
        val qualities: List<Quality>,
        val description: String,
        val category: String?,
        val image: String?,
        val imageLarge: String?,
        val seconds: Int
    )

    /** Una voce di un elenco: un video (chiave del sito, titolo, miniatura, durata in secondi). */
    data class Media(val lank: String, val title: String, val image: String?, val seconds: Int, val published: String = "")

    /** Una sottocategoria (con una miniatura, se c'è). */
    data class Sub(val key: String, val name: String, val image: String?)

    /** Una categoria: le sue sottocategorie e i suoi video. */
    data class Category(val key: String, val name: String, val subs: List<Sub>, val media: List<Media>)

    private val cache = HashMap<String, Pair<Long, Category>>()

    @Synchronized
    private fun cached(key: String): Category? =
        cache[key]?.takeIf { System.currentTimeMillis() - it.first < VALIDITA_MS }?.second

    @Synchronized
    private fun remember(c: Category) {
        cache[c.key] = System.currentTimeMillis() to c
    }

    private fun get(path: String): JSONObject? {
        val c = URL("$BASE/$path").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) JW-ORG-TV")
            c.setRequestProperty("Accept", "application/json")
            if (c.responseCode != 200) return null
            return JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    // ------------------------------------------------------------------ un video

    /** Chiede il video [lank] e chiama [done] (da un altro thread) con il risultato, o null se non riesce. */
    fun fetchVideo(lank: String, done: (VideoInfo?) -> Unit) {
        Thread {
            val info = try {
                loadVideo(lank)
            } catch (e: Exception) {
                null
            }
            done(info)
        }.start()
    }

    private val videoCache = HashMap<String, Pair<Long, VideoInfo>>()

    /** Le informazioni di un video, ricordate per un'ora: tornando indietro dal lettore la pagina è subito pronta. */
    private fun loadVideo(lank: String): VideoInfo? {
        synchronized(videoCache) {
            videoCache[lank]?.takeIf { System.currentTimeMillis() - it.first < VALIDITA_MS }?.let { return it.second }
        }
        // Una sola richiesta per video: se la preparazione è già partita, il clic aspetta quella invece di rifarla
        val mia = java.util.concurrent.FutureTask<VideoInfo?> {
            // Copia su disco (12 ore): un video toccato nella fila del launcher parte subito, senza aspettare la rete
            val d = loadVideoDisk(lank)
            val v = d ?: loadVideoNet(lank)
            if (v != null) {
                if (d == null) saveVideoDisk(lank, v)
                synchronized(videoCache) {
                    if (videoCache.size > 40) videoCache.clear()
                    videoCache[lank] = System.currentTimeMillis() to v
                }
            }
            v
        }
        val inCorso = inVolo.putIfAbsent(lank, mia)
        if (inCorso != null) return try { inCorso.get() } catch (e: Exception) { null }
        try {
            mia.run()
            return mia.get()
        } finally {
            inVolo.remove(lank)
        }
    }

    private val inVolo = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.FutureTask<VideoInfo?>>()

    private fun videoFile(lank: String): File? = dir?.let { File(it, "v_" + lank.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json") }

    private fun saveVideoDisk(lank: String, v: VideoInfo) {
        try {
            val q = org.json.JSONArray()
            v.qualities.forEach { q.put(JSONObject().put("l", it.label).put("h", it.height).put("u", it.url).put("s", it.subs ?: JSONObject.NULL)) }
            val o = JSONObject().put("t", v.title).put("q", q).put("d", v.description).put("c", v.category ?: JSONObject.NULL)
                .put("i", v.image ?: JSONObject.NULL).put("L", v.imageLarge ?: JSONObject.NULL).put("n", v.seconds)
            videoFile(lank)?.writeText(o.toString())
        } catch (e: Exception) { /* non importante */ }
    }

    private fun loadVideoDisk(lank: String): VideoInfo? {
        return try {
            val f = videoFile(lank) ?: return null
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 12L * 3600 * 1000) return null
            val o = JSONObject(f.readText())
            val qa = o.getJSONArray("q")
            val qs = ArrayList<Quality>()
            for (i in 0 until qa.length()) {
                val e = qa.getJSONObject(i)
                qs.add(Quality(e.getString("l"), e.getInt("h"), e.getString("u"), e.optString("s").takeIf { it.isNotBlank() && it != "null" }))
            }
            if (qs.isEmpty()) return null
            fun s(k: String) = o.optString(k).takeIf { it.isNotBlank() && it != "null" }
            VideoInfo(o.getString("t"), qs, o.optString("d"), s("c"), s("i"), s("L"), o.optInt("n"))
        } catch (e: Exception) {
            null
        }
    }

    private fun loadVideoNet(lank: String): VideoInfo? {
        val json = get("media-items/$LINGUA/${Uri.encode(lank)}?clientType=www") ?: return null
        val media = json.optJSONArray("media")?.optJSONObject(0) ?: return null
        val files = media.optJSONArray("files") ?: return null
        val out = ArrayList<Quality>()
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val url = f.optString("progressiveDownloadURL")
            val mime = f.optString("mimetype", "video/mp4")
            if (url.isBlank() || !(mime.startsWith("video") || mime.startsWith("audio"))) continue
            val h = f.optInt("frameHeight", 0)
            val label = f.optString("label").let { if (it == "null") "" else it }.ifBlank { if (mime.startsWith("audio")) "Audio" else if (h > 0) "${h}p" else "Video" }
            val subs = f.optJSONObject("subtitles")?.optString("url")?.takeIf { it.isNotBlank() }
            out.add(Quality(label, h, url, subs))
        }
        if (out.isEmpty()) return null
        out.sortByDescending { it.height }
        return VideoInfo(
            media.optString("title"),
            out,
            media.optString("description"),
            media.optString("primaryCategory").ifBlank { null },
            image(media),
            imageLarge(media),
            media.optDouble("duration", 0.0).toInt()
        )
    }

    // ------------------------------------------------------------------ gli elenchi

    /** La miniatura più adatta di una voce (16:9 piccola, poi le altre forme). */
    private fun image(o: JSONObject?): String? {
        val im = o?.optJSONObject("images") ?: return null
        for ((k, s) in listOf("wss" to "sm", "wss" to "lg", "lss" to "lg", "pnr" to "lg", "sqr" to "lg")) {
            im.optJSONObject(k)?.optString(s)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    /** La miniatura grande (per la locandina della pagina del video). */
    private fun imageLarge(o: JSONObject?): String? {
        val im = o?.optJSONObject("images") ?: return null
        for ((k, v) in listOf("wss" to "lg", "lss" to "lg", "pnr" to "lg", "sqr" to "lg")) {
            im.optJSONObject(k)?.optString(v)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return image(o)
    }

    /** Gli ultimi brani audio usciti (dal contenitore «Audio»), dal più recente. Sempre dalla rete. */
    fun latestAudio(max: Int): List<Media> {
        val json = try { get("categories/$LINGUA/Audio?detailed=1&clientType=www") } catch (e: Exception) { null } ?: return emptyList()
        val subs = json.optJSONObject("category")?.optJSONArray("subcategories") ?: return emptyList()
        val all = ArrayList<Media>()
        for (i in 0 until subs.length()) {
            val arr = subs.optJSONObject(i)?.optJSONArray("media") ?: continue
            for (k in 0 until arr.length()) {
                val m = arr.optJSONObject(k) ?: continue
                val lank = m.optString("languageAgnosticNaturalKey")
                if (!lank.endsWith("_AUDIO")) continue
                all.add(Media(lank, m.optString("title"), image(m), m.optDouble("duration", 0.0).toInt(), m.optString("firstPublished")))
            }
        }
        return all.distinctBy { it.lank }.sortedByDescending { it.published }.take(max)
    }

    /** Come [fetchVideo] ma aspetta la risposta (da usare fuori dal thread principale). */
    fun videoSync(lank: String): VideoInfo? = try { loadVideo(lank) } catch (e: Exception) { null }

    /** Prepara i dati di un video in sottofondo (cursore fermo su una scheda): al clic il lettore parte subito */
    private val inPreparazione = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pagineVideo = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val pagineProvate = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pagineCoda = java.util.concurrent.Executors.newFixedThreadPool(2)

    /** Una pagina del sito che contiene un video: si legge in sottofondo e si prepara il video principale */
    fun prefetchPage(url: String) {
        pagineVideo[url]?.let { prefetchSfondo(it); return }
        if (!pagineProvate.add(url)) return
        pagineCoda.execute {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 8000
                    c.readTimeout = 10000
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) JW-ORG-TV")
                    if (c.responseCode != 200) return@execute
                    val html = c.inputStream.bufferedReader().use { r -> val b = CharArray(400_000); val n = r.read(b); String(b, 0, maxOf(n, 0)) }
                    val key = Regex("(pub-[A-Za-z0-9_\\-]+_VIDEO)", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
                        ?: Regex("docid=(\\d+)").find(html)?.groupValues?.get(1)?.let { "docid-${it}_1_VIDEO" }
                    if (key != null) {
                        pagineVideo[url] = key
                        prefetchSfondo(key)
                    }
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) { /* al clic si riprova */ }
        }
    }

    /** Il video che il cursore ha sotto adesso: una preparazione non ancora partita per un altro video si annulla */
    @Volatile private var voluto: String? = null
    private val poolHover = java.util.concurrent.Executors.newFixedThreadPool(2)

    /** Cursore appena arrivato su un video: si prepara subito. Se esce prima che parta, non si fa niente. */
    fun prefetch(lank: String) {
        voluto = lank
        synchronized(videoCache) { if (videoCache[lank] != null) return }
        poolHover.execute {
            if (voluto != lank) return@execute // il cursore è già altrove
            try { loadVideo(lank) } catch (e: Exception) { /* al clic si riprova */ }
        }
    }

    /** Il cursore è uscito dalla scheda o dal link */
    fun lascia() { voluto = null }

    /** Preparazione in sottofondo senza annullamento (tutti i link della pagina) */
    fun prefetchSfondo(lank: String) {
        if (!inPreparazione.add(lank)) return
        Thread {
            try { loadVideo(lank) } catch (e: Exception) { /* al clic si riprova */ } finally { inPreparazione.remove(lank) }
        }.start()
    }

    /** Come [fetchCategory] ma aspetta la risposta (da usare fuori dal thread principale). */
    fun categorySync(key: String): Category? = cached(key) ?: loadDisk(key) ?: try { loadCategory(key) } catch (e: Exception) { null }

    /** Sempre dalla rete (per la fila del launcher, che deve seguire il sito); la copia su disco solo se la rete manca. */
    fun categoryFresh(key: String): Category? =
        try { loadCategory(key) } catch (e: Exception) { null } ?: cached(key) ?: loadDisk(key)

    /** Una categoria già in memoria (non fa richieste), se c'è. */
    fun cachedCategory(key: String): Category? = cached(key)

    private fun parseMedia(arr: org.json.JSONArray?): List<Media> {
        val out = ArrayList<Media>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val lank = m.optString("languageAgnosticNaturalKey")
            if (!lank.endsWith("_VIDEO")) continue
            out.add(Media(lank, m.optString("title"), image(m), m.optDouble("duration", 0.0).toInt(), m.optString("firstPublished")))
        }
        return out
    }

    /**
     * Chiede una categoria (es. «VideoOnDemand» = tutte le categorie dei video). Se l'elenco è già in memoria
     * (arrivato dentro quello della categoria sopra) risponde subito; chiama [done] da un altro thread.
     */
    fun fetchCategory(key: String, done: (Category?) -> Unit) {
        (cached(key) ?: loadDisk(key))?.let {
            done(it)
            return
        }
        Thread {
            val c = try {
                loadCategory(key)
            } catch (e: Exception) {
                null
            }
            done(c)
        }.start()
    }

    /** Scarica l'elenco principale in anticipo, così il primo clic è immediato (si chiama all'avvio dell'app). */
    fun prefetch() {
        Thread {
            try {
                val root = cached("VideoOnDemand") ?: loadDisk("VideoOnDemand") ?: loadCategory("VideoOnDemand")
                // Poi le categorie sotto (Studio, Ragazzi, Bibbia...): il clic su una di esse è già pronto
                root?.subs?.forEach { s ->
                    if (cached(s.key) == null && loadDisk(s.key) == null) loadCategory(s.key)
                }
                cached("LatestVideos") ?: loadDisk("LatestVideos") ?: loadCategory("LatestVideos")
            } catch (e: Exception) {
                // non importante: si riproverà al clic
            }
        }.start()
    }

    // ------------------------------------------------------------------ copia su disco degli elenchi

    @Volatile private var dir: File? = null

    /** Dove ricordare gli elenchi tra una apertura e l'altra (si chiama all'avvio dell'app). */
    fun init(ctx: Context) {
        dir = File(ctx.cacheDir, "mediator").apply { mkdirs() }
    }

    private fun diskFile(key: String): File? = dir?.let { File(it, key.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json") }

    private fun saveDisk(key: String, json: JSONObject) {
        try { diskFile(key)?.writeText(json.toString()) } catch (e: Exception) { /* non importante */ }
    }

    /** L'elenco ricordato su disco (fino a 7 giorni), subito; intanto lo si aggiorna in sottofondo dalla rete. */
    private fun loadDisk(key: String): Category? {
        return try {
            val f = diskFile(key)
            if (f == null || !f.exists() || System.currentTimeMillis() - f.lastModified() > 7L * 24 * 3600 * 1000) return null
            val c = parseCategory(key, JSONObject(f.readText())) ?: return null
            Thread { try { loadCategory(key) } catch (e: Exception) { /* resta la copia */ } }.start()
            c
        } catch (e: Exception) {
            null
        }
    }

    private fun loadCategory(key: String): Category? {
        val json = get("categories/$LINGUA/${Uri.encode(key)}?detailed=0&clientType=www") ?: return null
        saveDisk(key, json)
        return parseCategory(key, json)
    }

    private fun parseCategory(key: String, json: JSONObject): Category? {
        val cat = json.optJSONObject("category") ?: return null
        val subsJson = cat.optJSONArray("subcategories")
        val subs = ArrayList<Sub>()
        if (subsJson != null) {
            for (i in 0 until subsJson.length()) {
                val s = subsJson.optJSONObject(i) ?: continue
                val sk = s.optString("key")
                if (sk.isBlank()) continue
                val sm = parseMedia(s.optJSONArray("media"))
                subs.add(Sub(sk, s.optString("name"), image(s) ?: sm.firstOrNull()?.image))
                // Se la sottocategoria è arrivata già con i suoi video (e non ha altre sottocategorie), la si ricorda:
                // aprirla dopo non richiede nuove richieste.
                val nested = s.optJSONArray("subcategories")
                if (sm.isNotEmpty() && (nested == null || nested.length() == 0)) {
                    remember(Category(sk, s.optString("name"), emptyList(), sm))
                }
            }
        }
        val result = Category(cat.optString("key", key), cat.optString("name", ""), subs, parseMedia(cat.optJSONArray("media")))
        remember(result)
        if (result.key != key) synchronized(this) { cache[key] = System.currentTimeMillis() to result }
        return result
    }
}
