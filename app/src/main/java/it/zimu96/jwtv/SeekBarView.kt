package it.zimu96.jwtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** Barra di avanzamento del video: grigia, con la parte già caricata più chiara e quella vista in blu. */
class SeekBarView(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    private val loaded = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x80FFFFFF.toInt() }
    private val played = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ctx.getColor(R.color.barra_blu) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val r = RectF()
    private var pos = 0L
    private var buf = 0L
    private var dur = 0L

    fun set(position: Long, buffered: Long, duration: Long) {
        pos = position
        buf = buffered
        dur = duration
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), (18 * d).toInt())
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = 8f * d
        val top = (height - h) / 2f
        val rad = h / 2f
        r.set(0f, top, w, top + h)
        c.drawRoundRect(r, rad, rad, track)
        if (dur <= 0) return
        val b = (buf.toFloat() / dur).coerceIn(0f, 1f) * w
        val p = (pos.toFloat() / dur).coerceIn(0f, 1f) * w
        r.set(0f, top, b, top + h)
        c.drawRoundRect(r, rad, rad, loaded)
        r.set(0f, top, p, top + h)
        c.drawRoundRect(r, rad, rad, played)
        c.drawCircle(p.coerceIn(rad, w - rad), height / 2f, 8f * d, dot)
    }
}
