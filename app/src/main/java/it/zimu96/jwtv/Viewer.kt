package it.zimu96.jwtv

import android.app.Activity
import android.content.Intent
import android.widget.Toast

/** Apre un file scaricato con il lettore giusto: audio e video nel lettore, PDF e EPUB nei visualizzatori dell'app. */
object Viewer {
    fun open(act: Activity, doc: Offline.Doc) {
        val path = doc.file.absolutePath
        when (doc.ext) {
            "mp3", "m4a", "mp4", "m4v" -> act.startActivity(
                Intent(act, PlayerActivity::class.java)
                    .putExtra(PlayerActivity.EXTRA_FILE, path)
                    .putExtra(PlayerActivity.EXTRA_TITLE, doc.title)
            )
            "pdf" -> act.startActivity(
                Intent(act, DocActivity::class.java)
                    .putExtra(DocActivity.EXTRA_PATH, path)
                    .putExtra(DocActivity.EXTRA_TITLE, doc.title)
            )
            "epub" -> act.startActivity(
                Intent(act, EpubActivity::class.java)
                    .putExtra(EpubActivity.EXTRA_PATH, path)
                    .putExtra(EpubActivity.EXTRA_TITLE, doc.title)
            )
            else -> Toast.makeText(act, "Salvato nell'app: sulla TV questo formato (${doc.ext}) non si può aprire", Toast.LENGTH_LONG).show()
        }
    }
}
