package it.zimu96.jwtv

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.security.MessageDigest

/**
 * Tutto quello che si scarica per usarlo senza rete. Sta SOLO dentro l'app (cartella privata): non compare nella
 * memoria della TV né in nessun file manager, resta quando si chiude l'app, e si ritrova negli elenchi dell'app.
 *
 * Due tipi di cose:
 * - **video** del sito (chiave `pub-..._VIDEO`): file `.mp4`, sottotitoli `.vtt` e un `.json` con titolo, categoria...
 * - **file** scaricabili dal sito (MP3, PDF, EPUB...): in una cartella a parte, con un `.json` per ognuno.
 * Un download interrotto lascia un `.part` e riprende da dove era arrivato (se il server lo permette).
 */
object Offline {
    /** Un video scaricato. */
    data class Item(
        val key: String,
        val title: String,
        val quality: String,
        val seconds: Int,
        val image: String?,
        val category: String?,
        val description: String?,
        val file: File,
        val subs: File?
    )

    /** Un file scaricato (MP3, PDF, EPUB...). */
    data class Doc(val id: String, val title: String, val ext: String, val url: String, val file: File)

    /** Un download in corso; le funzioni vengono chiamate dal thread principale. */
    class Job(@Volatile var onProgress: ((Int) -> Unit)?, @Volatile var onEnd: ((Boolean, String?) -> Unit)?) {
        @Volatile var progress = 0
        @Volatile var cancelled = false
    }

    private val jobs = HashMap<String, Job>()
    private val ui = Handler(Looper.getMainLooper())

