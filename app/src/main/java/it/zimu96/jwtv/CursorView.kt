package it.zimu96.jwtv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * La freccia del «mouse» pilotata dal D-pad, disegnata sopra la pagina.
 *
 * È una vista PICCOLA (non a schermo intero) che si sposta con translationX/Y: così muoverla non fa
 * ridisegnare la pagina e resta fluida anche sulla Chromecast HD. Si nasconde da sola dopo circa 3 secondi
 * che sta ferma e ricompare appena la muovi ([wake]).
 */
class CursorView(ctx: Context) : View(ctx) {
    /** Posizione della punta della freccia, in pixel dello schermo. */
    var cx = 0f
        private set
    var cy = 0f
        private set

    private val d = resources.displayMetrics.density
    private val box = (40 * d).toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * d
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        // Punta in (2dp, 2dp), forma classica da puntatore
        moveTo(2f * d, 2f * d)
        lineTo(2f * d, 28f * d)
        lineTo(9f * d, 22f * d)
        lineTo(14f * d, 33f * d)
        lineTo(19f * d, 31f * d)
        lineTo(14f * d, 20.5f * d)
        lineTo(23f * d, 20.5f * d)
        close()
    }
    private val hideRunner = Runnable { animate().alpha(0f).setDuration(250).start() }

    init {
        alpha = 0f
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(box, box)

    override fun onDraw(c: Canvas) {
        c.drawPath(arrow, fill)
        c.drawPath(arrow, line)
    }

    /** Sposta la punta della freccia, dentro lo schermo (maxX/maxY = misure dello schermo). */
    fun place(x: Float, y: Float, maxX: Int, maxY: Int) {
        cx = x.coerceIn(0f, (maxX - 1).coerceAtLeast(0).toFloat())
        cy = y.coerceIn(0f, (maxY - 1).coerceAtLeast(0).toFloat())
        // La punta è a (2dp, 2dp) dentro la vista: si compensa perché il clic avvenga proprio sulla punta
        translationX = cx - 2f * d
        translationY = cy - 2f * d
    }

    /** La fa vedere e riparte il conto: dopo circa 3 secondi di quiete si nasconde. */
    fun wake() {
        removeCallbacks(hideRunner)
        animate().cancel()
        alpha = 1f
        postDelayed(hideRunner, 3000)
    }

    /** La nasconde subito, senza dissolvenza (menu, video). */
    fun hideNow() {
        removeCallbacks(hideRunner)
        animate().cancel()
        alpha = 0f
    }
}
