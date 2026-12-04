package it.zimu96.jwtv

import android.app.Application
import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Se l'app si chiude per un errore, lo scrive in un file; alla prossima apertura [MainActivity] lo mostra,
 * così si capisce cosa è successo anche senza collegare la TV a un computer.
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        JwApi.init(this)
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                File(filesDir, CRASH_FILE).writeText("Thread: ${t.name}\n$sw")
            } catch (x: Exception) {
                // non importante
            }
            old?.uncaughtException(t, e)
        }
    }

    companion object {
        const val CRASH_FILE = "ultimo-errore.txt"

        /** Il testo dell'ultimo errore (e lo cancella), o null se non c'è. */
        fun takeCrash(ctx: Context): String? {
            val f = File(ctx.filesDir, CRASH_FILE)
            if (!f.exists()) return null
            return try {
                f.readText().also { f.delete() }
            } catch (e: Exception) {
                null
            }
        }
    }
}
