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
        // Risveglio del dispositivo (schermo acceso o fine del salvaschermo): la fila si aggiorna subito, se l'ultimo
        // aggiornamento ha più di 10 minuti. Ascolta finché Android tiene viva l'app (all'accensione e a ogni controllo
        // periodico l'app riparte da sola); senza notifiche né servizi sempre accesi.
        try {
            val f = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_SCREEN_ON)
                addAction(android.content.Intent.ACTION_DREAMING_STOPPED)
            }
            androidx.core.content.ContextCompat.registerReceiver(this, object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: android.content.Intent) {
                    HomeChannel.publishLatest(context, gap = 10L * 60 * 1000)
                }
            }, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            // non importante
        }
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
