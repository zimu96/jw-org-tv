package it.zimu96.jwtv

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * La freccia del «mouse» pilotata dal D-pad, disegnata sopra la pagina.
 *
 * È una vista PICCOLA (non a schermo intero) che si sposta con translationX/Y: così muoverla non fa
 * ridisegnare la pagina e resta fluida anche sulla Chromecast HD. Si nasconde da sola dopo circa 3 secondi
 * che sta ferma e ricompare appena la muovi ([wake]).
 *
 * Quando clicchi ([pressStart]/[pressEnd]) attorno alla punta gira una rotellina blu sottile, come la barra di
 * caricamento delle pagine: così si capisce che il clic è partito.
 */
class CursorView(ctx: Context) : View(ctx) {
    /** Posizione della punta della freccia, in pixel dello schermo. */
    var cx = 0f
        private set
    var cy = 0f
        private set

    private val d = resources.displayMetrics.density
    private val box = (72 * d).toInt()
    private val tip = box / 2f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * d
        strokeJoin = Paint.Join.ROUND
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ctx.getColor(R.color.barra_blu)
        style = Paint.Style.STROKE
        strokeWidth = 3f * d
        strokeCap = Paint.Cap.ROUND
    }
    private val ringRect = RectF(tip - 15f * d, tip - 15f * d, tip + 15f * d, tip + 15f * d)
    private val arrow = Path().apply {
        // Punta esattamente al centro della vista (tip, tip), forma classica da puntatore
        moveTo(tip, tip)
        lineTo(tip, tip + 26f * d)
        lineTo(tip + 7f * d, tip + 20f * d)
        lineTo(tip + 12f * d, tip + 31f * d)
        lineTo(tip + 17f * d, tip + 29f * d)
        lineTo(tip + 12f * d, tip + 18.5f * d)
        lineTo(tip + 21f * d, tip + 18.5f * d)
        close()
    }
    private val hideRunner = Runnable {
        animate().alpha(0f).setDuration(250).start()
        onHide?.invoke()
    }

    /** Chiamate quando la freccia compare e quando si nasconde (per mostrare/nascondere l'etichetta «Scaricati»). */
    var onShow: (() -> Unit)? = null
    var onHide: (() -> Unit)? = null

    private var ringOn = false
    private var ringAngle = 0f
    private var ringStart = 0L
    private val spin = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 650
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            ringAngle = it.animatedValue as Float
            invalidate()
        }
    }
    private val ringOff = Runnable {
        ringOn = false
        spin.cancel()
        invalidate()
    }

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
        if (ringOn) c.drawArc(ringRect, ringAngle, 270f, false, ringPaint)
    }

    /** Sposta la punta della freccia, dentro lo schermo (maxX/maxY = misure dello schermo). */
    fun place(x: Float, y: Float, maxX: Int, maxY: Int) {
        cx = x.coerceIn(0f, (maxX - 1).coerceAtLeast(0).toFloat())
        cy = y.coerceIn(0f, (maxY - 1).coerceAtLeast(0).toFloat())
        translationX = cx - tip
        translationY = cy - tip
    }

    /** La fa vedere e riparte il conto: dopo circa 3 secondi di quiete si nasconde. */
    fun wake() {
        removeCallbacks(hideRunner)
        if (alpha < 1f) {
            animate().cancel()
            alpha = 1f
            onShow?.invoke()
        }
        postDelayed(hideRunner, 3000)
    }

    /** La nasconde subito, senza dissolvenza (menu, video). */
    fun hideNow() {
        removeCallbacks(hideRunner)
        removeCallbacks(ringOff)
        ringOn = false
        spin.cancel()
        animate().cancel()
        alpha = 0f
        onHide?.invoke()
    }

    /** Inizio del clic: parte la rotellina blu. */
    fun pressStart() {
        removeCallbacks(ringOff)
        ringOn = true
        ringStart = SystemClock.uptimeMillis()
        if (!spin.isStarted) spin.start()
        invalidate()
    }

    /** Fine del clic: la rotellina resta almeno un istante, perché si veda anche con un tocco rapido. */
    fun pressEnd() {
        val left = (450L - (SystemClock.uptimeMillis() - ringStart)).coerceAtLeast(0L)
        removeCallbacks(ringOff)
        postDelayed(ringOff, left)
    }
}
