package it.zimu96.jwtv

import android.app.Activity
import android.content.Intent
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
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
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
 * - Parte con la risoluzione PIÙ ALTA che il sito offre per quel video; il tasto «Qualità» la cambia al volo.
 * - Se il video è stato scaricato parte da quello salvato (anche senza rete) e lo dice («offline»).
 * - Il D-pad comanda un vero lettore, in due modi insieme:
 *   a barra nascosta: centro = play/pausa, sinistra/destra = ∓10 s (più lungo se tieni premuto), su/giù = mostra la barra;
 *   a barra visibile: i pulsanti si scorrono con sinistra/destra e si premono con il centro; giù nasconde la barra.
 * - Tasti «Scarica» / «Elimina» per vederlo offline, e «Pagina» per andare alla pagina del video con i correlati.
 * - Indietro chiude il video (o il menu delle risoluzioni, se aperto) e porta alla pagina di quel video (in stile sito, [SiteHtml]).
 * - Qui NON c'è la freccia del mouse.
 */
class PlayerActivity : Activity() {
    companion object {
        const val EXTRA_KEY = "key"
        const val EXTRA_T0 = "t0"
        const val EXTRA_FROM_PAGE = "fromPage"
        const val EXTRA_FROM_CARD = "fromCard"

        /** Per riprodurre un file scaricato (MP3, MP4...): percorso del file e titolo. */
        const val EXTRA_FILE = "file"
        const val EXTRA_TITLE = "title"
    }

    private val h = Handler(Looper.getMainLooper())
    private val d by lazy { resources.displayMetrics.density }

    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    /** Copertina per l'audio: così non resta uno schermo nero. */
    private lateinit var cover: ImageView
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
    private lateinit var btnDl: TextView
    private lateinit var btnPage: TextView
    private lateinit var hint: TextView
    private lateinit var menuPanel: LinearLayout

    private var key = ""
    private var fromPage = false
    /** Aperto da una scheda del launcher: con Indietro si vede la pagina del video, poi un altro Indietro torna al launcher. */
    private var fromCard = false
    /** Momento del clic (per misurare quanto ci mette il video a partire) */
    private var t0 = 0L
    private var primoFotogramma = false
    /** Dal clic ai dati del video (0 = già pronti o non misurato) */
    private var tInfo = 0L
    private var player: ExoPlayer? = null
    private var info: JwApi.VideoInfo? = null
    private var current: JwApi.Quality? = null
    private var offline: Offline.Item? = null
    private var playingLocal = false
    private var title = ""
    private var subsOn = false
    private var barVisible = false
    private var menuOpen = false
    private var longBack = false
    private var hiddenMenu: android.app.Dialog? = null
    private val longBackRunnable = Runnable {
        if (hiddenMenu?.isShowing != true) {
            longBack = true
            showHiddenMenu()
        }
    }
    private var leaving = false
    private var fileMode = false
    private var ended = false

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
        // Un file scaricato (MP3, MP4...): si riproduce da solo, senza rete e senza pagina del video
        // Aperto da una scheda della schermata iniziale: l'indirizzo jwtv://video/<chiave>. In quel caso si ignora
        // tutto il resto (l'attività è raggiungibile da altre app, un file non deve poter essere indicato da fuori).
        val link = intent.data?.takeIf { it.scheme == "jwtv" && it.host == "video" }
        val filePath = if (link == null) intent.getStringExtra(EXTRA_FILE) else null
        if (filePath != null) {
            startFile(java.io.File(filePath), intent.getStringExtra(EXTRA_TITLE) ?: "")
            return
        }
        key = link?.lastPathSegment ?: intent.getStringExtra(EXTRA_KEY) ?: run { finish(); return }
        t0 = intent.getLongExtra(EXTRA_T0, 0L)
        fromCard = link != null
        fromPage = intent.getBooleanExtra(EXTRA_FROM_PAGE, false)

        offline = Offline.get(this, key)
        // Se un download di questo video è già in corso, la barra ne segue l'avanzamento
        Offline.attach(key, { updateButtons() }, { ok, msg -> downloadEnded(ok, msg) })

