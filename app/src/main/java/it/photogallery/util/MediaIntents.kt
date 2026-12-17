package it.photogallery.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import it.photogallery.model.MediaItem
import java.io.File

object MediaIntents {

    /** Uri condivisibile con altre app (i file:// vanno passati tramite FileProvider). */
    fun shareableUri(context: Context, item: MediaItem): Uri {
        if (item.uri.scheme == "content") return item.uri
        val path = item.path ?: return item.uri
        return try {
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))
        } catch (t: Throwable) {
            item.uri
        }
    }

    fun share(context: Context, items: List<MediaItem>) {
        if (items.isEmpty()) return
        val uris = ArrayList<Uri>(items.map { shareableUri(context, it) })
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = items.first().mime
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = if (items.all { it.isVideo }) "video/*" else "image/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, "Condividi"))
    }

    fun openWith(context: Context, item: MediaItem) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(shareableUri(context, item), item.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Apri con"))
    }

    fun setAs(context: Context, item: MediaItem) {
        val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
            setDataAndType(shareableUri(context, item), item.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra("mimeType", item.mime)
        }
        context.startActivity(Intent.createChooser(intent, "Imposta come"))
    }

    fun editWith(context: Context, item: MediaItem) {
        val intent = Intent(Intent.ACTION_EDIT).apply {
            setDataAndType(shareableUri(context, item), item.mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Modifica con"))
    }
}
