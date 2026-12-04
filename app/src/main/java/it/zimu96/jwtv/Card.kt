package it.zimu96.jwtv

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * La scheda di un video o di una categoria (miniatura, titolo, riga di dettaglio), con il bordo blu quando ha il focus.
 * La usano gli elenchi ([LibraryActivity]) e la pagina del video ([VideoPageActivity]) per i video correlati.
 */
class Card(ctx: Context, d: Float, cellW: Int) {
    val img: ImageView
    val title: TextView
    val sub: TextView
    val root: LinearLayout

    init {
        // Larghezza dell'immagine = cella meno i margini e il riempimento; altezza 16:9
        val imgH = (cellW - (26 * d).toInt()) * 9 / 16
        root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isClickable = true
            setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (10 * d).toInt())
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(0xFF1B2A44.toInt())
                    setStroke((4 * d).toInt(), ctx.getColor(R.color.barra_blu))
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
        img = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF2A3342.toInt())
        }
        root.addView(img, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, imgH))
        title = TextView(ctx).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding((4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt(), 0)
        }
        root.addView(title)
        sub = TextView(ctx).apply {
            textSize = 14f
            setTextColor(0xFF9FB9E4.toInt())
            setPadding((4 * d).toInt(), (2 * d).toInt(), (4 * d).toInt(), 0)
        }
        root.addView(sub)
    }

    companion object {
        /** Durata in secondi come «m:ss» o «h:mm:ss». */
        fun duration(s: Int): String =
            if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