    private fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, "offline").apply { mkdirs() }
    private fun docDir(ctx: Context): File = File(dir(ctx), "file").apply { mkdirs() }

    // ------------------------------------------------------------------ video

    fun get(ctx: Context, key: String): Item? {
        val d = dir(ctx)
        val j = File(d, "$key.json")
        val f = File(d, "$key.mp4")
        if (!j.exists() || !f.exists()) return null
        return try {
            val o = JSONObject(j.readText())
            val s = File(d, "$key.vtt")
            Item(
                key, o.optString("title"), o.optString("quality"), o.optInt("seconds"),
                o.optString("image").ifBlank { null }, o.optString("category").ifBlank { null },
                o.optString("description").ifBlank { null }, f, if (s.exists()) s else null
            )
        } catch (e: Exception) {
            null
        }
    }

    fun has(ctx: Context, key: String): Boolean = get(ctx, key) != null

    /** Tutti i video scaricati, dal più recente. */
    fun list(ctx: Context): List<Item> =
        (dir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .sortedByDescending { it.lastModified() }
            .mapNotNull { get(ctx, it.name.removeSuffix(".json")) }

    fun delete(ctx: Context, key: String) {
        cancel(key)
        val d = dir(ctx)
        for (ext in listOf("json", "mp4", "vtt", "part")) File(d, "$key.$ext").delete()
    }

    // ------------------------------------------------------------------ file (MP3, PDF, EPUB...)

    /** Nome stabile per un indirizzo. */
    fun docId(url: String): String =
        "f" + MessageDigest.getInstance("MD5").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    /** Estensione del file dentro un indirizzo (minuscola), «bin» se non si capisce. */
    fun extOf(url: String): String {
        val path = url.substringBefore('#').substringBefore('?')
        val e = path.substringAfterLast('.', "").lowercase()
        return if (e.length in 2..5 && e.all { it.isLetterOrDigit() }) e else "bin"
    }

    fun getDoc(ctx: Context, id: String): Doc? {
        val d = docDir(ctx)
        val j = File(d, "$id.json")
        if (!j.exists()) return null
        return try {
            val o = JSONObject(j.readText())
            val ext = o.optString("ext", "bin")
            val f = File(d, "$id.$ext")
            if (!f.exists()) null else Doc(id, o.optString("title"), ext, o.optString("url"), f)
        } catch (e: Exception) {
            null
        }
    }

    fun docFor(ctx: Context, url: String): Doc? = getDoc(ctx, docId(url))

    fun listDocs(ctx: Context): List<Doc> =
        (docDir(ctx).listFiles { f -> f.name.endsWith(".json") } ?: emptyArray())
            .sortedByDescending { it.lastModified() }
            .mapNotNull { getDoc(ctx, it.name.removeSuffix(".json")) }

    fun deleteDoc(ctx: Context, id: String) {
        cancel(id)
        val d = docDir(ctx)
        for (f in d.listFiles { f -> f.name.startsWith("$id.") } ?: emptyArray()) f.delete()
    }

    /** Spazio occupato da tutto quello che è scaricato, in byte. */
    fun sizeBytes(ctx: Context): Long {
        var n = 0L
        dir(ctx).listFiles()?.forEach { if (it.isFile) n += it.length() }
        docDir(ctx).listFiles()?.forEach { if (it.isFile) n += it.length() }
        return n
    }

    // ------------------------------------------------------------------ download in corso

    @Synchronized
    fun isActive(key: String): Boolean = jobs.containsKey(key)

    /** Percentuale del download in corso, o -1 se non ce n'è. */
    @Synchronized
    fun progress(key: String): Int = jobs[key]?.progress ?: -1

    /** Percentuali di tutti i download di video in corso (chiave del video → percentuale). */
    @Synchronized
    fun activeVideos(): Map<String, Int> = jobs.filterKeys { it.startsWith("pub-") }.mapValues { it.value.progress }

    /** Se il download è già in corso (es. riaperto il video), ricollega le funzioni di avanzamento e di fine. */
    @Synchronized
    fun attach(key: String, onProgress: (Int) -> Unit, onEnd: (Boolean, String?) -> Unit): Boolean {
        val j = jobs[key] ?: return false
        j.onProgress = onProgress
        j.onEnd = onEnd
        return true
    }

    @Synchronized
    fun cancel(key: String) {
        jobs[key]?.cancelled = true
    }

    private fun start(key: String, onProgress: (Int) -> Unit, onEnd: (Boolean, String?) -> Unit, body: (Job) -> Unit) {
        val job = Job(onProgress, onEnd)
        synchronized(this) {
            if (jobs.containsKey(key)) return
            jobs[key] = job
        }
        Thread {
            var ok = false
            var msg: String? = null
            try {
                body(job)
                ok = !job.cancelled
                if (job.cancelled) msg = "Download annullato"
            } catch (e: IOException) {
                msg = if (e.message == "spazio") "Spazio insufficiente sulla TV" else "Download non riuscito: si riprende da dove era arrivato"
            } catch (e: Exception) {
                msg = "Download non riuscito"
            } finally {
                synchronized(this) { jobs.remove(key) }
                ui.post { job.onEnd?.invoke(ok, msg) }
            }
        }.start()
    }

    /** Scarica il video [info] nella risoluzione [q]. Le funzioni vengono chiamate dal thread principale. */
    fun download(
        ctx: Context,
        key: String,
        info: JwApi.VideoInfo,
        q: JwApi.Quality,
        onProgress: (Int) -> Unit,
        onEnd: (Boolean, String?) -> Unit
    ) {
        val app = ctx.applicationContext
        start(key, onProgress, onEnd) { job -> runVideo(app, key, info, q, job) }
    }

    /** Scarica un file dal sito (MP3, PDF, EPUB...). Le funzioni vengono chiamate dal thread principale. */
    fun downloadDoc(
        ctx: Context,
        url: String,
        title: String,
        onProgress: (Int) -> Unit,
        onEnd: (Boolean, String?) -> Unit
    ) {
        val app = ctx.applicationContext
        val id = docId(url)
        start(id, onProgress, onEnd) { job ->
            val d = docDir(app)
            val ext = extOf(url)
            val part = File(d, "$id.part")
            if (!transfer(url, part, job, d)) return@start
            File(d, "$id.json").writeText(
                JSONObject().put("title", title.ifBlank { URLDecoder.decode(url.substringBefore('?').substringAfterLast('/'), "UTF-8") })
                    .put("ext", ext).put("url", url).toString()
            )
            part.renameTo(File(d, "$id.$ext"))
            job.progress = 100
        }
    }

    /** Scarica [urlStr] dentro [part] (riprendendo se c'è già una parte). false = annullato. */
    private fun transfer(urlStr: String, part: File, job: Job, freeDir: File): Boolean {
        var from = if (part.exists()) part.length() else 0L
        val c = URL(urlStr).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 30000
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            val code = c.responseCode
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            if (code == 200) from = 0L // il server ha ignorato la ripresa: si riparte da capo
            val total = if (code == 206) from + c.contentLengthLong else c.contentLengthLong
            if (total > 0 && freeDir.usableSpace < total - from + 300L * 1024 * 1024) throw IOException("spazio")
            var done = from
            var last = -1
            FileOutputStream(part, from > 0).use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        if (job.cancelled) {
                            part.delete()
                            return false
                        }
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (p != last) {
                                last = p
                                job.progress = p
                                ui.post { job.onProgress?.invoke(p) }
                            }
                        }
                    }
                }
            }
            return true
        } finally {
            c.disconnect()
        }
    }

    private fun runVideo(ctx: Context, key: String, info: JwApi.VideoInfo, q: JwApi.Quality, job: Job) {
        val d = dir(ctx)
        val part = File(d, "$key.part")
        if (!transfer(q.url, part, job, d)) return
        // Sottotitoli (piccoli): se non si scaricano, il video resta comunque buono
        val subUrl = q.subs ?: info.qualities.firstNotNullOfOrNull { it.subs }
        if (subUrl != null) {
            try {
                val sc = URL(subUrl).openConnection() as HttpURLConnection
                try {
                    sc.connectTimeout = 10000
                    sc.readTimeout = 15000
                    if (sc.responseCode == 200) File(d, "$key.vtt").writeBytes(sc.inputStream.use { it.readBytes() })
                } finally {
                    sc.disconnect()
                }
            } catch (e: Exception) {
                // non importante
            }
        }
        val meta = JSONObject()
            .put("title", info.title)
            .put("quality", q.label)
            .put("seconds", info.seconds)
            .put("image", info.image ?: "")
            .put("category", info.category ?: "")
            .put("description", info.description)
        File(d, "$key.json").writeText(meta.toString())
        part.renameTo(File(d, "$key.mp4"))
        job.progress = 100
    }
}
