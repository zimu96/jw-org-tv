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

    /**
     * Lo stile del riquadro del sito, scomposto: il sito ne ha 19, sempre «forma-tono-lato»
     * (es. angle-dark-left, xGradient-light-left, box-dark-bottom, transparent-light-center, noImage-center).
     * Valori presi dal suo foglio di stile: fondo scuro rgba(41,41,41,.9) con testo bianco, fondo chiaro
     * rgba(241,241,241,.9) con testo #121212, ombra del testo nel colore del fondo.
     */
    private class Stile(style: String?) {
        val parti = (style ?: "angle-dark-left").split('-')
        val forma: String = parti.getOrNull(0)?.lowercase().let {
            when {
                it == null -> "angle"
                it.startsWith("angle") -> "angle"
                it.startsWith("xgradient") -> "xgradient"
                it.startsWith("ygradient") -> "ygradient"
                it.startsWith("box") -> "box"
                it.startsWith("transparent") -> "transparent"
                it.startsWith("noimage") -> "noimage"
                // stile nuovo che non conosco: dal lato capisco almeno se va in basso o di fianco
                style?.contains("bottom") == true -> "box"
                else -> "xgradient"
            }
        }
        val chiaro = style?.contains("light") == true
        val lato: String = when {
            style?.contains("right") == true -> "right"
            style?.contains("center") == true -> "center"
            style?.contains("bottom") == true || forma == "box" || forma == "ygradient" -> "bottom"
            else -> "left"
        }
        val fondo = if (chiaro) Color.argb(230, 241, 241, 241) else Color.argb(230, 41, 41, 41)
        val trasparente = if (chiaro) Color.argb(0, 241, 241, 241) else Color.argb(0, 41, 41, 41)
        val inchiostro = if (chiaro) Color.rgb(0x12, 0x12, 0x12) else Color.WHITE
        val ombra = if (chiaro) Color.argb(230, 241, 241, 241) else Color.argb(230, 41, 41, 41)
    }

    /** Disegna la scheda e la salva; restituisce l'indirizzo da dare al launcher, o null se qualcosa non va. */
    fun build(ctx: Context, imageUrl: String, eyebrow: String?, title: String, desc: String?, style: String?): Uri? {
        return try {
            lastError = null
            val photo = download(imageUrl) ?: run { lastError = "foto non scaricata"; return null }
            val color = dominant(photo)
            val st = Stile(style)
            val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val outer = RectF(0f, 0f, W.toFloat(), H.toFloat())
            val inner = RectF(BORDER, BORDER, W - BORDER, H - BORDER)
            // Bordo grosso nel colore della foto, con una luce leggera in alto (più vivo, meno piatto)
            p.shader = android.graphics.LinearGradient(
                0f, 0f, 0f, H.toFloat(), lighten(color, 0.18f), color, android.graphics.Shader.TileMode.CLAMP,
            )
            c.drawRoundRect(outer, 30f, 30f, p)
            p.shader = null
            val clip = Path().apply { addRoundRect(inner, 16f, 16f, Path.Direction.CW) }
            c.save()
            c.clipPath(clip)
            val iw = inner.width()
            val ih = inner.height()
            if (st.forma == "noimage") {
                p.color = st.fondo or (0xFF shl 24)
                c.drawRect(inner, p)
            } else {
                val k = maxOf(iw / photo.width, ih / photo.height)
                val pw = photo.width * k
                val ph = photo.height * k
                c.drawBitmap(photo, null, RectF(inner.centerX() - pw / 2, inner.centerY() - ph / 2, inner.centerX() + pw / 2, inner.centerY() + ph / 2), p)
            }
            val destra = st.lato == "right"
            val panel = Paint(Paint.ANTI_ALIAS_FLAG)
            when (st.forma) {
                "angle" -> {
                    // linear-gradient(103deg, fondo 48%, trasparente 48%): bordo obliquo, 13° rispetto alla verticale
                    panel.color = st.fondo
                    val centro = iw * 0.48f
                    val d = ih * 0.115f
                    val path = Path()
                    if (!destra) {
                        path.moveTo(inner.left, inner.top); path.lineTo(inner.left + centro + d, inner.top)
                        path.lineTo(inner.left + centro - d, inner.bottom); path.lineTo(inner.left, inner.bottom)
                    } else {
                        path.moveTo(inner.right, inner.top); path.lineTo(inner.right - centro + d, inner.top)
                        path.lineTo(inner.right - centro - d, inner.bottom); path.lineTo(inner.right, inner.bottom)
                    }
                    path.close()
                    c.drawPath(path, panel)
                }
                "xgradient" -> {
                    // linear-gradient(to right, fondo, trasparente 75%)
                    val x0 = if (destra) inner.right else inner.left
                    val x1 = if (destra) inner.right - iw * 0.75f else inner.left + iw * 0.75f
                    panel.shader = android.graphics.LinearGradient(x0, 0f, x1, 0f, st.fondo, st.trasparente, android.graphics.Shader.TileMode.CLAMP)
                    c.drawRect(inner, panel)
                }
                "ygradient" -> {
                    panel.shader = android.graphics.LinearGradient(0f, inner.bottom, 0f, inner.bottom - ih * 0.7f, st.fondo, st.trasparente, android.graphics.Shader.TileMode.CLAMP)
                    c.drawRect(inner, panel)
                }
                "box" -> {
                    panel.color = st.fondo
                    c.drawRect(inner.left, inner.bottom - ih * 0.44f, inner.right, inner.bottom, panel)
                }
                else -> {} // transparent / noimage: niente fondo, il testo ha la sua ombra
            }

            // Testo: rubrica, una lineetta nel colore della foto, titolo grande, sottotitolo se ci sta
            val inBasso = st.lato == "bottom"
            val alCentro = st.lato == "center"
            val tw = when {
                inBasso -> (iw * 0.88f).toInt()
                alCentro -> (iw * 0.72f).toInt()
                else -> (iw * 0.44f).toInt()
            }
            val altezzaMax = if (inBasso) ih * 0.40f else ih * 0.82f
            val allinea = if (alCentro) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL
            fun paint(size: Float, bold: Boolean) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = st.inchiostro
                typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setShadowLayer(3f, 1.5f, 1.5f, st.ombra)
            }
            fun layout(t: String, tp: TextPaint, righe: Int, da: Float, a: Float): StaticLayout {
                var size = da
                while (true) {
                    tp.textSize = size
                    val l = StaticLayout.Builder.obtain(t, 0, t.length, tp, tw).setAlignment(allinea).setMaxLines(righe)
                        .setEllipsize(android.text.TextUtils.TruncateAt.END).build()
                    val piena = StaticLayout.Builder.obtain(t, 0, t.length, tp, tw).setAlignment(allinea).build()
                    if (piena.lineCount <= righe || size <= a) return l
                    size -= 2f
                }
            }
            val sopra = eyebrow?.takeIf { it.isNotBlank() }?.let { layout(it.uppercase(), paint(26f, false), 1, 26f, 20f) }
            val tit = layout(title, paint(70f, true), 3, 70f, 36f)
            var sotto = desc?.takeIf { it.isNotBlank() }?.let { layout(it, paint(32f, false), 2, 32f, 24f) }
            val linea = 10f + 6f + 12f // spazio + lineetta + spazio
            var tot = (sopra?.height ?: 0) + (if (sopra != null) 8f else 0f) + linea + tit.height
            if (sotto != null && tot + 14f + sotto.height > altezzaMax) sotto = null
            if (sotto != null) tot += 14f + sotto.height
            val tx = when {
                alCentro -> inner.centerX() - tw / 2f
                destra -> inner.right - iw * 0.05f - tw
                else -> inner.left + iw * 0.05f
            }
            var y = when {
                inBasso -> inner.bottom - ih * 0.44f + (ih * 0.44f - tot) / 2f
                else -> inner.top + (ih - tot) / 2f
            }
            fun disegna(l: StaticLayout) {
                c.save(); c.translate(tx, y); l.draw(c); c.restore()
                y += l.height
            }
            sopra?.let { disegna(it); y += 8f }
            // lineetta nel colore della foto (lo stesso del bordo): lega la scritta alla cornice
            y += 10f
            val lx = if (alCentro) inner.centerX() - 40f else if (destra) tx + tw - 80f else tx
            p.color = color
            c.drawRoundRect(RectF(lx, y, lx + 80f, y + 6f), 3f, 3f, p)
            y += 6f + 12f
            disegna(tit)
            sotto?.let { y += 14f; disegna(it) }
            c.restore()
            file(ctx).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            out.recycle(); photo.recycle()
            // il numero in fondo cambia con il contenuto (anche con lo stile): il launcher non tiene l'immagine vecchia
            // Un nome di file nuovo per ogni disegno diverso: nessuna memoria del launcher la scambia per quella vecchia
            // (il fornitore restituisce sempre l'immagine di adesso, qualunque sia il nome)
            Uri.parse("content://$AUTH/topic-" + (imageUrl + title + (desc ?: "") + (style ?: "")).hashCode().toUInt() + ".png")
        } catch (t: Throwable) {
            lastError = t.toString() + " @ " + (t.stackTrace.firstOrNull()?.toString() ?: "")
            null
        }
    }

    /** Il colore un po' più chiaro (per la luce in alto del bordo) */
    private fun lighten(c: Int, f: Float): Int = Color.rgb(
        (Color.red(c) + (255 - Color.red(c)) * f).toInt(),
        (Color.green(c) + (255 - Color.green(c)) * f).toInt(),
        (Color.blue(c) + (255 - Color.blue(c)) * f).toInt(),
    )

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
