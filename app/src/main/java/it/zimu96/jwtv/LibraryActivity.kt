package it.zimu96.jwtv

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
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
 * Mostra le sottocategorie come riquadri e i video come schede con miniatura, titolo e durata; i video già
 * scaricati sono segnati «Scaricato». Il riquadro «Scaricati» (in cima) li raccoglie e funziona anche senza rete.
 * Il centro apre una sottocategoria (un'altra schermata) o fa partire il video ([PlayerActivity]); Indietro torna
 * alla schermata precedente, e alla fine al sito.
 */
class LibraryActivity : Activity() {
    companion object {
        const val EXTRA_KEY = "key"
        const val ROOT = "VideoOnDemand"
        const val OFFLINE = "__scaricati__"
    }

    private sealed class Item(val title: String, val image: String?) {
        class Cat(val key: String, title: String, image: String?) : Item(title, image)
        class Vid(val lank: String, title: String, image: String?, val seconds: Int) : Item(title, image)

        /** Un file scaricato dal sito (MP3, PDF, EPUB...). */
        class Doc(val doc: Offline.Doc, title: String) : Item(title, null)
    }

    private val d by lazy { resources.displayMetrics.density }
    private lateinit var rv: RecyclerView
    private lateinit var titleView: TextView
    private lateinit var loading: ProgressBar
    private lateinit var message: TextView
    private var cols = 4
    private var cellW = 0
    private var items: List<Item> = emptyList()
    private var key = ROOT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        key = intent.getStringExtra(EXTRA_KEY) ?: ROOT
        val screenW = resources.displayMetrics.widthPixels
        val pad = (40 * d).toInt()
        cols = if (screenW / d >= 1100f) 4 else 3
        cellW = (screenW - pad * 2) / cols

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF10151C.toInt()) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        titleView = TextView(this).apply {
            text = when (key) {
                ROOT -> "Video"
                OFFLINE -> "Scaricati"
                else -> ""
            }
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

        if (key == OFFLINE) {
            loading.visibility = View.GONE
            showOffline()
        } else {
            JwApi.fetchCategory(key) { cat -> runOnUiThread { if (!isFinishing && !isDestroyed) show(cat) } }
        }
    }

    override fun onResume() {
        super.onResume()
        // Tornando da un video si aggiornano le etichette «Scaricato» (e l'elenco dei scaricati)
        if (key == OFFLINE) showOffline() else rv.adapter?.notifyDataSetChanged()
    }

    /** Tutto quello che è scaricato (video e file), dal più recente, con lo spazio occupato. Pressione lunga = elimina. */
    private fun showOffline() {
        val videos = Offline.list(this)
        val docs = Offline.listDocs(this)
        val merged = ArrayList<Pair<Long, Item>>()
        videos.forEach { merged.add(it.file.lastModified() to Item.Vid(it.key, it.title, it.image, it.seconds)) }
        docs.forEach { merged.add(it.file.lastModified() to Item.Doc(it, it.title)) }
        val list = merged.sortedByDescending { it.first }.map { it.second }
        val had = items.size
        items = list
        val mb = Offline.sizeBytes(this) / (1024 * 1024)
        titleView.text = if (list.isEmpty()) "Scaricati" else "Scaricati  ·  ${list.size}  ·  ${if (mb >= 1024) "%.1f GB".format(mb / 1024f) else "$mb MB"}"
        message.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        if (list.isEmpty()) message.text = "Niente di scaricato.\nNel lettore, nella pagina del video e accanto ai video del sito c'è il tasto di download."
        rv.adapter?.notifyDataSetChanged()
        if (list.isNotEmpty() && had == 0) rv.post { rv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
    }

    /** Pressione lunga su un elemento scaricato: chiede se eliminarlo. */
    private fun askDelete(item: Item) {
        val name = item.title
        Panel.confirm(this, "Eliminare il download?", "«$name» verrà tolto dalla TV.", "Elimina", "Tieni") {
            when (item) {
                is Item.Vid -> Offline.delete(this, item.lank)
                is Item.Doc -> Offline.deleteDoc(this, item.doc.id)
                else -> {}
            }
            showOffline()
        }
    }

    private fun show(cat: JwApi.Category?) {
        loading.visibility = View.GONE
        val hasOffline = Offline.list(this).isNotEmpty() || Offline.listDocs(this).isNotEmpty()
        if (cat == null) {
            if (key == ROOT && hasOffline) {
                // Senza rete si possono comunque guardare i video scaricati
                items = listOf(Item.Cat(OFFLINE, "Scaricati", null))
                message.text = "Senza rete: restano i video scaricati."
                message.visibility = View.VISIBLE
                rv.adapter?.notifyDataSetChanged()
                rv.post { rv.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
            } else {
                message.text = "Non riesco a caricare l'elenco.\nControlla la rete e riprova (Indietro per tornare al sito)."
                message.visibility = View.VISIBLE
            }
            return
        }
        if (key != ROOT) titleView.text = cat.name
        val list = ArrayList<Item>()
        if (key == ROOT) {
            if (hasOffline) list.add(Item.Cat(OFFLINE, "Scaricati", null))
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
            is Item.Doc -> Viewer.open(this, item.doc)
            is Item.Cat -> startActivity(Intent(this, LibraryActivity::class.java).putExtra(EXTRA_KEY, item.key))
            // Parte subito il video; premendo Indietro si vede la pagina del video con i correlati
            is Item.Vid -> startActivity(
                Intent(this, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_KEY, item.lank)
                    .putExtra(PlayerActivity.EXTRA_FROM_PAGE, false)
            )
        }
    }

    // ------------------------------------------------------------------ elenco

    private inner class Holder(val card: Card) : RecyclerView.ViewHolder(card.root)

    private inner class Adapter : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(Card(this@LibraryActivity, d, cellW))

        override fun onBindViewHolder(h: Holder, position: Int) {
            val item = items[position]
            h.card.title.text = item.title
            h.card.sub.text = when (item) {
                is Item.Cat -> if (item.key == OFFLINE) "Senza rete" else "Categoria"
                is Item.Vid -> {
                    val dur = if (item.seconds > 0) Card.duration(item.seconds) else "Video"
                    if (Offline.has(this@LibraryActivity, item.lank)) "Scaricato  ·  $dur" else dur
                }
                is Item.Doc -> {
                    val kb = item.doc.file.length() / 1024
                    item.doc.ext.uppercase() + "  ·  " + (if (kb >= 1024) "%.1f MB".format(kb / 1024f) else "$kb KB")
                }
            }
            if (item is Item.Doc) {
                // I file non hanno miniatura: un riquadro con il tipo
                h.card.img.setImageDrawable(null)
                h.card.img.tag = null
            } else {
                ImageLoader.load(item.image, h.card.img, cellW)
            }
            h.card.root.setOnClickListener { open(item) }
            // Nell'elenco degli scaricati la pressione lunga chiede se eliminare
            if (key == OFFLINE) {
                h.card.root.isLongClickable = true
                h.card.root.setOnLongClickListener { askDelete(item); true }
            } else {
                h.card.root.isLongClickable = false
                h.card.root.setOnLongClickListener(null)
            }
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
