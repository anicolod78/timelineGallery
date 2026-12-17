package it.photogallery.model

import android.net.Uri

enum class MediaType { IMAGE, VIDEO }

/** Da dove arriva la data attribuita al file: serve per spiegare all'utente l'ordinamento. */
enum class DateSource { FILENAME, EXIF, METADATA, MODIFIED }

enum class RootKind { SAF, FILE }

/** Una cartella scelta dall'utente da scansionare. */
data class StorageRoot(
    val id: Long = 0,
    val label: String,
    val kind: RootKind,
    /** tree uri (SAF) oppure path assoluto (FILE) */
    val uri: String,
    val enabled: Boolean = true,
    val includeHidden: Boolean = true
)

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val mime: String,
    val size: Long,
    val modified: Long,
    /** epoch millis della data "vera" dello scatto */
    val dateTaken: Long,
    val dateSource: DateSource,
    val type: MediaType,
    /** chiave della cartella contenitore (docId SAF oppure path) */
    val bucketKey: String,
    val bucketName: String,
    val rootId: Long,
    val path: String?,
    val docId: String?,
    val parentDocId: String?,
    val treeUri: String?,
    /** true se la cartella contiene .nomedia (invisibile alle gallerie di sistema) */
    val hidden: Boolean
) {
    val isVideo: Boolean get() = type == MediaType.VIDEO
}

/** Cartella aggregata, calcolata dall'indice. */
data class Bucket(
    val key: String,
    val name: String,
    val path: String,
    val count: Int,
    val hidden: Boolean,
    val rootId: Long,
    val cover: MediaItem?,
    val newest: Long
)

enum class GroupMode { DAY, MONTH, YEAR }

sealed interface TimelineRow {
    data class Header(
        val key: String,
        val title: String,
        val subtitle: String,
        val year: Int,
        val month: Int,
        val itemCount: Int,
        val itemIndexes: IntRange
    ) : TimelineRow

    data class Cell(val item: MediaItem, val index: Int) : TimelineRow
}

data class Timeline(
    val rows: List<TimelineRow> = emptyList(),
    val items: List<MediaItem> = emptyList(),
    /** indice riga -> etichetta per lo scrubber laterale */
    val scrubLabels: List<Pair<Int, String>> = emptyList()
)

data class ScanProgress(
    val running: Boolean = false,
    val rootLabel: String = "",
    val foldersSeen: Int = 0,
    val filesFound: Int = 0,
    val filesAnalyzed: Int = 0
)

data class MediaFilter(
    val rootId: Long? = null,
    val bucketKey: String? = null,
    val type: MediaType? = null,
    val onlyHidden: Boolean = false,
    val query: String = ""
)

/** Un file nel cestino: dove si trova ora e da dove proviene. */
data class TrashEntry(
    val id: Long,
    /** il file nella sua posizione attuale, dentro alla cartella cestino */
    val item: MediaItem,
    val originUri: String,
    /** cartella di provenienza, in forma leggibile */
    val originFolder: String,
    val originParentDocId: String?,
    val originTreeUri: String?,
    val originParentPath: String?,
    val deletedAt: Long
)
