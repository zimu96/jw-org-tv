package it.zimu96.jwtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * La freccia del «mouse» pilotata dal D-pad, disegnata sopra la pagina.
 * Si nasconde da sola dopo qualche secondo che sta ferma e ricompare appena la muovi ([wake]).
 * Non fa altro: i movimenti e i clic li gestisce [MainActivity].
 */
class CursorView(ctx: Context) : View(ctx) {
    /** Posizione della punta della freccia, in pixel dentro questa vista (che copre tutto lo schermo). */
    var cx = 0f
        private set
    var cy = 0f
        private set

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * d
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        // Punta in (0,0), forma classica da puntatore
        moveTo(0f, 0f)
        lineTo(0f, 26f * d)
        lineTo(7f * d, 20f * d)
        lineTo(12f * d, 31f * d)
        lineTo(17f * d, 29f * d)
        lineTo(12f * d, 18.5f * d)
        lineTo(21f * d, 18.5f * d)
        close()
    }
    private val hideRunner = Runnable { animate().alpha(0f).setDuration(250).start() }

    init {
        alpha = 0f
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (ow == 0 && oh == 0) {
            cx = w / 2f
            cy = h / 2f
        } else {
            cx = cx.coerceIn(0f, (w - 1).toFloat())
            cy = cy.coerceIn(0f, (h - 1).toFloat())
        }
    }

    override fun onDraw(c: Canvas) {
        if (alpha == 0f) return
        c.save()
        c.translate(cx, cy)
        c.drawPath(arrow, fill)
        c.drawPath(arrow, line)
        c.restore()
    }

    /** Sposta la punta della freccia (resta dentro lo schermo). */
    fun place(x: Float, y: Float) {
        cx = x.coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat())
        cy = y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())
        invalidate()
    }

    /** La fa vedere e riparte il conto: dopo circa 3 secondi di quiete si nasconde. */
    fun wake() {
        removeCallbacks(hideRunner)
        animate().cancel()
        alpha = 1f
        invalidate()
        postDelayed(hideRunner, 3000)
    }

    /** La nasconde subito, senza dissolvenza (menu, video). */
    fun hideNow() {
        removeCallbacks(hideRunner)
        animate().cancel()
        alpha = 0f
    }
}