        val local = offline
        if (local != null) {
            // Scaricato: parte subito da quello salvato, senza aspettare la rete
            startLocal(local)
            JwApi.fetchVideo(key) { result ->
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && result != null) {
                        info = result
                        updateButtons()
                    }
                }
            }
        } else {
            spinner.visibility = View.VISIBLE
            JwApi.fetchVideo(key) { result ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (result == null) {
                        Toast.makeText(this, "Non riesco a caricare il video. Controlla la rete.", Toast.LENGTH_LONG).show()
                        finish()
                    } else {
                        startOnline(result)
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ schermata

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        surface = SurfaceView(this)
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))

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
        btnQuality = button("Qualità") { openMenu() }
        btnSubs = button("Sottotitoli: no") { toggleSubs() }
        btnSubs.visibility = View.GONE
        btnDl = button("Scarica") { onDownloadClick() }
        btnPage = button("Pagina") { leave(forcePage = true) }
        for (b in listOf(btnBack, btnPlay, btnFwd, btnQuality, btnSubs, btnDl, btnPage)) {
            row.addView(b, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (10 * d).toInt() })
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
        textSize = 18f
        setTextColor(Color.WHITE)
        setPadding((18 * d).toInt(), (12 * d).toInt(), (18 * d).toInt(), (12 * d).toInt())
        isFocusable = true
        isClickable = true
        background = focusBackground()
        setOnClickListener { onClick() }
    }

    private fun menuItem(text: String, onClick: () -> Unit): TextView = button(text, onClick).apply {
        minWidth = (320 * d).toInt()
        textSize = 22f
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(getColor(R.color.barra_blu))
                cornerRadius = 10 * d
            })
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
    }

    // ------------------------------------------------------------------ riproduzione

    /** Un brano audio non ha immagine in movimento: si mostra la miniatura (la stessa della fila nel launcher). */
    private fun showCover(url: String?) {
        if (url == null) return
        cover.visibility = View.VISIBLE
        Thread {
            val bmp = try { ImageLoader.fetchBitmap(url, 1280) } catch (t: Throwable) { null }
            if (bmp != null) runOnUiThread { if (!isFinishing && !isDestroyed) cover.setImageBitmap(bmp) }
        }.start()
    }

    private fun startOnline(v: JwApi.VideoInfo) {
        info = v
        if (t0 != 0L) tInfo = android.os.SystemClock.uptimeMillis() - t0
        if (v.qualities.first().label == "Audio") showCover(v.imageLarge ?: v.image)
        title = v.title
        // La risoluzione più alta offerta dal sito per questo video
        current = v.qualities.first()
        playingLocal = false
        btnSubs.visibility = if (v.qualities.any { it.subs != null }) View.VISIBLE else View.GONE
        updateButtons()
        playUrl(current!!.url, current!!.subs ?: v.qualities.firstNotNullOfOrNull { it.subs }, 0L)
        h.post(tick)
    }

    private fun startLocal(o: Offline.Item) {
        if (key.endsWith("_AUDIO")) showCover(o.image)
        title = o.title
        playingLocal = true
        current = null
        btnSubs.visibility = if (o.subs != null) View.VISIBLE else View.GONE
        updateButtons()
        play(Uri.fromFile(o.file), o.subs?.let { Uri.fromFile(it) }, 0L)
        h.post(tick)
    }

    private fun startFile(f: java.io.File, name: String) {
        fileMode = true
        title = name.ifBlank { f.name }
        playingLocal = true
        // Per un file solo i comandi di base
        for (b in listOf(btnQuality, btnSubs, btnDl, btnPage)) b.visibility = View.GONE
        updateButtons()
        play(Uri.fromFile(f), null, 0L)
        h.post(tick)
        showBar(true)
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
            override fun onRenderedFirstFrame() {
                if (primoFotogramma || t0 == 0L) return
                primoFotogramma = true
                val ms = android.os.SystemClock.uptimeMillis() - t0
                android.util.Log.i("jwtv-tempo", "primo fotogramma dopo ${ms} ms, dati dopo ${tInfo} ms")
                Tempi.registra(this@PlayerActivity, key, tInfo, ms)
            }

            override fun onPlaybackStateChanged(state: Int) {
                spinner.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (state == Player.STATE_ENDED) {
                    ended = true
                    HomeChannel.removeWatchNext(this@PlayerActivity, key)
                    leave()
                }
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

    private fun playUrl(url: String, subsUrl: String?, startMs: Long) = play(Uri.parse(url), subsUrl?.let { Uri.parse(it) }, startMs)

    private fun play(uri: Uri, subs: Uri?, startMs: Long) {
        val p = player ?: createPlayer()
        val mi = MediaItem.Builder().setUri(uri)
        if (subs != null) {
            mi.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(subs)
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

    /** Errore: il file scaricato non si apre → si prova online; online → si prova la risoluzione più bassa successiva. */
    private fun fallBack() {
        val pos = player?.currentPosition ?: 0L
        val inf = info
        if (playingLocal) {
            val q = inf?.qualities?.firstOrNull()
            if (q != null) {
                Toast.makeText(this, "Il file scaricato non si apre: guardo online", Toast.LENGTH_SHORT).show()
                playingLocal = false
                current = q
                playUrl(q.url, q.subs, pos)
                updateButtons()
                return
            }
        } else if (inf != null) {
            val cur = current
            val next = if (cur != null) inf.qualities.getOrNull(inf.qualities.indexOf(cur) + 1) else null
            if (next != null) {
                Toast.makeText(this, "Passo a ${next.label}", Toast.LENGTH_SHORT).show()
                current = next
                playUrl(next.url, next.subs, pos)
                updateButtons()
                return
            }
        }
        Toast.makeText(this, "Non riesco a riprodurre il video", Toast.LENGTH_LONG).show()
        finish()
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
        btnQuality.text = if (playingLocal) "Scaricato" else "Qualità: " + (current?.label ?: "")
        btnSubs.text = if (subsOn) "Sottotitoli: sì" else "Sottotitoli: no"
        val p = Offline.progress(key)
        btnDl.text = when {
            offline != null -> "Elimina download"
            p >= 0 -> "Scarico $p%"
            else -> "Scarica"
        }
        titleView.text = if (playingLocal && !fileMode) "$title   (offline)" else title
    }

    // ------------------------------------------------------------------ download

    private fun onDownloadClick() {
        when {
            offline != null -> {
                val wasLocal = playingLocal
                Offline.delete(this, key)
                offline = null
                Toast.makeText(this, "Download eliminato", Toast.LENGTH_SHORT).show()
                if (wasLocal) {
                    // Stava guardando quello scaricato: si passa online dallo stesso punto, se si può
                    val q = info?.qualities?.firstOrNull()
                    if (q != null) {
                        val pos = player?.currentPosition ?: 0L
                        playingLocal = false
                        current = q
                        playUrl(q.url, q.subs, pos)
                    } else {
                        leave()
                        return
                    }
                }
                updateButtons()
            }
            Offline.isActive(key) -> {
                Offline.cancel(key)
                Toast.makeText(this, "Download annullato", Toast.LENGTH_SHORT).show()
                updateButtons()
            }
            else -> {
                val inf = info
                val q = current ?: inf?.qualities?.firstOrNull { it.height in 1..720 } ?: inf?.qualities?.lastOrNull()
                if (inf == null || q == null) {
                    Toast.makeText(this, "Serve la rete per scaricare", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Scarico a ${q.label}", Toast.LENGTH_SHORT).show()
                    Offline.download(this, key, inf, q, { updateButtons() }, { ok, msg -> downloadEnded(ok, msg) })
                    updateButtons()
                }
            }
        }
    }

    private fun downloadEnded(ok: Boolean, msg: String?) {
        if (isFinishing || isDestroyed) return
        offline = if (ok) Offline.get(this, key) else null
        Toast.makeText(this, if (ok) "Video scaricato: ora si vede anche offline" else (msg ?: "Download non riuscito"), Toast.LENGTH_LONG).show()
        updateButtons()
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
            val prog = Offline.progress(key)
            if (prog >= 0) updateButtons()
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
        menuPanel.removeAllViews()
        var focusIndex = 0
        var index = 0
        offline?.let { o ->
            if (playingLocal) focusIndex = index
            val label = "Scaricato (${o.quality})" + if (playingLocal) "   (in uso)" else ""
            menuPanel.addView(menuItem(label) { chooseLocal(o) })
            index++
        }
        info?.qualities?.forEach { q ->
            if (!playingLocal && q === current) focusIndex = index
            val label = q.label + if (!playingLocal && q === current) "   (in uso)" else ""
            menuPanel.addView(menuItem(label) { choose(q) })
            index++
        }
        if (menuPanel.childCount == 0) {
            showHint("Nessun'altra qualità disponibile")
            return
        }
        menuPanel.visibility = View.VISIBLE
        menuOpen = true
        h.removeCallbacks(hideBarRun)
        menuPanel.getChildAt(focusIndex).requestFocus()
    }

    /** Il menu nascosto, anche durante il video: via di fuga per aggiornare l'app se la schermata principale non parte */
    private fun showHiddenMenu() {
        val wasPlaying = player?.isPlaying == true
        player?.pause()
        val d = resources.displayMetrics.density
        val dlg = android.app.Dialog(this)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setDimAmount(0.4f)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(0xF01E1E1E.toInt()); cornerRadius = 16 * d }
            val p = (12 * d).toInt()
            setPadding(p, p, p, p)
        }
        fun voce(testo: String, azione: () -> Unit) = TextView(this).apply {
            text = testo
            textSize = 22f
            setTextColor(Color.WHITE)
            minWidth = (320 * d).toInt()
            setPadding((24 * d).toInt(), (14 * d).toInt(), (24 * d).toInt(), (14 * d).toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(getColor(R.color.barra_blu)); cornerRadius = 10 * d
                })
                addState(intArrayOf(), android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            }
            setOnClickListener { azione() }
        }
        box.addView(voce("Controlla aggiornamenti dell'app") { dlg.dismiss(); Updater.check(this@PlayerActivity, manual = true) })
        box.addView(voce("Aggiorna la fila della schermata iniziale") {
            dlg.dismiss()
            Toast.makeText(this@PlayerActivity, "Aggiorno la fila…", Toast.LENGTH_SHORT).show()
            HomeChannel.publishLatest(this@PlayerActivity, force = true) { Toast.makeText(this@PlayerActivity, it, Toast.LENGTH_LONG).show() }
        })
        box.addView(voce("Chiudi il video") { dlg.dismiss(); leave() })
        dlg.setContentView(box)
        dlg.setOnDismissListener { if (wasPlaying && !isFinishing) player?.play() }
        hiddenMenu = dlg
        dlg.show()
        box.getChildAt(0).requestFocus()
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
        if (!playingLocal && q === current) return
        playingLocal = false
        current = q
        playUrl(q.url, q.subs ?: info?.qualities?.firstNotNullOfOrNull { it.subs }, pos)
        updateButtons()
        showHint(q.label)
    }

    private fun chooseLocal(o: Offline.Item) {
        val pos = player?.currentPosition ?: 0L
        closeMenu()
        if (playingLocal) return
        playingLocal = true
        current = null
        play(Uri.fromFile(o.file), o.subs?.let { Uri.fromFile(it) }, pos)
        updateButtons()
        showHint("Scaricato")
    }

    // ------------------------------------------------------------------ uscita

    /**
     * Chiude il lettore. Se il video non è stato aperto dalla sua pagina, porta alla pagina del video (descrizione e
     * correlati, già pronta); se invece si arriva da lì, torna semplicemente alla pagina.
     */
    private fun leave(forcePage: Boolean = false) {
        if (leaving) return
        leaving = true
        // Un audio dalla scheda del launcher: con Indietro si torna direttamente al launcher
        if (!fromPage && !fileMode && !(fromCard && key.endsWith("_AUDIO"))) {
            // La pagina di quel video (in stile sito) si apre nella schermata principale
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_SHOW_VIDEO, key)
                    .putExtra(MainActivity.EXTRA_FROM_CARD, fromCard)
            )
        }
        finish()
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
            if (down && e.repeatCount == 0) {
                // Tenuto premuto qualche secondo: il menu nascosto (anche da qui si può aggiornare l'app)
                longBack = false
                h.removeCallbacks(longBackRunnable)
                h.postDelayed(longBackRunnable, 900)
            }
            if (up) {
                h.removeCallbacks(longBackRunnable)
                if (longBack) {
                    longBack = false // il menu si è già aperto: non si esce dal video
                } else if (hiddenMenu?.isShowing == true) {
                    hiddenMenu?.dismiss()
                } else if (menuOpen) closeMenu() else leave()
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
        saveWatchNext()
        player?.pause()
        super.onStop()
    }

    /** Un video interrotto a metà finisce nella fila «Continua a guardare» della schermata iniziale. */
    private fun saveWatchNext() {
        val p = player ?: return
        if (fileMode || ended || key.isEmpty()) return
        val dur = p.duration
        val pos = p.currentPosition
        if (dur == C.TIME_UNSET || dur <= 0) return
        if (pos > 30_000L && dur - pos > 30_000L) {
            HomeChannel.updateWatchNext(this, key, title, info?.image ?: offline?.image, pos, dur)
        } else if (dur - pos <= 30_000L) {
            HomeChannel.removeWatchNext(this, key)
        }
    }

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }
}
