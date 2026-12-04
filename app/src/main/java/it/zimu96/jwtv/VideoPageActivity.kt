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
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * La pagina di un video, fatta come quella del sito: in alto la miniatura con il triangolo di play, la lingua,
 * il titolo, «Durata», i pulsanti (Scarica / Elimina), il codice del file in piccolo; sotto la categoria con i
 * video correlati in una fila e «Vedi tutto». Si apre con Indietro dopo aver guardato un video (che parte subito:
 * la pagina è già pronta) e dalla scheda di un video correlato.
 */
class VideoPageActivity : Activity() {
    companion object {
        const val EXTRA_KEY = "key"
    }

    private val d by lazy { resources.displayMetrics.density }
    private lateinit var loading: ProgressBar
    private lateinit var thumb: ImageView
    private lateinit var titleView: TextView
    private lateinit var metaView: TextView
    private lateinit var fileView: TextView
    private lateinit var descView: TextView
    private lateinit var btnPlay: TextView
    private lateinit var btnDl: TextView
    private lateinit var relatedTitle: TextView
    private lateinit var relatedRv: RecyclerView
    private lateinit var seeAll: TextView
    private var key = ""
    private var info: JwApi.VideoInfo? = null
    private var category: String? = null
    private var related: List<JwApi.Media> = emptyList()
    private var cardW = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        key = intent.getStringExtra(EXTRA_KEY) ?: run { finish(); return }

