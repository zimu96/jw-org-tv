package it.zimu96.jwtv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tempi di avvio dei video (dal clic al primo fotogramma), salvati sul telefono e letti dal menu. Nessun avviso a schermo. */
object Tempi {
    private fun sp(c: Context) = c.getSharedPreferences("jwtv_tempi", Context.MODE_PRIVATE)

    @Synchronized
    fun registra(c: Context, key: String, info: Long, frame: Long) {
        try {
            val vecchi = JSONArray(sp(c).getString("l", "[]"))
            val nuovo = JSONArray().put(JSONObject().put("k", key).put("i", info).put("f", frame).put("t", System.currentTimeMillis()))
            for (j in 0 until minOf(vecchi.length(), 11)) nuovo.put(vecchi.get(j))
            sp(c).edit().putString("l", nuovo.toString()).apply()
        } catch (e: Exception) { /* non importante */ }
    }

    fun righe(c: Context): String {
        return try {
            val a = JSONArray(sp(c).getString("l", "[]"))
            if (a.length() == 0) return "Ancora nessun video avviato. Guarda un video, poi torna qui."
            val f = SimpleDateFormat("dd/MM HH:mm", Locale.ITALY)
            val sb = StringBuilder("Ultimi video (dal clic al primo fotogramma):\n")
            for (j in 0 until a.length()) {
                val o = a.getJSONObject(j)
                val info = o.getLong("i"); val frame = o.getLong("f")
                sb.append(f.format(Date(o.getLong("t")))).append("  ")
                sb.append(if (info > 0) "dati ${info / 1000.0} s  ·  " else "dati già pronti  ·  ")
                sb.append("primo fotogramma ${frame / 1000.0} s\n")
            }
            sb.toString()
        } catch (e: Exception) { "Non riesco a leggere i tempi." }
    }
}
