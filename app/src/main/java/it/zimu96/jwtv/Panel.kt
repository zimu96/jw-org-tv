package it.zimu96.jwtv

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Finestra di conferma in stile dell'app (pannello scuro con angoli tondi e focus blu), al posto della finestra di
 * sistema. Si naviga con il D-pad; Indietro la chiude. Il tasto «no» è quello selezionato all'apertura, così un
 * Indietro o un centro di troppo non fanno l'azione.
 */
object Panel {
    fun confirm(act: Activity, title: String, message: String, yes: String, no: String, onYes: () -> Unit): Dialog {
        val d = act.resources.displayMetrics.density
        val dlg = Dialog(act)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setDimAmount(0.55f)

        fun button(text: String, action: () -> Unit) = TextView(act).apply {
            this.text = text
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding((30 * d).toInt(), (14 * d).toInt(), (30 * d).toInt(), (14 * d).toInt())
            isFocusable = true
            isClickable = true
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply {
                    setColor(act.getColor(R.color.barra_blu))
                    cornerRadius = 12 * d
                })
                addState(intArrayOf(), GradientDrawable().apply {
                    setColor(0x33FFFFFF)
                    cornerRadius = 12 * d
                })
            }
            setOnClickListener { action() }
        }

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((32 * d).toInt(), (26 * d).toInt(), (32 * d).toInt(), (24 * d).toInt())
            background = GradientDrawable().apply {
                setColor(0xFF1E232B.toInt())
                cornerRadius = 18 * d
                setStroke((2 * d).toInt(), 0xFF3A4350.toInt())
            }
        }
        box.addView(TextView(act).apply {
            text = title
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        val testo = TextView(act).apply {
            text = message
            textSize = 19f
            setTextColor(0xFFD5DAE2.toInt())
            setPadding(0, (10 * d).toInt(), 0, (22 * d).toInt())
            maxWidth = (520 * d).toInt()
        }
        if (message.length > 260) {
            // Testo lungo (per esempio le novità di una versione): scorre, con i tasti sempre visibili
            box.addView(android.widget.ScrollView(act).apply { isFocusable = true; addView(testo) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (act.resources.displayMetrics.heightPixels * 0.42f).toInt()))
        } else {
            box.addView(testo)
        }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        val bNo = button(no) { dlg.dismiss() }
        val bYes = button(yes) { dlg.dismiss(); onYes() }
        row.addView(bNo, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (14 * d).toInt() })
        row.addView(bYes)
        box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dlg.setContentView(box)
        dlg.setOnShowListener { bNo.requestFocus() }
        dlg.show()
        return dlg
    }
}
