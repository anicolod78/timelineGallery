package it.photogallery.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.Settings
import java.io.File

object StorageUtils {

    const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /** Cartelle tipiche che le gallerie di sistema (Samsung in primis) non mostrano. */
    val SUGGESTED_RELATIVE_PATHS = listOf(
        "DCIM" to "Fotocamera (DCIM)",
        "Pictures" to "Immagini",
        "Movies" to "Video",
        "Download" to "Download",
        "Android/media/com.whatsapp/WhatsApp/Media" to "WhatsApp (Android 11+)",
        "WhatsApp/Media" to "WhatsApp (installazioni vecchie)",
        "Android/media/com.whatsapp.w4b/WhatsApp Business/Media" to "WhatsApp Business",
        "Android/media/org.telegram.messenger/Telegram" to "Telegram",
        "Telegram" to "Telegram (vecchio percorso)",
        "Pictures/Screenshots" to "Screenshot",
        "DCIM/Screenshots" to "Screenshot (DCIM)"
    )

    fun primaryStorage(): File = Environment.getExternalStorageDirectory()

    /** Volumi montati, incluse le microSD, con un'etichetta leggibile. */
    fun volumes(context: Context): List<Pair<String, File>> {
        // indicizzati per percorso: lo stesso volume non deve comparire due volte
        // con due etichette diverse (memoria interna vs nome del volume primario)
        val byPath = LinkedHashMap<String, Pair<String, File>>()
        val primary = primaryStorage()
        byPath[primary.absolutePath] = "Memoria interna" to primary
        try {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as StorageManager
            for (v in sm.storageVolumes) {
                val dir = volumeDirectory(v) ?: continue
                val label = v.getDescription(context) ?: dir.name
                byPath.putIfAbsent(dir.absolutePath, label to dir)
            }
        } catch (e: Throwable) { }
        return byPath.values.toList()
    }

    private fun volumeDirectory(volume: Any): File? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                (volume as android.os.storage.StorageVolume).directory
            } else {
                val m = volume.javaClass.getMethod("getPathFile")
                m.invoke(volume) as? File
            }
        } catch (e: Throwable) {
            null
        }
    }

    /** Converte un document id dell'ExternalStorageProvider in un percorso reale, se possibile. */
    fun docIdToPath(context: Context, docId: String?): String? {
        if (docId.isNullOrEmpty()) return null
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val (volumeId, rel) = parts
        val base: File? = if (volumeId.equals("primary", ignoreCase = true)) {
            primaryStorage()
        } else {
            val candidate = File("/storage/$volumeId")
            if (candidate.exists()) candidate else null
        }
        return base?.let { if (rel.isEmpty()) it.absolutePath else File(it, rel).absolutePath }
    }

    /** Uri "iniziale" da passare al selettore di cartelle, per aprirlo già nel punto giusto. */
    fun initialUriFor(relativePath: String): Uri? = try {
        DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:$relativePath")
    } catch (e: Throwable) {
        null
    }

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

    fun allFilesAccessIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(Uri.parse("package:" + context.packageName))
        } else null

    /** Percorsi suggeriti realmente esistenti sul dispositivo. */
    fun existingSuggestions(context: Context): List<Triple<String, String, File>> {
        val seen = LinkedHashMap<String, Triple<String, String, File>>()
        val vols = volumes(context)
        for ((rel, label) in SUGGESTED_RELATIVE_PATHS) {
            for ((volLabel, dir) in vols) {
                val f = File(dir, rel)
                if (!f.isDirectory) continue
                val fullLabel = if (volLabel == "Memoria interna") label else "$label - $volLabel"
                seen.putIfAbsent(f.absolutePath, Triple(fullLabel, rel, f))
            }
        }
        return seen.values.toList()
    }

    fun humanSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.1f MB", mb)
        return String.format(java.util.Locale.getDefault(), "%.2f GB", mb / 1024.0)
    }

    private val IMAGE_EXT = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif",
        "dng", "tif", "tiff", "jfif", "jpe"
    )
    private val VIDEO_EXT = setOf(
        "mp4", "3gp", "3gpp", "mkv", "webm", "mov", "avi", "m4v", "ts", "mts", "mpg", "mpeg", "wmv", "flv"
    )

    fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun isImageExt(ext: String) = ext in IMAGE_EXT
    fun isVideoExt(ext: String) = ext in VIDEO_EXT
    fun isMediaName(name: String): Boolean {
        val e = extensionOf(name)
        return isImageExt(e) || isVideoExt(e)
    }

    fun mimeFor(name: String, fallback: String?): String {
        val ext = extensionOf(name)
        return when {
            isImageExt(ext) -> when (ext) {
                "jpg", "jpeg", "jpe", "jfif" -> "image/jpeg"
                "png" -> "image/png"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                "heic" -> "image/heic"
                "heif" -> "image/heif"
                "avif" -> "image/avif"
                "dng" -> "image/x-adobe-dng"
                "bmp" -> "image/bmp"
                "tif", "tiff" -> "image/tiff"
                else -> "image/*"
            }
            isVideoExt(ext) -> when (ext) {
                "mp4", "m4v" -> "video/mp4"
                "3gp", "3gpp" -> "video/3gpp"
                "mkv" -> "video/x-matroska"
                "webm" -> "video/webm"
                "mov" -> "video/quicktime"
                "avi" -> "video/x-msvideo"
                else -> "video/*"
            }
            else -> fallback ?: "application/octet-stream"
        }
    }
}
