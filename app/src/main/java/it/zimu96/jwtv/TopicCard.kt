package it.zimu96.jwtv

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * La scheda dell'argomento del giorno/settimana per la schermata iniziale della TV, disegnata dall'app.
 *
 * Il launcher disegna da solo cornice e testo sotto le schede e l'app non può cambiarli: quello che l'app controlla è
 * l'immagine. Qui si riprende lo stile del riquadro grande della home di jw.org (foto a tutto campo, pannello scuro
 * SEMITRASPARENTE a sinistra con il bordo obliquo, rubrica piccola, titolo in grassetto, sottotitolo), senza il
 * pulsante, e intorno un bordo grosso nel colore dominante della foto: così la scheda si stacca dalle altre.
 */
object TopicCard {
    const val AUTH = "it.zimu96.jworgtv.topic"
    private const val W = 960
    private const val H = 540
    private const val BORDER = 26f

    /** Perché l'ultima scheda non è stata disegnata (per la diagnosi nel menu); null = tutto bene. */
    @Volatile var lastError: String? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "topic.png")

    private fun download(url: String): Bitmap? {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", "JW-ORG-TV-app")
            if (c.responseCode == 200) c.inputStream.use { BitmapFactory.decodeStream(it) } else null
        } finally {
            c.disconnect()
        }
    }

    /** Colore dominante della foto: media dei pixel più colorati, resa piena e abbastanza chiara da vedersi. */
    private fun dominant(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 24, 24, true)
        var r = 0.0; var g = 0.0; var bl = 0.0; var wsum = 0.0
        val hsv = FloatArray(3)
        for (y in 0 until s.height) for (x in 0 until s.width) {
            val p = s.getPixel(x, y)
            Color.colorToHSV(p, hsv)
            val w = 0.15 + hsv[1] * hsv[2] // i pixel colorati e luminosi contano di più
            r += Color.red(p) * w; g += Color.green(p) * w; bl += Color.blue(p) * w; wsum += w
        }
        s.recycle()
        val avg = Color.rgb((r / wsum).toInt(), (g / wsum).toInt(), (bl / wsum).toInt())
        Color.colorToHSV(avg, hsv)
        hsv[1] = hsv[1].coerceIn(0.40f, 0.85f)
        hsv[2] = hsv[2].coerceIn(0.55f, 0.92f)
        return Color.HSVToColor(hsv)
    }

    /** Adatta il testo allo spazio: parte dalla misura grande e rimpicciolisce finché sta nelle righe date. */
    private fun fit(text: String, paint: TextPaint, width: Int, maxLines: Int, from: Float, to: Float): StaticLayout {
        var size = from
        while (true) {
            paint.textSize = size
            val l = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            if (l.lineCount <= maxLines || size <= to) {
                return if (l.lineCount <= maxLines) l
                else StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setMaxLines(maxLines)
                    .setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            }
            size -= 2f
        }
    }

    /** Disegna la scheda e la salva; restituisce l'indirizzo da dare al launcher, o null se qualcosa non va. */
    fun build(ctx: Context, imageUrl: String, eyebrow: String?, title: String, desc: String?, style: String?): Uri? {
        return try {
            lastError = null
            val photo = download(imageUrl) ?: run { lastError = "foto non scaricata"; return null }
            val color = dominant(photo)
            val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val outer = RectF(0f, 0f, W.toFloat(), H.toFloat())
            val inner = RectF(BORDER, BORDER, W - BORDER, H - BORDER)
            // Bordo grosso nel colore della foto
            p.color = color
            c.drawRoundRect(outer, 30f, 30f, p)
            // Dentro: foto, pannello semitrasparente, testo
            val clip = Path().apply { addRoundRect(inner, 16f, 16f, Path.Direction.CW) }
            c.save()
            c.clipPath(clip)
            // foto ritagliata a tutto campo (centro)
            val k = maxOf(inner.width() / photo.width, inner.height() / photo.height)
            val pw = photo.width * k
            val ph = photo.height * k
            c.drawBitmap(photo, null, RectF(inner.centerX() - pw / 2, inner.centerY() - ph / 2, inner.centerX() + pw / 2, inner.centerY() + ph / 2), p)
            val iw = inner.width(); val ih = inner.height()
            val panel = Paint(Paint.ANTI_ALIAS_FLAG)
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG)
            val left = style?.contains("light") != true
            panel.color = if (style?.contains("light") == true) Color.argb(205, 245, 245, 245) else Color.argb(165, 10, 10, 14)
            val ink = if (style?.contains("light") == true) Color.rgb(20, 20, 20) else Color.WHITE
            var tx: Float; var ty: Float; var tw: Int; var maxH: Float
            if (style?.contains("angle") == true || style == null) {
                // «angle-dark-left»: pannello a sinistra, bordo obliquo
                val path = Path().apply {
                    moveTo(inner.left, inner.top); lineTo(inner.left + iw * 0.62f, inner.top)
                    lineTo(inner.left + iw * 0.50f, inner.bottom); lineTo(inner.left, inner.bottom); close()
                }
                c.drawPath(path, panel)
                tx = inner.left + iw * 0.05f; tw = (iw * 0.46f).toInt(); ty = inner.top + ih * 0.10f; maxH = ih * 0.80f
            } else {
                // «box-…-bottom»: fascia in basso
                val bh = ih * 0.46f
                c.drawRect(inner.left, inner.bottom - bh, inner.right, inner.bottom, panel)
                tx = inner.left + iw * 0.05f; tw = (iw * 0.90f).toInt(); ty = inner.bottom - bh + ih * 0.04f; maxH = bh - ih * 0.06f
            }
            var used = 0f
            if (!eyebrow.isNullOrBlank()) {
                tp.color = ink; tp.typeface = Typeface.DEFAULT
                val l = fit(eyebrow, tp, tw, 1, 30f, 20f)
                c.save(); c.translate(tx, ty); l.draw(c); c.restore()
                used += l.height + 10f
            }
            tp.color = ink; tp.typeface = Typeface.DEFAULT_BOLD
            val tl = fit(title, tp, tw, 3, 72f, 36f)
            c.save(); c.translate(tx, ty + used); tl.draw(c); c.restore()
            used += tl.height + 14f
            // sottotitolo solo se ci sta senza rimpicciolire il resto
            if (!desc.isNullOrBlank() && used + 44f < maxH) {
                tp.typeface = Typeface.DEFAULT
                val dl = fit(desc, tp, tw, 2, 34f, 26f)
                if (used + dl.height <= maxH) {
                    c.save(); c.translate(tx, ty + used); dl.draw(c); c.restore()
                }
            }
            c.restore()
            file(ctx).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.recycle(); photo.recycle()
            // il numero in fondo cambia con il contenuto: così il launcher non tiene l'immagine vecchia
            Uri.parse("content://$AUTH/topic.png?v=" + (imageUrl + title + (desc ?: "")).hashCode().toUInt())
        } catch (t: Throwable) {
            lastError = t.toString() + " @ " + (t.stackTrace.firstOrNull()?.toString() ?: "")
            null
        }
    }

    /** Il file della scheda per il launcher (se esiste). */
    internal fun open(ctx: Context): ParcelFileDescriptor? {
        val f = file(ctx)
        return if (f.exists()) ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY) else null
    }
}

/** Fornisce al launcher l'immagine della scheda dell'argomento (solo lettura, solo quel file). */
class TopicImageProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") throw SecurityException("sola lettura")
        return TopicCard.open(context ?: return null) ?: throw java.io.FileNotFoundException()
    }
    override fun getType(uri: Uri) = "image/png"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
