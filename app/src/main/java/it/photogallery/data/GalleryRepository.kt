package it.photogallery.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import it.photogallery.data.scan.MediaScanner
import it.photogallery.data.whatsapp.WhatsAppImporter
import it.photogallery.model.Bucket
import it.photogallery.model.GroupMode
import it.photogallery.model.MediaFilter
import it.photogallery.model.MediaItem
import it.photogallery.model.RootKind
import it.photogallery.model.ScanProgress
import it.photogallery.model.StorageRoot
import it.photogallery.model.Timeline
import it.photogallery.model.TimelineRow
import it.photogallery.model.TrashEntry
import it.photogallery.util.StorageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class GalleryRepository(private val context: Context) {

    val db = GalleryDb.get(context)
    val prefs = Prefs.get(context)
    val fileOps = FileOps(context, db)
    private val scanner = MediaScanner(context, db, prefs)
    val importer = WhatsAppImporter(context, db, fileOps)

    // ------------------------------------------------------------- sorgenti

    fun roots(): List<StorageRoot> = db.roots()

    /** Registra una cartella scelta con il selettore di sistema (SAF). */
    fun addSafRoot(treeUri: Uri): StorageRoot? {
        return try {
            context.contentResolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val label = labelForDocId(docId)
            val root = StorageRoot(label = label, kind = RootKind.SAF, uri = treeUri.toString())
            val id = db.addRoot(root)
            root.copy(id = id)
        } catch (t: Throwable) {
            null
        }
    }

    /** Registra una cartella per percorso diretto (Android 8-10 o accesso a tutti i file). */
    fun addFileRoot(path: String, label: String? = null): StorageRoot? {
        val f = File(path)
        if (!f.isDirectory) return null
        val root = StorageRoot(
            label = label ?: f.name,
            kind = RootKind.FILE,
            uri = f.absolutePath
        )
        val id = db.addRoot(root)
        return root.copy(id = id)
    }

    fun removeRoot(rootId: Long) = db.removeRoot(rootId)
    fun setRootEnabled(rootId: Long, enabled: Boolean) = db.setRootEnabled(rootId, enabled)

    private fun labelForDocId(docId: String): String {
        val rel = docId.substringAfter(':', docId)
        val vol = docId.substringBefore(':', "")
        val name = rel.substringAfterLast('/').ifBlank { if (vol == "primary") "Memoria interna" else vol }
        return if (rel.isBlank()) name else "$name  ($rel)"
    }

    // ------------------------------------------------------------ scansione

    suspend fun scan(onProgress: suspend (ScanProgress) -> Unit) {
        val roots = db.roots()
        scanner.scanAll(roots, onProgress)
    }

    suspend fun load(filter: MediaFilter): List<MediaItem> = withContext(Dispatchers.IO) {
        val all = db.loadAll(filter)
        if (prefs.showHidden) all else all.filterNot { it.hidden }
    }

    /**
     * Tutto l'indice, comprese le cartelle nascoste al sistema. L'importazione da
     * WhatsApp ne ha bisogno: quelle cartelle sono nascoste quasi sempre.
     */
    suspend fun allIncludingHidden(): List<MediaItem> = withContext(Dispatchers.IO) {
        db.loadAll(MediaFilter())
    }

    suspend fun buckets(): List<Bucket> = withContext(Dispatchers.IO) {
        db.bucketsAggregated(prefs.showHidden)
    }

    // ------------------------------------------------------------- timeline

    suspend fun buildTimeline(items: List<MediaItem>, mode: GroupMode): Timeline =
        withContext(Dispatchers.Default) {
            if (items.isEmpty()) return@withContext Timeline()
            val rows = ArrayList<TimelineRow>(items.size + items.size / 20)
            val scrub = ArrayList<Pair<Int, String>>()
            val cal = Calendar.getInstance()

            var currentKey = ""
            var headerIndex = -1
            var countInSection = 0
            var sectionStart = 0

            fun closeSection(endExclusive: Int) {
                if (headerIndex >= 0) {
                    val h = rows[headerIndex] as TimelineRow.Header
                    rows[headerIndex] = h.copy(
                        itemCount = countInSection,
                        itemIndexes = sectionStart until endExclusive
                    )
                }
            }

            items.forEachIndexed { index, item ->
                cal.timeInMillis = item.dateTaken
                val y = cal.get(Calendar.YEAR)
                val m = cal.get(Calendar.MONTH) + 1
                val d = cal.get(Calendar.DAY_OF_MONTH)
                val key = when (mode) {
                    GroupMode.DAY -> "%04d-%02d-%02d".format(y, m, d)
                    GroupMode.MONTH -> "%04d-%02d".format(y, m)
                    GroupMode.YEAR -> "%04d".format(y)
                }
                if (key != currentKey) {
                    closeSection(index)
                    currentKey = key
                    countInSection = 0
                    sectionStart = index
                    val title = when (mode) {
                        GroupMode.DAY -> dayFormat.format(Date(item.dateTaken))
                        GroupMode.MONTH -> monthFormat.format(Date(item.dateTaken)).replaceFirstChar { it.uppercase() }
                        GroupMode.YEAR -> y.toString()
                    }
                    rows += TimelineRow.Header(key, title, "", y, m, 0, IntRange.EMPTY)
                    headerIndex = rows.size - 1
                    scrub += (rows.size - 1) to shortFormat.format(Date(item.dateTaken))
                }
                countInSection++
                rows += TimelineRow.Cell(item, index)
            }
            closeSection(items.size)
            Timeline(rows = rows, items = items, scrubLabels = scrub)
        }

    // -------------------------------------------------------------- cestino

    suspend fun trash(): List<TrashEntry> = withContext(Dispatchers.IO) {
        runCatching { db.trashEntries() }.getOrDefault(emptyList())
    }

    suspend fun trashSize(): Long = withContext(Dispatchers.IO) { db.trashSize() }

    suspend fun moveToTrash(items: List<MediaItem>): OpResult =
        fileOps.moveToTrash(items, db.roots())

    suspend fun restoreFromTrash(entries: List<TrashEntry>): OpResult =
        fileOps.restoreFromTrash(entries)

    suspend fun deleteFromTrash(entries: List<TrashEntry>): OpResult =
        fileOps.deleteFromTrash(entries)

    /** Svuota da solo il cestino dopo il numero di giorni impostato. */
    suspend fun purgeOldTrash(): Int {
        val days = prefs.trashRetentionDays
        if (days <= 0) return 0
        val cutoff = System.currentTimeMillis() - days * 24L * 3600 * 1000
        val old = trash().filter { it.deletedAt < cutoff }
        if (old.isEmpty()) return 0
        return fileOps.deleteFromTrash(old).done
    }

    // --------------------------------------------------------- destinazioni

    /** Destinazioni proposte: le radici scrivibili e le cartelle gia note dall'indice. */
    fun destinationsFor(roots: List<StorageRoot>, buckets: List<Bucket>, items: List<MediaItem>): List<Destination> {
        val out = LinkedHashMap<String, Destination>()
        for (r in roots) {
            when (r.kind) {
                RootKind.SAF -> {
                    val uri = Uri.parse(r.uri)
                    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: continue
                    out[r.uri + docId] = Destination.Saf(r.uri, docId, r.label)
                }
                RootKind.FILE -> out[r.uri] = Destination.Dir(r.uri, r.label)
            }
        }
        val byBucket = items.groupBy { it.bucketKey }
        for (b in buckets) {
            val sample = byBucket[b.key]?.firstOrNull() ?: continue
            val dest = if (sample.treeUri != null && sample.parentDocId != null) {
                Destination.Saf(sample.treeUri, sample.parentDocId, b.path)
            } else {
                Destination.Dir(sample.path?.let { File(it).parent } ?: continue, b.path)
            }
            out.putIfAbsent(b.key, dest)
        }
        return out.values.toList()
    }

    fun humanSize(bytes: Long) = StorageUtils.humanSize(bytes)

    companion object {
        // ricreati a ogni timeline: cosi seguono la lingua impostata al momento
        private val monthFormat: SimpleDateFormat get() = SimpleDateFormat("MMMM yyyy", Locale.getDefault())
        private val dayFormat: SimpleDateFormat get() = SimpleDateFormat("EEEE d MMMM yyyy", Locale.getDefault())
        private val shortFormat: SimpleDateFormat get() = SimpleDateFormat("MMM yy", Locale.getDefault())
    }

    // ------------------------------------------- importazione da WhatsApp

    /** Cartella proposta: DCIM/WhatsApp sulla memoria principale, dove la vedono tutte le gallerie. */
    fun suggestedImportDestination(): Destination? {
        if (!StorageUtils.hasAllFilesAccess()) return null
        val dir = File(StorageUtils.primaryStorage(), "DCIM/WhatsApp")
        return Destination.Dir(dir.absolutePath, "DCIM/WhatsApp")
    }

    /** La destinazione salvata, oppure quella proposta se non ne e' mai stata scelta una. */
    fun importDestination(): Destination? =
        prefs.importDest?.let { parseDestination(it) } ?: suggestedImportDestination()

    fun saveImportDestination(dest: Destination) {
        prefs.importDest = serializeDestination(dest)
    }

    private fun serializeDestination(d: Destination): String = when (d) {
        is Destination.Dir -> "dir:${d.path}|${d.label}"
        is Destination.Saf -> "saf:${d.treeUri}|${d.docId}|${d.label}"
    }

    private fun parseDestination(s: String): Destination? = try {
        when {
            s.startsWith("dir:") -> {
                val parts = s.removePrefix("dir:").split('|')
                Destination.Dir(parts[0], parts.getOrElse(1) { File(parts[0]).name })
            }
            s.startsWith("saf:") -> {
                val parts = s.removePrefix("saf:").split('|')
                Destination.Saf(parts[0], parts[1], parts.getOrElse(2) { "Cartella scelta" })
            }
            else -> null
        }
    } catch (t: Throwable) {
        null
    }
}
