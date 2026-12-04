package it.zimu96.jwtv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Caricatore di miniature minimo, fatto a mano per non appesantire l'app.
 * Poca memoria: le immagini si riducono alla misura che serve e si tengono in 16 bit; la cache è piccola.
 */
object ImageLoader {
    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 16).toInt().coerceIn(2 * 1024 * 1024, 10 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val ui = Handler(Looper.getMainLooper())

    /** Mette la miniatura di [url] dentro [view] (larga circa [targetW] pixel); se non c'è la lascia vuota. */
    fun load(url: String?, view: ImageView, targetW: Int) {
        view.tag = url
        view.setImageDrawable(null)
        if (url == null) return
        cache.get(url)?.let {
            view.setImageBitmap(it)
            return
        }
        pool.execute {
            val bmp = try {
                download(url, targetW)
            } catch (e: Exception) {
                null
            }
            if (bmp != null) {
                cache.put(url, bmp)
                ui.post { if (view.tag == url) view.setImageBitmap(bmp) }
            }
        }
    }

    /** Scarica un'immagine grande a piena qualità (per lo zoom). Da chiamare fuori dal thread principale. */
    fun fetchBitmap(url: String, maxW: Int): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = 20000
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null // non è un'immagine
            // Larghezza E altezza entro il limite (la TV ha poca memoria e un limite per le immagini)
            var sample = 1
            while (bounds.outWidth / sample > maxW || bounds.outHeight / sample > maxW) sample *= 2
            // Se la memoria non basta, si riprova più piccola invece di chiudere l'app
            for (attempt in 0 until 3) {
                try {
                    val o = BitmapFactory.Options().apply { inSampleSize = sample }
                    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                } catch (e: OutOfMemoryError) {
                    sample *= 2
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, targetW: Int): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = 15000
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= targetW) sample *= 2
            val o = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        } finally {
            c.disconnect()
        }
    }
}
