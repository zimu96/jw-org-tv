package it.zimu96.jwtv

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Aggiornamento dell'app dalle Releases di GitHub.
 *
 * A ogni apertura l'app guarda se nelle Releases c'è una versione più nuova; se c'è chiede «Vuoi aggiornare?».
 * Con «Sì» scarica l'APK, lo passa all'installazione di Android (conferma di sistema) e l'app si riapre aggiornata.
 * L'indirizzo (REPO) è fisso: «ultima release» è sempre lo stesso link, anche quando escono versioni nuove.
 * L'APK è firmato con la chiave del progetto: Android lo installa sopra quello vecchio solo se la firma è la stessa.
 */
object Updater {
    const val REPO = "zimu96/jw-org-tv"
    private const val API_LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val PREFS = "update"
    private const val MIN_GAP = 10L * 60 * 1000

    private class Info(val version: String, val url: String, val size: Long, val novita: String = "")

    private val ui = Handler(Looper.getMainLooper())

    /** Versione che l'utente ha già accettato di installare, in attesa del permesso di Android («app sconosciute»). */
    @Volatile private var pending: Info? = null

    /**
     * Si chiama quando l'app torna davanti (dopo le impostazioni): se l'utente ha dato il permesso, l'aggiornamento
     * che aveva già accettato parte subito, senza richiederlo. Senza permesso, al prossimo avvio si richiede.
     */
    fun resume(act: Activity) {
        val info = pending ?: return
        pending = null
        if (act.packageManager.canRequestPackageInstalls()) {
            download(act, info)
        } else {
            act.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("last", 0L).apply()
        }
    }

    /** "v1.0.21" o "1.0.21" -> [1, 0, 21]. */
    private fun parts(v: String) = v.trim().removePrefix("v").split('.').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    private fun isNewer(remote: String, local: String): Boolean {
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun installedVersion(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0" } catch (e: Exception) { "0" }

    private fun find(ctx: Context): Info? {
        val c = URL(API_LATEST).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10000
            c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "JW-ORG-TV-app")
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val tag = json.optString("tag_name")
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", true) && isNewer(tag, installedVersion(ctx))) {
                    // Le novità sono nel testo della release, dopo la riga «## Novità» (scritta dalla compilazione)
                    val corpo = json.optString("body", "")
                    val novita = corpo.substringAfter("## Novità", "").trim().ifBlank { "" }
                    return Info(tag.removePrefix("v"), a.getString("browser_download_url"), a.optLong("size"), novita)
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    /** L'APK scaricato sta nella cache privata: a ogni apertura si cancella, perché ormai è installato o non serve. */
    fun cleanup(ctx: Context) {
        try { File(ctx.cacheDir, "update").deleteRecursively() } catch (e: Exception) { /* non importante */ }
    }

    /** Controlla (al massimo ogni 10 minuti) e, se c'è una versione nuova, chiede se aggiornare. In sottofondo. */
    fun check(act: Activity, manual: Boolean = false) {
        val p = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!manual && System.currentTimeMillis() - p.getLong("last", 0L) < MIN_GAP) return
        if (manual) Toast.makeText(act, "Controllo gli aggiornamenti…", Toast.LENGTH_SHORT).show()
        Thread {
            var failed = false
            val info = try { find(act) } catch (e: Exception) { failed = true; null } // senza rete: niente avviso
            if (!failed) p.edit().putLong("last", System.currentTimeMillis()).apply()
            ui.post {
                if (act.isFinishing) return@post
                when {
                    info != null -> ask(act, info)
                    manual && failed -> Toast.makeText(act, "Non riesco a controllare gli aggiornamenti (rete o GitHub non raggiungibili).", Toast.LENGTH_LONG).show()
                    manual -> Toast.makeText(act, "Hai già l'ultima versione (${installedVersion(act)}).", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun ask(act: Activity, info: Info) {
        val mb = if (info.size > 0) " (" + (info.size / (1024 * 1024)) + " MB)" else ""
        Panel.confirm(
            act,
            "Nuova versione ${info.version}",
            "È uscita la versione ${info.version}$mb, tu hai la ${installedVersion(act)}." +
                (if (info.novita.isNotBlank()) "\n\nNovità:\n" + info.novita else "") +
                "\n\nVuoi scaricarla e aggiornare adesso?",
            "Aggiorna", "Più tardi"
        ) {
            if (!act.packageManager.canRequestPackageInstalls()) {
                // La TV deve prima permettere a questa app di installare aggiornamenti
                Panel.confirm(
                    act, "Serve un permesso",
                    "Per aggiornare, la TV deve permettere a JW.ORG TV di installare app. Nella schermata che si apre attiva «Consenti da questa fonte», poi torna indietro.",
                    "Apri impostazioni", "Annulla"
                ) {
                    pending = info
                    // Se la TV chiude l'app mentre si è nelle impostazioni, alla riapertura l'avviso torna subito
                    act.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("last", 0L).apply()
                    try {
                        act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                    } catch (e: Exception) {
                        Toast.makeText(act, "Impostazioni → App → JW.ORG TV → Installa app sconosciute", Toast.LENGTH_LONG).show()
                    }
                }
            } else {
                download(act, info)
            }
        }
    }

    private fun download(act: Activity, info: Info) {
        Toast.makeText(act, "Scarico l'aggiornamento…", Toast.LENGTH_LONG).show()
        Thread {
            try {
                val dir = File(act.cacheDir, "update").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "JW-ORG-TV-${info.version}.apk")
                var url = URL(info.url)
                var hops = 0
                while (true) {
                    val c = url.openConnection() as HttpURLConnection
                    c.instanceFollowRedirects = false
                    c.connectTimeout = 15000
                    c.readTimeout = 30000
                    c.setRequestProperty("User-Agent", "JW-ORG-TV-app")
                    val code = c.responseCode
                    if (code in 300..399 && hops < 6) {
                        val loc = c.getHeaderField("Location") ?: throw IOException("HTTP $code")
                        c.disconnect()
                        url = URL(url, loc)
                        hops++
                        continue
                    }
                    if (code != 200) throw IOException("HTTP $code")
                    c.inputStream.use { i -> out.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
                    c.disconnect()
                    break
                }
                install(act, out)
                ui.post { Toast.makeText(act, "Scaricato. Conferma l'installazione.", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) {
                ui.post { Toast.makeText(act, "Non riesco a scaricare l'aggiornamento. Riprova più tardi.", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    /** Passa l'APK all'installazione di Android: compare la conferma di sistema. */
    private fun install(ctx: Context, apk: File) {
        val installer = ctx.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
        installer.openSession(id).use { s ->
            apk.inputStream().use { i ->
                s.openWrite("JW-ORG-TV.apk", 0, apk.length()).use { o ->
                    i.copyTo(o)
                    s.fsync(o)
                }
            }
            val intent = Intent(ctx, UpdateReceiver::class.java).setPackage(ctx.packageName)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }
}

/** Riceve l'esito dell'installazione: se serve la conferma dell'utente la mostra, se fallisce lo dice. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { context.startActivity(it) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // l'app si riavvia con la versione nuova
            else -> Toast.makeText(context, "Aggiornamento non riuscito. " + (intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""), Toast.LENGTH_LONG).show()
        }
    }
}