        val screenW = resources.displayMetrics.widthPixels
        val pad = (40 * d).toInt()
        cardW = (screenW * 0.235f).toInt()

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF121212.toInt()) }
        val scroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (30 * d).toInt(), pad, (40 * d).toInt())
        }

        // Parte alta: miniatura con il triangolo di play, a destra i dati
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val imgW = ((screenW - pad * 2) * 0.44f).toInt()
        val thumbBox = FrameLayout(this)
        thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF2A3342.toInt())
        }
        thumbBox.addView(thumb, FrameLayout.LayoutParams(-1, -1))
        val playIcon = TextView(this).apply {
            text = "▶"
            textSize = 30f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(0xAA000000.toInt()); cornerRadius = 8 * d }
        }
        thumbBox.addView(playIcon, FrameLayout.LayoutParams((56 * d).toInt(), (56 * d).toInt(), Gravity.BOTTOM or Gravity.START).apply {
            setMargins((10 * d).toInt(), 0, 0, (10 * d).toInt())
        })
        top.addView(thumbBox, LinearLayout.LayoutParams(imgW, imgW * 9 / 16))

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((30 * d).toInt(), 0, 0, 0)
        }
        right.addView(TextView(this).apply {
            text = "Italiano"
            textSize = 16f
            setTextColor(0xFFB6BEC9.toInt())
        })
        titleView = TextView(this).apply {
            textSize = 30f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        right.addView(titleView)
        metaView = TextView(this).apply { textSize = 18f; setTextColor(0xFFB6BEC9.toInt()); setPadding(0, (8 * d).toInt(), 0, 0) }
        right.addView(metaView)
        descView = TextView(this).apply {
            textSize = 17f
            setTextColor(0xFFD5DAE2.toInt())
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (10 * d).toInt(), 0, 0)
        }
        right.addView(descView)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnPlay = button("Riproduci") {
            startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_KEY, key)
                    .putExtra(PlayerActivity.EXTRA_FROM_PAGE, true)
            )
        }
        btnDl = button("Scarica") { onDownloadClick() }
        buttons.addView(btnPlay, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (12 * d).toInt() })
        buttons.addView(btnDl)
        right.addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (16 * d).toInt() })
        fileView = TextView(this).apply { textSize = 14f; setTextColor(0xFF7F8896.toInt()); setPadding(0, (10 * d).toInt(), 0, 0) }
        right.addView(fileView)
        top.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        col.addView(top)

        // Sezione della categoria: titolo, fila di video correlati, «Vedi tutto»
        relatedTitle = TextView(this).apply {
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, (34 * d).toInt(), 0, (8 * d).toInt())
        }
        col.addView(relatedTitle)
        relatedRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@VideoPageActivity, LinearLayoutManager.HORIZONTAL, false)
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            itemAnimator = null
            adapter = Adapter()
            visibility = View.GONE
        }
        col.addView(relatedRv, LinearLayout.LayoutParams(-1, -2))
        seeAll = button("Vedi tutto") {
            category?.let { startActivity(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.EXTRA_KEY, it)) }
        }
        seeAll.visibility = View.GONE
        col.addView(seeAll, LinearLayout.LayoutParams(-2, -2).apply { topMargin = (14 * d).toInt() })

        scroll.addView(col, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        loading = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(getColor(R.color.barra_blu))
        }
        root.addView(loading, FrameLayout.LayoutParams(-1, (6 * d).toInt(), Gravity.TOP))
        setContentView(root)
        hideSystemBars()

        // Se il video è scaricato la pagina c'è anche senza rete
        Offline.get(this, key)?.let { fill(it.title, it.description, it.seconds, it.image, null) }
        JwApi.fetchVideo(key) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                loading.visibility = View.GONE
                if (result != null) {
                    info = result
                    category = result.category
                    fill(result.title, result.description, result.seconds, result.image, result.qualities.firstOrNull()?.url)
                    result.category?.let { cat ->
                        JwApi.fetchCategory(cat) { c ->
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed && c != null) {
                                    related = c.media.filter { it.lank != key }
                                    if (related.isNotEmpty()) {
                                        relatedTitle.text = c.name
                                        relatedRv.visibility = View.VISIBLE
                                        seeAll.visibility = View.VISIBLE
                                        relatedRv.adapter?.notifyDataSetChanged()
                                    }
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
        setPadding((26 * d).toInt(), (13 * d).toInt(), (26 * d).toInt(), (13 * d).toInt())
        isFocusable = true
        isClickable = true
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                setColor(getColor(R.color.barra_blu)); cornerRadius = 8 * d
            })
            addState(intArrayOf(), GradientDrawable().apply { setColor(0xFF4A6DA7.toInt()); cornerRadius = 8 * d; alpha = 190 })
        }
        setOnClickListener { onClick() }
    }

    private fun fill(title: String, desc: String?, seconds: Int, image: String?, fileUrl: String?) {
        titleView.text = title
        descView.text = desc ?: ""
        val dur = if (seconds > 0) "Durata: " + Card.duration(seconds) else ""
        metaView.text = listOf(dur, if (Offline.has(this, key)) "Scaricato" else "").filter { it.isNotEmpty() }.joinToString("   ·   ")
        // Il codice del file, in piccolo, come sul sito (es. jwbvod26-51_I_01.mp4)
        fileView.text = fileUrl?.substringBefore('?')?.substringAfterLast('/')?.replace(Regex("_r[0-9]+P"), "") ?: ""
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
        info?.let { fill(it.title, it.description, it.seconds, it.image, it.qualities.firstOrNull()?.url) }
    }

    private fun onDownloadClick() {
        when {
            Offline.has(this, key) -> Panel.confirm(
                this, "Eliminare il download?", "Il video scaricato verrà tolto dalla TV.", "Elimina", "Tieni"
            ) {
                Offline.delete(this, key)
                Toast.makeText(this, "Download eliminato", Toast.LENGTH_SHORT).show()
                refreshDownload()
                info?.let { fill(it.title, it.description, it.seconds, it.image, it.qualities.firstOrNull()?.url) } ?: finish()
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

    private inner class Holder(val card: Card) : RecyclerView.ViewHolder(card.root)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = related.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val c = Card(this@VideoPageActivity, d, cardW)
            c.root.layoutParams = RecyclerView.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins((7 * d).toInt(), (7 * d).toInt(), (7 * d).toInt(), (7 * d).toInt())
            }
            return Holder(c)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val m = related[position]
            h.card.title.text = m.title
            val dur = if (m.seconds > 0) Card.duration(m.seconds) else "Video"
            h.card.sub.text = if (Offline.has(this@VideoPageActivity, m.lank)) "Scaricato  ·  $dur" else dur
            ImageLoader.load(m.image, h.card.img, cardW)
            h.card.root.setOnClickListener {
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
        relatedRv.adapter?.notifyDataSetChanged()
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
