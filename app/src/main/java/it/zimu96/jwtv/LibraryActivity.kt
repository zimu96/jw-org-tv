package it.zimu96.jwtv

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Elenchi dei video veloci, fatti dall'app con i dati del servizio pubblico di jw.org.
 * Sul sito gli stessi elenchi richiedono molto JavaScript e sulla Chromecast HD impiegano parecchio.
 *
 * Mostra le sottocategorie come riquadri e i video come schede con miniatura, titolo e durata.
 * Si naviga con il D-pad; il centro apre una sottocategoria (un'altra schermata) o fa partire il video
 * ([PlayerActivity]); Indietro torna alla schermata precedente, e alla fine al sito.
 */
class LibraryActivity : Activity() {
    companion object {
        const val EXTRA_KEY = "key"
        const val ROOT = "VideoOnDemand"
    }

    private sealed class Item(val title: String, val image: String?) {
        class Cat(val key: String, title: String, image: String?) : Item(title, image)
        class Vid(val lank: String, title: String, image: String?, val seconds: Int) : Item(title, image)
    }

    private val d by lazy { resources.displayMetrics.density }
    private lateinit var rv: RecyclerView
    private lateinit var titleView: TextView
    private lateinit var loading: ProgressBar
    private lateinit var message: TextView
    private var cols = 4
    private var cardW = 0
    private var items: List<Item> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        val key = intent.getStringExtra(EXTRA_KEY) ?: ROOT
        val screenW = resources.displayMetrics.widthPixels
        val pad = (40 * d).toInt()
        cols = if (screenW / d >= 1100f) 4 else 3
        cardW = (screenW - pad * 2 - (cols - 1) * (14 * d).toInt()) / cols

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF10151C.toInt()) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        titleView = TextView(this).apply {
            text = if (key == ROOT) "Video" else ""
            textSize = 30f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(pad, (28 * d).toInt(), pad, (14 * d).toInt())
        }
        col.addView(titleView)

        rv = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@LibraryActivity, cols)
            clipToPadding = false
            setPadding(pad, 0, pad, (40 * d).toInt())
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            itemAnimator = null
            adapter = Adapter()
        }
        col.addView(rv, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        // Barra blu di caricamento, in cima, finché l'elenco non arriva
        loading = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(getColor(R.color.barra_blu))
        }
        root.addView(loading, FrameLayout.LayoutParams(-1, (6 * d).toInt(), Gravity.TOP))

        message = TextView(this).apply {
            textSize = 22f
            setTextColor(0xFFCCCCCC.toInt())
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(message, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        setContentView(root)
        hideSystemBars()

        JwApi.fetchCategory(key) { cat -> runOnUiThread { if (!isFinishing && !isDestroyed) show(key, cat) } }
    }

    private fun show(key: String, cat: JwApi.Category?) {
        loading.visibility = View.GONE
        if (cat == null) {
            message.text = "Non riesco a caricare l'elenco.\nControlla la rete e riprova (Indietro per tornare al sito)."
            message.visibility = View.VISIBLE
            return
        }
        if (key != ROOT) titleView.text = cat.name
        val list = ArrayList<Item>()
        if (key == ROOT) {
            list.add(Item.Cat("LatestVideos", "Ultimi video", null))
            list.add(Item.Cat("FeaturedLibraryVideos", "In primo piano", null))
        }
        cat.subs.forEach { list.add(Item.Cat(it.key, it.name, it.image)) }
        cat.media.forEach { list.add(Item.Vid(it.lank, it.title, it.image, it.seconds)) }
        items = list
        if (list.isEmpty()) {
            message.text = "Qui non c'è niente da mostrare."
            message.visibility = View.VISIBLE
            return
        }
        rv.adapter?.notifyDataSetChanged()
        // Il primo elemento prende il focus, così il D-pad funziona subito
        rv.post { rv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    private fun open(item: Item) {
        when (item) {
            is Item.Cat -> startActivity(Intent(this, LibraryActivity::class.java).putExtra(EXTRA_KEY, item.key))
            is Item.Vid -> startActivity(Intent(this, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_KEY, item.lank))
        }
    }

    private fun duration(s: Int): String =
        if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

    // ------------------------------------------------------------------ elenco

    private inner class Holder(val card: LinearLayout, val img: ImageView, val title: TextView, val sub: TextView) :
        RecyclerView.ViewHolder(card)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            // Larghezza dell'immagine = cella meno i margini e il riempimento; altezza 16:9
            val imgH = ((cardW - (26 * d).toInt()) * 9 / 16)
            val card = LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = true
                isClickable = true
                setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (10 * d).toInt())
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                        setColor(0xFF1B2A44.toInt())
                        setStroke((4 * d).toInt(), getColor(R.color.barra_blu))
                        cornerRadius = 12 * d
                    })
                    addState(intArrayOf(), GradientDrawable().apply {
                        setColor(0xFF19202B.toInt())
                        setStroke((4 * d).toInt(), Color.TRANSPARENT)
                        cornerRadius = 12 * d
                    })
                }
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    setMargins((7 * d).toInt(), (7 * d).toInt(), (7 * d).toInt(), (7 * d).toInt())
                }
            }
            val img = ImageView(this@LibraryActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF2A3342.toInt())
            }
            card.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, imgH))
            val title = TextView(this@LibraryActivity).apply {
                textSize = 17f
                setTextColor(Color.WHITE)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding((4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), 0)
            }
            card.addView(title)
            val sub = TextView(this@LibraryActivity).apply {
                textSize = 14f
                setTextColor(0xFF9FB9E4.toInt())
                setPadding((4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt(), 0)
            }
            card.addView(sub)
            return Holder(card, img, title, sub)
        }

        override fun onBindViewHolder(h: Holder, position: Int) {
            val item = items[position]
            h.title.text = item.title
            h.sub.text = when (item) {
                is Item.Cat -> "Categoria"
                is Item.Vid -> if (item.seconds > 0) duration(item.seconds) else "Video"
            }
            ImageLoader.load(item.image, h.img, cardW)
            h.card.setOnClickListener { open(item) }
        }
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
