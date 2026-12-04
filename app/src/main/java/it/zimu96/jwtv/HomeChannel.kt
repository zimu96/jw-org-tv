package it.zimu96.jwtv

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.tvprovider.media.tv.PreviewChannel
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import android.content.BroadcastReceiver

/**
 * Collegamento con la schermata iniziale di Android TV / Google TV.
 *
 * - **«Ultime novità»**: una fila di schede con i video più recenti di jw.org (la categoria «Ultimi video»).
 *   Toccando una scheda, il video parte subito nel lettore dell'app (indirizzo `jwtv://video/<chiave>`).
 * - **«Continua a guardare»**: un video interrotto a metà compare nella fila «Continua a guardare» della home.
 *
 * Android TV mostra volentieri le file di un'app; la Google TV più recente decide da sola cosa far vedere ed è meno
 * generosa con le app installate a mano: per questo si pubblicano tutte e due le cose. Ogni chiamata è protetta:
 * se la TV non supporta qualcosa, l'app prosegue senza errori.
 */
object HomeChannel {
    private const val PREFS = "home"
    private const val SIX_HOURS = 6L * 60 * 60 * 1000

    /** L'indirizzo che apre un video dalla schermata iniziale. */
    fun linkFor(key: String): Uri = Uri.parse("jwtv://video/$key")

    /** Pubblica (o aggiorna) la fila «Ultime novità». Al massimo una volta ogni 6 ore, in sottofondo. */
    fun publishLatest(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!force && System.currentTimeMillis() - p.getLong("last", 0L) < SIX_HOURS) return
        Thread {
            try {
                publish(app)
            } catch (t: Throwable) {
                // la TV non supporta i canali, o non si può scrivere: nessun problema
            }
        }.start()
    }

    private fun publish(ctx: Context) {
        val cat = JwApi.categorySync("LatestVideos") ?: return
        val items = cat.media.take(10)
        if (items.isEmpty()) return
        val helper = PreviewChannelHelper(ctx)
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        var id = p.getLong("channel", -1L)
        if (id == -1L) {
            val logo = BitmapFactory.decodeResource(ctx.resources, R.drawable.banner)
            val channel = PreviewChannel.Builder()
                .setDisplayName("JW.ORG: ultime novità")
                .setDescription("I video più recenti di jw.org")
                .setAppLinkIntentUri(Uri.parse("jwtv://video/library"))
                .setLogo(logo)
                .build()
            // Il primo canale di un'app è «predefinito»: compare senza chiedere conferma
            id = helper.publishDefaultChannel(channel)
            p.edit().putLong("channel", id).apply()
        }
        // Via le schede vecchie, dentro quelle nuove
        ctx.contentResolver.delete(TvContractCompat.buildPreviewProgramsUriForChannel(id), null, null)
        for (m in items) {
            val b = PreviewProgram.Builder()
                .setChannelId(id)
                .setType(TvContractCompat.PreviewPrograms.TYPE_CLIP)
                .setTitle(m.title)
                .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9)
                .setIntentUri(linkFor(m.lank))
            if (m.seconds > 0) b.setDurationMillis(m.seconds * 1000)
            m.image?.let { b.setPosterArtUri(Uri.parse(it)) }
            helper.publishPreviewProgram(b.build())
        }
        p.edit().putLong("last", System.currentTimeMillis()).apply()
    }

    /** Mette (o aggiorna) il video interrotto a metà nella fila «Continua a guardare». */
    fun updateWatchNext(ctx: Context, key: String, title: String, image: String?, posMs: Long, durMs: Long) {
        try {
            removeWatchNext(ctx, key)
            val b = WatchNextProgram.Builder()
                .setType(TvContractCompat.WatchNextPrograms.TYPE_CLIP)
                .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                .setLastEngagementTimeUtcMillis(System.currentTimeMillis())
                .setTitle(title)
                .setInternalProviderId(key)
                .setPosterArtAspectRatio(TvContractCompat.WatchNextPrograms.ASPECT_RATIO_16_9)
                .setIntentUri(linkFor(key))
                .setLastPlaybackPositionMillis(posMs.toInt())
                .setDurationMillis(durMs.toInt())
            image?.let { b.setPosterArtUri(Uri.parse(it)) }
            PreviewChannelHelper(ctx.applicationContext).publishWatchNextProgram(b.build())
        } catch (t: Throwable) {
            // la TV non supporta «Continua a guardare»: nessun problema
        }
    }

    /** Toglie un video da «Continua a guardare» (finito, o non più interrotto a metà). */
    fun removeWatchNext(ctx: Context, key: String) {
        try {
            val cr = ctx.applicationContext.contentResolver
            cr.query(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                arrayOf(TvContractCompat.WatchNextPrograms._ID, TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == key) cr.delete(TvContractCompat.buildWatchNextProgramUri(c.getLong(0)), null, null)
                }
            }
        } catch (t: Throwable) {
            // non importante
        }
    }
}

/** Riceve dal sistema la richiesta «prepara le schede per la schermata iniziale» (dopo l'installazione o un riavvio). */
class HomeInitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        HomeChannel.publishLatest(context, force = true)
    }
}
