package it.zimu96.jwtv

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.min

/** Vista che mostra un'immagine adattata allo schermo e la ingrandisce a livelli (1x, 2x, 3,5x) con spostamento. */
class ZoomView(ctx: Context) : View(ctx) {
    private var bmp: Bitmap? = null
    private val m = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var baseScale = 1f
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var level = 0
    private val levels = floatArrayOf(1f, 2f, 3.5f)

    fun setBitmap(b: Bitmap) {
        bmp = b
        level = 0
        fit()
        invalidate()
    }

    private fun fit() {
        val b = bmp ?: return
        if (width == 0 || height == 0) return
        baseScale = min(width / b.width.toFloat(), height / b.height.toFloat())
        scale = baseScale
        tx = (width - b.width * scale) / 2f
        ty = (height - b.height * scale) / 2f
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        fit()
    }

    /** Livello di zoom successivo (e dopo l'ultimo si torna all'immagine intera). */
    fun cycle(): Int {
        level = (level + 1) % levels.size
        val old = scale
        scale = baseScale * levels[level]
        val b = bmp ?: return level
        // Si resta sul centro dello schermo
        val imgCx = (width / 2f - tx) / old
        val imgCy = (height / 2f - ty) / old
        tx = width / 2f - imgCx * scale
        ty = height / 2f - imgCy * scale
        clamp(b)
        invalidate()
        return level
    }

    /** Sposta la parte visibile (dx, dy in pixel; positivo = verso destra/basso). */
    fun pan(dx: Float, dy: Float) {
        val b = bmp ?: return
        if (level == 0) return
        tx -= dx
        ty -= dy
        clamp(b)
        invalidate()
    }

    private fun clamp(b: Bitmap) {
        val iw = b.width * scale
        val ih = b.height * scale
        tx = if (iw <= width) (width - iw) / 2f else tx.coerceIn(width - iw, 0f)
        ty = if (ih <= height) (height - ih) / 2f else ty.coerceIn(height - ih, 0f)
    }

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        m.reset()
        m.postScale(scale, scale)
        m.postTranslate(tx, ty)
        c.drawBitmap(b, m, paint)
    }
}

/**
 * Immagine ingrandibile: si apre quando clicchi un'immagine di una pagina del sito.
 * Centro = ingrandisce (2x, 3,5x, poi torna intera), frecce = sposta quando è ingrandita, Indietro = chiude.
 */
class ImageActivity : Activity() {
    companion object {
        const val EXTRA_URL = "url"
    }

    private val h = Handler(Looper.getMainLooper())
    private val d by lazy { resources.displayMetrics.density }
    private lateinit var root: FrameLayout
    private lateinit var zoom: ZoomView
    private lateinit var spinner: ProgressBar
    private lateinit var hint: TextView
    private val hideHint = Runnable { hint.visibility = View.GONE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        zoom = ZoomView(this)
        root.addView(zoom, FrameLayout.LayoutParams(-1, -1))
        spinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(getColor(R.color.barra_blu))
        }
        root.addView(spinner, FrameLayout.LayoutParams((64 * d).toInt(), (64 * d).toInt(), Gravity.CENTER))
        hint = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding((24 * d).toInt(), (12 * d).toInt(), (24 * d).toInt(), (12 * d).toInt())
            background = GradientDrawable().apply { setColor(0xB0000000.toInt()); cornerRadius = 12 * d }
            text = "Centro: ingrandisci    Frecce: sposta    Indietro: chiudi"
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (28 * d).toInt() })
        setContentView(root)
        WindowInsetsControllerCompat(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        h.postDelayed(hideHint, 4000)

        val url = intent.getStringExtra(EXTRA_URL)
        if (url == null) {
            finish()
            return
        }
        Thread {
            val bmp = try {
                ImageLoader.fetchBitmap(url, 2048)
            } catch (e: Throwable) {
                null // qualsiasi problema (rete, memoria, file che non è un'immagine): niente chiusura dell'app
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                spinner.visibility = View.GONE
                if (bmp == null) {
                    Toast.makeText(this, "Non riesco a caricare l'immagine", Toast.LENGTH_LONG).show()
                    finish()
                } else {
                    zoom.setBitmap(bmp)
                }
            }
        }.start()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val step = (60f + minOf(e.repeatCount, 20) * 12f) * d
        when (e.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (e.action == KeyEvent.ACTION_UP) finish()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (e.action == KeyEvent.ACTION_UP) zoom.cycle()
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) zoom.pan(-step, 0f); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) zoom.pan(step, 0f); return true }
            KeyEvent.KEYCODE_DPAD_UP -> { if (down) zoom.pan(0f, -step); return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) zoom.pan(0f, step); return true }
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
