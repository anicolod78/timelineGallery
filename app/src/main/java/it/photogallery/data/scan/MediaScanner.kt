package it.photogallery.data.scan

import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.DocumentsContract
import it.photogallery.data.DateResolver
import it.photogallery.data.GalleryDb
import it.photogallery.data.KnownFile
import it.photogallery.data.Prefs
import it.photogallery.data.ScannedFile
import it.photogallery.model.DateSource
import it.photogallery.model.MediaType
import it.photogallery.model.RootKind
import it.photogallery.model.ScanProgress
import it.photogallery.model.StorageRoot
import it.photogallery.util.StorageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Scansione ricorsiva delle cartelle scelte dall'utente.
 *
 * Due sorgenti possibili:
 *  - SAF  (tree uri): funziona su tutte le versioni senza permessi speciali;
 *  - FILE (percorso): piu veloce, usata su Android 8-10 o con "accesso a tutti i file".
 *
 * A differenza delle gallerie di sistema NON si appoggia a MediaStore e IGNORA i file
 * .nomedia: le cartelle di WhatsApp vengono quindi indicizzate comunque, pur restando
 * marcate come "nascoste al resto del sistema".
 */
class MediaScanner(
    private val context: Context,
    private val db: GalleryDb,
    private val prefs: Prefs
) {

    private data class RawEntry(
        val uri: String,
        val docId: String?,
        val parentDocId: String?,
        val treeUri: String?,
        val path: String?,
        val name: String,
        val mime: String,
        val size: Long,
        val modified: Long,
        val type: MediaType,
        val bucketKey: String,
        val bucketName: String,
        val bucketPath: String,
        val hidden: Boolean
    )

    private companion object {
        val SKIP_DIRS = setOf(
            ".thumbnails", ".thumbs", "lost.dir", ".trashed", ".trash", ".face", ".stat",
            ".ambient", "cache.db", ".dthumb", it.photogallery.data.FileOps.TRASH_DIR_NAME
        )
        const val MAX_DEPTH = 14
        const val BATCH = 400
        const val PARALLEL = 6
    }

    suspend fun scanAll(roots: List<StorageRoot>, onProgress: suspend (ScanProgress) -> Unit) {
        var filesTotal = 0
        var analyzed = 0
        var folders = 0
        for (root in roots.filter { it.enabled }) {
            coroutineContext.ensureActive()
            val token = System.nanoTime()
            val known = withContext(Dispatchers.IO) { db.knownFiles(root.id) }
            val pending = ArrayList<RawEntry>(BATCH)

            suspend fun flush() {
                if (pending.isEmpty()) return
                val resolved = resolveDates(pending, known, root.id)
                withContext(Dispatchers.IO) { db.insertBatch(resolved, token) }
                analyzed += pending.size
                pending.clear()
                onProgress(ScanProgress(true, root.label, folders, filesTotal, analyzed))
            }

            val sink: suspend (RawEntry) -> Unit = { entry ->
                filesTotal++
                pending += entry
                if (pending.size >= BATCH) flush()
            }
            val folderTick: suspend () -> Unit = {
                folders++
                if (folders % 10 == 0) onProgress(ScanProgress(true, root.label, folders, filesTotal, analyzed))
            }

            when (root.kind) {
                RootKind.SAF -> walkSaf(root, sink, folderTick)
                RootKind.FILE -> walkFiles(root, sink, folderTick)
            }
            flush()
            withContext(Dispatchers.IO) { db.purgeStale(root.id, token) }
        }
        prefs.lastScan = System.currentTimeMillis()
        onProgress(ScanProgress(false, "", folders, filesTotal, analyzed))
    }

    // ------------------------------------------------------------------ SAF

    private suspend fun walkSaf(
        root: StorageRoot,
        sink: suspend (RawEntry) -> Unit,
        folderTick: suspend () -> Unit
    ) {
        val treeUri = Uri.parse(root.uri)
        val rootDocId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (e: Exception) {
            return
        }
        val minSize = prefs.minSizeKb * 1024L

        data class Dir(val docId: String, val relPath: String, val hidden: Boolean, val depth: Int)

        val stack = ArrayDeque<Dir>()
        stack.addLast(Dir(rootDocId, root.label, isDotHidden(root.label), 0))

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )

        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val dir = stack.removeLast()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dir.docId)

            val files = ArrayList<RawEntry>()
            val subDirs = ArrayList<Dir>()
            var dirHasNomedia = false

            // query e lettura nello stesso contesto IO: il cursore non puo restare aperto
            withContext(Dispatchers.IO) {
                val cursor: Cursor? = try {
                    context.contentResolver.query(childrenUri, projection, null, null, null)
                } catch (e: Throwable) {
                    null
                }
                cursor?.use { c ->
                while (c.moveToNext()) {
                    val docId = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    val modified = if (c.isNull(3)) 0L else c.getLong(3)
                    val size = if (c.isNull(4)) 0L else c.getLong(4)

                    if (name.equals(".nomedia", ignoreCase = true)) {
                        dirHasNomedia = true
                        continue
                    }
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (name.lowercase() in SKIP_DIRS) continue
                        if (dir.depth + 1 > MAX_DEPTH) continue
                        subDirs += Dir(docId, dir.relPath + "/" + name, dir.hidden || isDotHidden(name), dir.depth + 1)
                        continue
                    }
                    if (!StorageUtils.isMediaName(name)) continue
                    if (name.startsWith(".trashed-") || name.startsWith(".pending-")) continue
                    if (minSize > 0 && size in 1 until minSize) continue

                    val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
                    val ext = StorageUtils.extensionOf(name)
                    files += RawEntry(
                        uri = fileUri,
                        docId = docId,
                        parentDocId = dir.docId,
                        treeUri = root.uri,
                        path = StorageUtils.docIdToPath(context, docId),
                        name = name,
                        mime = StorageUtils.mimeFor(name, mime),
                        size = size,
                        modified = modified,
                        type = if (StorageUtils.isVideoExt(ext)) MediaType.VIDEO else MediaType.IMAGE,
                        bucketKey = dir.docId,
                        bucketName = dir.relPath.substringAfterLast('/'),
                        bucketPath = dir.relPath,
                        hidden = dir.hidden
                    )
                }
                }
            }

            folderTick()
            val hiddenHere = dir.hidden || dirHasNomedia
            for (f in files) sink(if (hiddenHere == f.hidden) f else f.copy(hidden = hiddenHere))
            for (d in subDirs) stack.addLast(if (hiddenHere) d.copy(hidden = true) else d)
        }
    }

    // ----------------------------------------------------------------- FILE

    private suspend fun walkFiles(
        root: StorageRoot,
        sink: suspend (RawEntry) -> Unit,
        folderTick: suspend () -> Unit
    ) {
        val rootFile = File(root.uri)
        if (!rootFile.isDirectory) return
        val minSize = prefs.minSizeKb * 1024L

        data class Dir(val file: File, val hidden: Boolean, val depth: Int)

        val stack = ArrayDeque<Dir>()
        stack.addLast(Dir(rootFile, isDotHidden(rootFile.name), 0))

        while (stack.isNotEmpty()) {
            coroutineContext.ensureActive()
            val dir = stack.removeLast()
            val children = withContext(Dispatchers.IO) { dir.file.listFiles() } ?: continue
            val hiddenHere = dir.hidden || children.any { it.name.equals(".nomedia", true) }

            folderTick()
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name.lowercase() in SKIP_DIRS) continue
                    if (dir.depth + 1 > MAX_DEPTH) continue
                    if (child.absolutePath.contains("/Android/data") || child.absolutePath.contains("/Android/obb")) continue
                    stack.addLast(Dir(child, hiddenHere || isDotHidden(child.name), dir.depth + 1))
                    continue
                }
                val name = child.name
                if (!StorageUtils.isMediaName(name)) continue
                if (name.startsWith(".trashed-") || name.startsWith(".pending-")) continue
                val size = child.length()
                if (minSize > 0 && size in 1 until minSize) continue
                val ext = StorageUtils.extensionOf(name)
                sink(
                    RawEntry(
                        uri = Uri.fromFile(child).toString(),
                        docId = null,
                        parentDocId = null,
                        treeUri = null,
                        path = child.absolutePath,
                        name = name,
                        mime = StorageUtils.mimeFor(name, null),
                        size = size,
                        modified = child.lastModified(),
                        type = if (StorageUtils.isVideoExt(ext)) MediaType.VIDEO else MediaType.IMAGE,
                        bucketKey = dir.file.absolutePath,
                        bucketName = dir.file.name,
                        bucketPath = dir.file.absolutePath,
                        hidden = hiddenHere
                    )
                )
            }
        }
    }

    // ------------------------------------------------------------------ date

    private suspend fun resolveDates(
        entries: List<RawEntry>,
        known: Map<String, KnownFile>,
        rootId: Long
    ): List<ScannedFile> = coroutineScope {
        val chunks = entries.chunked((entries.size / PARALLEL).coerceAtLeast(1))
        chunks.map { chunk ->
            async(Dispatchers.IO) { chunk.map { toScanned(it, known, rootId) } }
        }.awaitAll().flatten()
    }

    private fun toScanned(e: RawEntry, known: Map<String, KnownFile>, rootId: Long): ScannedFile {
        val cached = known[e.uri]
        val (date, source) = if (cached != null && cached.modified == e.modified && cached.size == e.size) {
            cached.dateTaken to cached.dateSource
        } else {
            resolveDate(e)
        }
        return ScannedFile(
            rootId = rootId,
            uri = e.uri,
            docId = e.docId,
            parentDocId = e.parentDocId,
            treeUri = e.treeUri,
            path = e.path,
            name = e.name,
            mime = e.mime,
            size = e.size,
            modified = e.modified,
            dateTaken = date,
            dateSource = source,
            type = e.type,
            bucketKey = e.bucketKey,
            bucketName = e.bucketName,
            bucketPath = e.bucketPath,
            hidden = e.hidden
        )
    }

    private fun resolveDate(e: RawEntry): Pair<Long, DateSource> {
        DateResolver.fromName(e.name)?.let { return it to DateSource.FILENAME }

        if (e.type == MediaType.IMAGE && prefs.useExif) {
            try {
                context.contentResolver.openInputStream(Uri.parse(e.uri))?.use { stream ->
                    DateResolver.fromExif(stream)?.let { return it to DateSource.EXIF }
                }
            } catch (t: Throwable) { }
        }
        if (e.type == MediaType.VIDEO && prefs.useVideoMetadata) {
            DateResolver.fromVideoMetadata(context, Uri.parse(e.uri))?.let { return it to DateSource.METADATA }
        }
        return (if (e.modified > 0) e.modified else System.currentTimeMillis()) to DateSource.MODIFIED
    }

    private fun isDotHidden(name: String) = name.startsWith(".")
}
