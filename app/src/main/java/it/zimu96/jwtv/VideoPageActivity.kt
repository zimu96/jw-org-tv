package it.zimu96.jwtv

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * La pagina di un video, come quella del sito: miniatura, titolo, durata, descrizione e sotto i video correlati.
 * Si apre da Indietro dopo aver guardato un video (il video parte subito, la pagina è già pronta) e dalla scheda
 * di un video correlato. Da qui si può riprodurre, scaricare per vederlo offline o eliminare il download.
 */
class VideoPageActivity : Activity() {
    companion object {
        const val EXTRA_KEY = "key"
    }

    private val d by lazy { resources.displayMetrics.density }
    private lateinit var rv: RecyclerView
    private lateinit var loading: ProgressBar
    private lateinit var header: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var metaView: TextView
    private lateinit var descView: TextView
    private lateinit var relatedTitle: TextView
    private lateinit var thumb: ImageView
    private lateinit var btnPlay: TextView
    private lateinit var btnDl: TextView
    private var key = ""
    private var info: JwApi.VideoInfo? = null
    private var related: List<JwApi.Media> = emptyList()
    private var cols = 4
    private var cellW = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        key = intent.getStringExtra(EXTRA_KEY) ?: run { finish(); return }

        val screenW = resources.displayMetrics.widthPixels
        val pad = (40 * d).toInt()
        cols = if (screenW / d >= 1100f) 4 else 3
        cellW = (screenW - pad * 2) / cols

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF10151C.toInt()) }
        buildHeader(screenW, pad)

        rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@VideoPageActivity, cols).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int) = if (position == 0) cols else 1
                }
            }
            clipToPadding = false
            setPadding(pad, 0, pad, (40 * d).toInt())
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            itemAnimator = null
            adapter = Adapter()
        }
        root.addView(rv, FrameLayout.LayoutParams(-1, -1))

        loading = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(getColor(R.color.barra_blu))
        }
        root.addView(loading, FrameLayout.LayoutParams(-1, (6 * d).toInt(), Gravity.TOP))
        setContentView(root)
        hideSystemBars()

        // Se il video è scaricato la pagina c'è anche senza rete
        Offline.get(this, key)?.let { fill(it.title, it.description, it.seconds, it.image, it.category) }
        JwApi.fetchVideo(key) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading.visibility = View.GONE
                if (result != null) {
                    info = result
                    fill(result.title, result.description, result.seconds, result.image, result.category)
                    result.category?.let { cat ->
                        JwApi.fetchCategory(cat) { c ->
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed && c != null) {
                                    related = c.media.filter { it.lank != key }
                                    relatedTitle.text = if (related.isEmpty()) "" else "Video correlati"
                                    rv.adapter?.notifyDataSetChanged()
                                }
                            }
                        }
                    }
                } else if (Offline.get(this, key) == null) {
                    Toast.makeText(this, "Non riesco a caricare la pagina del video. Controlla la rete.", Toast.LENGTH_LONG).show()
                }
            }
        }
        refreshDownload()
        Offline.attach(key, { refreshDownload() }, { ok, msg -> endDownload(ok, msg) })
    }

    private fun button(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 20f
        setTextColor(Color.WHITE)
        setPadding((28 * d).toInt(), (14 * d).toInt(), (28 * d).toInt(), (14 * d).toInt())
        isFocusable = true
        isClickable = true
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(getColor(R.color.barra_blu)); cornerRadius = 12 * d
            })
            addState(intArrayOf(), GradientDrawable().apply { setColor(0x33FFFFFF); cornerRadius = 12 * d })
        }
        setOnClickListener { onClick() }
    }

    private fun buildHeader(screenW: Int, pad: Int) {
        header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, (28 * d).toInt(), 0, (10 * d).toInt())
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val imgW = ((screenW - pad * 2) * 0.42f).toInt()
        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF2A3342.toInt())
        }
        top.addView(thumb, LinearLayout.LayoutParams(imgW, imgW * 9 / 16))

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((28 * d).toInt(), 0, 0, 0)
        }
        titleView = TextView(this).apply {
            textSize = 28f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        metaView = TextView(this).apply { textSize = 17f; setTextColor(0xFF9FB9E4.toInt()); setPadding(0, (6 * d).toInt(), 0, 0) }
        descView = TextView(this).apply {
            textSize = 18f
            setTextColor(0xFFD5DAE2.toInt())
            maxLines = 6
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (10 * d).toInt(), 0, 0)
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnPlay = button("Riproduci") {
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_KEY, key)
                    .putExtra(PlayerActivity.EXTRA_FROM_PAGE, true)
            )
        }
        btnDl = button("Scarica") { onDownloadClick() }
        buttons.addView(btnPlay, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (14 * d).toInt() })
        buttons.addView(btnDl)
        right.addView(titleView)
        right.addView(metaView)
        right.addView(descView)
        right.addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (16 * d).toInt() })
        top.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(top)

        relatedTitle = TextView(this).apply {
            textSize = 24f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, (26 * d).toInt(), 0, (6 * d).toInt())
        }
        header.addView(relatedTitle)
    }

    private fun fill(title: String, desc: String?, seconds: Int, image: String?, category: String?) {
        titleView.text = title
        descView.text = desc ?: ""
        val dur = if (seconds > 0) Card.duration(seconds) else ""
        metaView.text = listOf(dur, if (Offline.has(this, key)) "Scaricato" else "").filter { it.isNotEmpty() }.joinToString("  ·  ")
        ImageLoader.load(image, thumb, resources.displayMetrics.widthPixels / 2)
        btnPlay.post { btnPlay.requestFocus() }
    }

    // ------------------------------------------------------------------ download

    private fun refreshDownload() {
        val p = Offline.progress(key)
        btnDl.text = when {
            Offline.has(this, key) -> "Elimina download"
            p >= 0 -> "Scarico $p%  (annulla)"
            else -> "Scarica"
        }
    }

    private fun endDownload(ok: Boolean, msg: String?) {
        if (isFinishing || isDestroyed) return
        Toast.makeText(this, if (ok) "Video scaricato" else (msg ?: "Download non riuscito"), Toast.LENGTH_LONG).show()
        refreshDownload()
        info?.let { fill(it.title, it.description, it.seconds, it.image, it.category) }
    }

    private fun onDownloadClick() {
        when {
            Offline.has(this, key) -> {
                Offline.delete(this, key)
                Toast.makeText(this, "Download eliminato", Toast.LENGTH_SHORT).show()
                refreshDownload()
                info?.let { fill(it.title, it.description, it.seconds, it.image, it.category) } ?: finish()
            }
            Offline.isActive(key) -> {
                Offline.cancel(key)
                refreshDownload()
            }
            else -> {
                val inf = info
                val q = inf?.qualities?.firstOrNull { it.height in 1..720 } ?: inf?.qualities?.lastOrNull()
                if (inf == null || q == null) {
                    Toast.makeText(this, "Serve la rete per scaricare", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(this, "Scarico a ${q.label}", Toast.LENGTH_SHORT).show()
                    Offline.download(this, key, inf, q, { refreshDownload() }, { ok, msg -> endDownload(ok, msg) })
                    refreshDownload()
                }
            }
        }
    }

    // ------------------------------------------------------------------ correlati

    private inner class Holder(val v: View, val card: Card?) : RecyclerView.ViewHolder(v)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = 1 + related.size

        override fun getItemViewType(position: Int) = if (position == 0) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            if (viewType == 0) {
                // L'intestazione sta dentro l'elenco, così scorre insieme ai correlati
                (header.parent as? ViewGroup)?.removeView(header)
                header.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                return Holder(header, null)
            }
            val c = Card(this@VideoPageActivity, d, cellW)
            return Holder(c.root, c)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val card = h.card ?: return
            val m = related[position - 1]
            card.title.text = m.title
            val dur = if (m.seconds > 0) Card.duration(m.seconds) else "Video"
            card.sub.text = if (Offline.has(this@VideoPageActivity, m.lank)) "Scaricato  ·  $dur" else dur
            ImageLoader.load(m.image, card.img, cellW)
            card.root.setOnClickListener {
                // Come dalla lista: parte subito il video, Indietro porta alla sua pagina
                startActivity(
                    Intent(this@VideoPageActivity, PlayerActivity::class.java)
                        .putExtra(PlayerActivity.EXTRA_KEY, m.lank)
                        .putExtra(PlayerActivity.EXTRA_FROM_PAGE, false)
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDownload()
    }

    // ------------------------------------------------------------------ schermo intero

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }
}
