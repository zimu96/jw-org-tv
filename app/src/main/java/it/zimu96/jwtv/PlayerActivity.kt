package it.zimu96.jwtv

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.SubtitleView
import kotlin.math.abs

/**
 * Lettore video nativo, a tutto schermo, al posto di quello pesante del sito.
 *
 * - Parte con la risoluzione PIÙ ALTA che il sito offre per quel video; il tasto «Risoluzione» la cambia al volo.
 * - Il D-pad comanda un vero lettore, in due modi insieme:
 *   a barra nascosta: centro = play/pausa, sinistra/destra = ∓10 s (più lungo se tieni premuto), su/giù = mostra la barra;
 *   a barra visibile: i pulsanti si scorrono con sinistra/destra e si premono con il centro; giù nasconde la barra.
 * - Indietro chiude il video (o il menu delle risoluzioni, se aperto) e torna a dov'eri.
 * - Qui NON c'è la freccia del mouse.
 */
class PlayerActivity : Activity() {
    companion object {
        const val EXTRA_KEY = "key"
    }

    private val h = Handler(Looper.getMainLooper())
    private val d by lazy { resources.displayMetrics.density }

    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var subtitles: SubtitleView
    private lateinit var spinner: ProgressBar
    private lateinit var controls: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var timeView: TextView
    private lateinit var seekBar: SeekBarView
    private lateinit var btnBack: TextView
    private lateinit var btnPlay: TextView
    private lateinit var btnFwd: TextView
    private lateinit var btnQuality: TextView
    private lateinit var btnSubs: TextView
    private lateinit var hint: TextView
    private lateinit var menuPanel: LinearLayout

    private var player: ExoPlayer? = null
    private var info: JwApi.VideoInfo? = null
    private var current: JwApi.Quality? = null
    private var subsOn = false
    private var barVisible = false
    private var menuOpen = false

