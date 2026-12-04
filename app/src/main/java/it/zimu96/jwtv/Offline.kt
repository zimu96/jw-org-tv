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

/**
 * Video scaricati per guardarli senza rete. Stanno SOLO dentro l'app (cartella privata): non compaiono nella
 * memoria della TV né in nessun file manager, e si ritrovano negli elenchi dell'app, segnati come «scaricato».
 * Per ogni video: il file `.mp4`, i sottotitoli `.vtt` (se ci sono) e un `.json` con titolo, durata, categoria...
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

    /** Un download in corso; le funzioni vengono chiamate dal thread principale. */
    class Job(@Volatile var onProgress: ((Int) -> Unit)?, @Volatile var onEnd: ((Boolean, String?) -> Unit)?) {
        @Volatile var progress = 0
        @Volatile var cancelled = false
    }

    private val jobs = HashMap<String, Job>()
    private val ui = Handler(Looper.getMainLooper())

    private fun dir(ctx: Context): File = File(ctx.applicationContext.filesDir, "offline").apply { mkdirs() }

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

    @Synchronized
    fun isActive(key: String): Boolean = jobs.containsKey(key)

    /** Percentuale del download in corso, o -1 se non ce n'è. */
    @Synchronized
    fun progress(key: String): Int = jobs[key]?.progress ?: -1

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
        val job = Job(onProgress, onEnd)
        synchronized(this) {
            if (jobs.containsKey(key)) return
            jobs[key] = job
        }
        Thread {
            var ok = false
            var msg: String? = null
            try {
                run(app, key, info, q, job)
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

    private fun run(ctx: Context, key: String, info: JwApi.VideoInfo, q: JwApi.Quality, job: Job) {
        val d = dir(ctx)
        val part = File(d, "$key.part")
        var from = if (part.exists()) part.length() else 0L
        val c = URL(q.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 30000
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            val code = c.responseCode
            if (code != 200 && code != 206) throw IOException("HTTP $code")
            if (code == 200) from = 0L // il server ha ignorato la ripresa: si riparte da capo
            val total = if (code == 206) from + c.contentLengthLong else c.contentLengthLong
            if (total > 0 && d.usableSpace < total - from + 300L * 1024 * 1024) throw IOException("spazio")
            var done = from
            var last = -1
            FileOutputStream(part, from > 0).use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        if (job.cancelled) {
                            part.delete()
                            return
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
        } finally {
            c.disconnect()
        }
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