    private val hideBarRun = Runnable { if (player?.isPlaying == true && !menuOpen) hideBar() }
    private val hideHintRun = Runnable { hint.visibility = View.GONE }
    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            h.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        buildUi()
        setContentView(root)
        hideSystemBars()
        val key = intent.getStringExtra(EXTRA_KEY)
        if (key == null) {
            finish()
            return
        }
        JwApi.fetchVideo(key) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result == null) {
                    Toast.makeText(this, "Non riesco a caricare il video. Controlla la rete.", Toast.LENGTH_LONG).show()
                    finish()
                } else {
                    start(result)
                }
            }
        }
    }

    // ------------------------------------------------------------------ schermata

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surface = SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))

        subtitles = SubtitleView(this).apply {
            setUserDefaultStyle()
            setUserDefaultTextSize()
            setPadding(0, 0, 0, (90 * d).toInt())
        }
        root.addView(subtitles, FrameLayout.LayoutParams(-1, -1))

        spinner = ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(getColor(R.color.barra_blu))
        }
        root.addView(spinner, FrameLayout.LayoutParams((64 * d).toInt(), (64 * d).toInt(), Gravity.CENTER))

        hint = TextView(this).apply {
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding((28 * d).toInt(), (14 * d).toInt(), (28 * d).toInt(), (14 * d).toInt())
            background = GradientDrawable().apply { setColor(0xB0000000.toInt()); cornerRadius = 14 * d }
            visibility = View.GONE
        }
        root.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        // Barra dei comandi, in basso, con sfumatura scura per leggerla sopra il video
        controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding((40 * d).toInt(), (40 * d).toInt(), (40 * d).toInt(), (24 * d).toInt())
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x00000000, 0xE6000000.toInt()))
        }
        titleView = TextView(this).apply {
            textSize = 22f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        controls.addView(titleView)
        seekBar = SeekBarView(this)
        controls.addView(seekBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * d).toInt() })
        timeView = TextView(this).apply {
            textSize = 18f
            setTextColor(0xFFCCCCCC.toInt())
        }
        controls.addView(timeView)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        btnBack = button("-10 s") { seekBy(-10_000) }
        btnPlay = button("Pausa") { toggle() }
        btnFwd = button("+10 s") { seekBy(10_000) }
        btnQuality = button("Risoluzione") { openMenu() }
        btnSubs = button("Sottotitoli: no") { toggleSubs() }
        btnSubs.visibility = View.GONE
        for (b in listOf(btnBack, btnPlay, btnFwd, btnQuality, btnSubs)) {
            row.addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (14 * d).toInt() })
        }
        controls.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (10 * d).toInt() })
        root.addView(controls, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        // Menu delle risoluzioni (si apre dal pulsante)
        menuPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
            background = GradientDrawable().apply { setColor(0xF01E1E1E.toInt()); cornerRadius = 16 * d }
        }
        root.addView(menuPanel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    }

    private fun focusBackground(): StateListDrawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
            setColor(getColor(R.color.barra_blu))
            cornerRadius = 12 * d
        })
        addState(intArrayOf(), GradientDrawable().apply {
            setColor(0x33FFFFFF)
            cornerRadius = 12 * d
        })
    }

    private fun button(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 22f
        setTextColor(Color.WHITE)
        setPadding((26 * d).toInt(), (14 * d).toInt(), (26 * d).toInt(), (14 * d).toInt())
        isFocusable = true
        isClickable = true
        background = focusBackground()
        setOnClickListener { onClick() }
    }

    private fun menuItem(text: String, onClick: () -> Unit): TextView = button(text, onClick).apply {
        minWidth = (300 * d).toInt()
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(getColor(R.color.barra_blu))
                cornerRadius = 10 * d
            })
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    // ------------------------------------------------------------------ riproduzione

    private fun start(v: JwApi.VideoInfo) {
        info = v
        titleView.text = v.title
        // La risoluzione più alta offerta dal sito per questo video
        current = v.qualities.first()
        btnSubs.visibility = if (v.qualities.any { it.subs != null }) View.VISIBLE else View.GONE
        updateButtons()
        play(current!!, 0L)
        h.post(tick)
    }

    private fun createPlayer(): ExoPlayer {
        // Poca memoria e poca CPU per la Chromecast HD: buffer corto, niente buffer all'indietro
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 30_000, 1_500, 3_000)
            .setBackBuffer(0, false)
            .build()
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val p = ExoPlayer.Builder(this, renderers).setLoadControl(load).build()
        p.setVideoSurfaceView(surface)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                spinner.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (state == Player.STATE_ENDED) finish()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateButtons()
                if (isPlaying) scheduleHide() else if (barVisible) h.removeCallbacks(hideBarRun)
            }

            override fun onCues(cueGroup: CueGroup) {
                subtitles.setCues(if (subsOn) cueGroup.cues else emptyList())
            }

            override fun onPlayerError(error: PlaybackException) = fallBack()
        })
        player = p
        return p
    }

    private fun play(q: JwApi.Quality, startMs: Long) {
        val p = player ?: createPlayer()
        val mi = MediaItem.Builder().setUri(q.url)
        val subUrl = q.subs ?: info?.qualities?.firstNotNullOfOrNull { it.subs }
        if (subUrl != null) {
            mi.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(subUrl))
                        .setMimeType(MimeTypes.TEXT_VTT)
                        .setLanguage("it")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            )
        }
        p.setMediaItem(mi.build(), startMs)
        p.prepare()
        p.playWhenReady = true
        applySubs()
    }

    /** Errore con questa risoluzione: si prova la più bassa successiva, dal punto in cui eri. */
    private fun fallBack() {
        val inf = info ?: return
        val cur = current ?: return
        val next = inf.qualities.getOrNull(inf.qualities.indexOf(cur) + 1)
        if (next != null) {
            Toast.makeText(this, "Passo a ${next.label}", Toast.LENGTH_SHORT).show()
            val pos = player?.currentPosition ?: 0L
            current = next
            play(next, pos)
            updateButtons()
        } else {
            Toast.makeText(this, "Non riesco a riprodurre il video", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun toggle() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            showBar(false)
        } else {
            p.play()
        }
    }

    private fun seekBy(delta: Long) {
        val p = player ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val target = (p.currentPosition + delta).coerceIn(0L, (dur - 1000L).coerceAtLeast(0L))
        p.seekTo(target)
        showHint((if (delta > 0) "+" else "-") + abs(delta / 1000) + " s   " + fmt(target))
        updateProgress()
    }

    private fun toggleSubs() {
        subsOn = !subsOn
        applySubs()
        updateButtons()
    }

    private fun applySubs() {
        val p = player ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subsOn)
            .build()
        if (!subsOn) subtitles.setCues(emptyList())
    }

    private fun updateButtons() {
        btnPlay.text = if (player?.isPlaying == true) "Pausa" else "Play"
        btnQuality.text = "Risoluzione: " + (current?.label ?: "")
        btnSubs.text = if (subsOn) "Sottotitoli: sì" else "Sottotitoli: no"
    }

    // ------------------------------------------------------------------ barra e messaggi

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun updateProgress() {
        val p = player ?: return
        val dur = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        if (barVisible) {
            seekBar.set(p.currentPosition, p.bufferedPosition, dur)
            timeView.text = fmt(p.currentPosition) + " / " + fmt(dur)
        }
    }

    private fun showBar(focusPlay: Boolean) {
        controls.visibility = View.VISIBLE
        barVisible = true
        updateButtons()
        updateProgress()
        if (focusPlay) btnPlay.requestFocus()
        scheduleHide()
    }

    private fun hideBar() {
        controls.visibility = View.GONE
        barVisible = false
        h.removeCallbacks(hideBarRun)
    }

    private fun scheduleHide() {
        h.removeCallbacks(hideBarRun)
        if (barVisible && player?.isPlaying == true && !menuOpen) h.postDelayed(hideBarRun, 5000)
    }

    private fun showHint(text: String) {
        hint.text = text
        hint.visibility = View.VISIBLE
        h.removeCallbacks(hideHintRun)
        h.postDelayed(hideHintRun, 900)
    }

    // ------------------------------------------------------------------ menu delle risoluzioni

    private fun openMenu() {
        val inf = info ?: return
        menuPanel.removeAllViews()
        var focusIndex = 0
        inf.qualities.forEachIndexed { i, q ->
            if (q === current) focusIndex = i
            val label = if (q === current) q.label + "   (in uso)" else q.label
            menuPanel.addView(menuItem(label) { choose(q) })
        }
        menuPanel.visibility = View.VISIBLE
        menuOpen = true
        h.removeCallbacks(hideBarRun)
        menuPanel.getChildAt(focusIndex).requestFocus()
    }

    private fun closeMenu() {
        menuPanel.visibility = View.GONE
        menuOpen = false
        btnQuality.requestFocus()
        scheduleHide()
    }

    private fun choose(q: JwApi.Quality) {
        val pos = player?.currentPosition ?: 0L
        closeMenu()
        if (q === current) return
        current = q
        play(q, pos)
        updateButtons()
        showHint(q.label)
    }

    // ------------------------------------------------------------------ tasti del telecomando

    private fun seekStep(repeat: Int): Long = when {
        repeat < 5 -> 10_000L
        repeat < 15 -> 30_000L
        else -> 60_000L
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        val up = e.action == KeyEvent.ACTION_UP
        if (code == KeyEvent.KEYCODE_BACK) {
            if (up) {
                if (menuOpen) closeMenu() else finish()
            }
            return true
        }
        if (menuOpen) return super.dispatchKeyEvent(e)
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (down && e.repeatCount == 0) toggle()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (down) player?.play()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (down) player?.pause()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (down) seekBy(30_000)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (down) seekBy(-30_000)
                return true
            }
        }
        if (barVisible) {
            // Barra visibile: i pulsanti si scorrono e si premono; giù nasconde la barra
            if (down) scheduleHide()
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) hideBar()
                return true
            }
            return super.dispatchKeyEvent(e)
        }
        // Barra nascosta: scorciatoie dirette
        when (code) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (up) {
                    toggle()
                    showHint(if (player?.isPlaying == true) "Play" else "Pausa")
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (down) seekBy(-seekStep(e.repeatCount))
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (down) seekBy(seekStep(e.repeatCount))
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (down) showBar(true)
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    // ------------------------------------------------------------------ ciclo di vita

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}
