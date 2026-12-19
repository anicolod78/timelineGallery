package it.photogallery.data

import android.content.ContentResolver
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.exifinterface.media.ExifInterface
import it.photogallery.model.MediaItem
import it.photogallery.model.MediaType
import it.photogallery.model.RootKind
import it.photogallery.model.StorageRoot
import it.photogallery.model.TrashEntry
import it.photogallery.util.StorageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Cartella di destinazione per spostamenti/copie. */
sealed class Destination {
    abstract val label: String

    data class Saf(val treeUri: String, val docId: String, override val label: String) : Destination()
    data class Dir(val path: String, override val label: String) : Destination()
}

data class OpResult(
    val done: Int = 0,
    val failed: Int = 0,
    val error: String? = null,
    /** uri di partenza dei file trattati davvero: serve a chi deve ricordarsene */
    val doneUris: List<String> = emptyList()
) {
    val ok: Boolean get() = failed == 0 && error == null
}

/**
 * Spostamento, copia, rinomina ed eliminazione dei file, sia su SAF che su filesystem diretto.
 * Tutte le operazioni aggiornano l'indice locale e avvisano MediaStore, cosi anche le altre
 * app vedono subito il risultato.
 */
class FileOps(private val context: Context, private val db: GalleryDb) {

    companion object {
        /** Cartella cestino creata dentro a ogni radice. Esclusa dalla scansione. */
        const val TRASH_DIR_NAME = ".trash-timelinegallery"
    }

    private val resolver: ContentResolver get() = context.contentResolver

    // ------------------------------------------------------------- pubbliche

    suspend fun move(items: List<MediaItem>, dest: Destination): OpResult =
        withContext(Dispatchers.IO) { transfer(items, dest, deleteSource = true) }

    suspend fun copy(items: List<MediaItem>, dest: Destination): OpResult =
        withContext(Dispatchers.IO) { transfer(items, dest, deleteSource = false) }

    /**
     * Riordina i file in sottocartelle per data (es. 2023/12 - dicembre) dentro alla
     * destinazione scelta. E' il "riorganizza" vero e proprio.
     */
    suspend fun organizeByDate(
        items: List<MediaItem>,
        dest: Destination,
        pattern: String,
        copyInstead: Boolean = false,
        onProgress: suspend (Int, Int) -> Unit = { _, _ -> }
    ): OpResult = withContext(Dispatchers.IO) {
        val fmt = SimpleDateFormat(pattern, Locale.getDefault())
        val byFolder = items.groupBy { fmt.format(Date(it.dateTaken)) }
        var done = 0
        var failed = 0
        var error: String? = null
        var processed = 0
        val okUris = ArrayList<String>()
        for ((relPath, group) in byFolder) {
            val target = try {
                ensureSubFolders(dest, relPath.split('/').filter { it.isNotBlank() })
            } catch (t: Throwable) {
                error = t.message; failed += group.size; continue
            }
            if (target == null) { failed += group.size; continue }
            val r = transfer(group, target, deleteSource = !copyInstead)
            done += r.done
            failed += r.failed
            okUris += r.doneUris
            if (r.error != null) error = r.error
            processed += group.size
            onProgress(processed, items.size)
        }
        OpResult(done, failed, error, okUris)
    }

    suspend fun delete(items: List<MediaItem>): OpResult = withContext(Dispatchers.IO) {
        var done = 0
        var failed = 0
        var error: String? = null
        val removedUris = ArrayList<String>()
        val scanPaths = ArrayList<String>()
        for (item in items) {
            try {
                val deleted = if (item.docId != null && item.treeUri != null) {
                    DocumentsContract.deleteDocument(resolver, docUri(item.treeUri, item.docId))
                } else {
                    item.path?.let { File(it).delete() } ?: false
                }
                if (deleted) {
                    done++
                    removedUris += item.uri.toString()
                    item.path?.let { scanPaths += it }
                } else failed++
            } catch (t: Throwable) {
                failed++
                error = t.message
            }
        }
        db.deleteByUris(removedUris)
        notifyMediaStore(scanPaths)
        OpResult(done, failed, error)
    }

    suspend fun rename(item: MediaItem, newName: String): OpResult = withContext(Dispatchers.IO) {
        try {
            if (item.docId != null && item.treeUri != null) {
                val newUri = DocumentsContract.renameDocument(resolver, docUri(item.treeUri, item.docId), newName)
                    ?: return@withContext OpResult(0, 1, "Rinomina non supportata")
                db.renameInIndex(item.uri.toString(), newUri.toString(), newName)
            } else {
                val src = File(item.path ?: return@withContext OpResult(0, 1, "Percorso sconosciuto"))
                val dst = File(src.parentFile, newName)
                if (!src.renameTo(dst)) return@withContext OpResult(0, 1, "Rinomina fallita")
                db.renameInIndex(item.uri.toString(), Uri.fromFile(dst).toString(), newName)
                notifyMediaStore(listOf(src.absolutePath, dst.absolutePath))
            }
            OpResult(1, 0, null)
        } catch (t: Throwable) {
            OpResult(0, 1, t.message)
        }
    }

    suspend fun createFolder(parent: Destination, name: String): Destination? =
        withContext(Dispatchers.IO) { ensureSubFolders(parent, listOf(name)) }

    /**
     * Mostra o nasconde una cartella alle altre gallerie creando/eliminando .nomedia.
     * E' il trucco che rende finalmente visibili (o invisibili) i media di WhatsApp
     * nella galleria Samsung, senza spostare nulla.
     */
    suspend fun setVisibleToOtherApps(
        bucketItems: List<MediaItem>,
        visible: Boolean
    ): OpResult = withContext(Dispatchers.IO) {
        val sample = bucketItems.firstOrNull() ?: return@withContext OpResult(0, 1, "Cartella vuota")
        try {
            if (sample.treeUri != null && sample.parentDocId != null) {
                val parentUri = docUri(sample.treeUri, sample.parentDocId)
                val existing = findChild(sample.treeUri, sample.parentDocId, ".nomedia")
                if (visible) {
                    if (existing != null) DocumentsContract.deleteDocument(resolver, docUri(sample.treeUri, existing))
                } else if (existing == null) {
                    DocumentsContract.createDocument(resolver, parentUri, "application/octet-stream", ".nomedia")
                }
            } else {
                val dir = File(sample.path ?: return@withContext OpResult(0, 1, "Percorso sconosciuto")).parentFile
                    ?: return@withContext OpResult(0, 1, "Percorso sconosciuto")
                val nomedia = File(dir, ".nomedia")
                if (visible) { if (nomedia.exists()) nomedia.delete() } else if (!nomedia.exists()) nomedia.createNewFile()
            }
            notifyMediaStore(bucketItems.mapNotNull { it.path })
            OpResult(bucketItems.size, 0, null)
        } catch (t: Throwable) {
            OpResult(0, 1, t.message)
        }
    }

    // --------------------------------------------------------------- cestino

    /**
     * Sposta i file nel cestino: una cartella nascosta dentro alla stessa radice,
     * cosi' lo spostamento e' una semplice rinomina e non ricopia i byte nemmeno
     * per i video da un giga. L'origine viene registrata per il ripristino.
     */
    suspend fun moveToTrash(items: List<MediaItem>, roots: List<StorageRoot>): OpResult =
        withContext(Dispatchers.IO) {
            val destCache = HashMap<Long, Destination>()
            val rows = ArrayList<GalleryDb.TrashRow>()
            val removed = ArrayList<String>()
            val scanPaths = ArrayList<String>()
            val now = System.currentTimeMillis()
            var done = 0
            var failed = 0
            var error: String? = null

            for (item in items) {
                try {
                    val dest = destCache[item.rootId] ?: trashDestination(item, roots)?.also {
                        destCache[item.rootId] = it
                    }
                    if (dest == null) {
                        failed++
                        error = "Cartella cestino non creabile"
                        continue
                    }
                    val moved = transferOne(item, dest, deleteSource = true)
                    if (moved == null) {
                        failed++
                        continue
                    }
                    done++
                    removed += item.uri.toString()
                    item.path?.let { scanPaths += it }
                    rows += GalleryDb.TrashRow(
                        rootId = item.rootId,
                        originUri = item.uri.toString(),
                        originPath = item.path,
                        originParentDocId = item.parentDocId,
                        originTreeUri = item.treeUri,
                        originParentPath = item.path?.substringBeforeLast('/'),
                        originFolder = item.path?.substringBeforeLast('/') ?: item.bucketName,
                        // si conserva lo stato "nascosto" di partenza, non quello del cestino
                        current = moved.copy(hidden = item.hidden),
                        deletedAt = now
                    )
                } catch (t: Throwable) {
                    failed++
                    error = t.message
                }
            }
            db.deleteByUris(removed)
            db.insertTrash(rows)
            notifyMediaStore(scanPaths)
            OpResult(done, failed, error)
        }

    /** Rimette i file dove erano prima. */
    suspend fun restoreFromTrash(entries: List<TrashEntry>): OpResult = withContext(Dispatchers.IO) {
        val rows = ArrayList<ScannedFile>()
        val ids = ArrayList<Long>()
        val scanPaths = ArrayList<String>()
        var done = 0
        var failed = 0
        var error: String? = null

        for (e in entries) {
            try {
                val dest = restoreDestination(e)
                if (dest == null) {
                    failed++
                    error = "Cartella di origine non piu' disponibile"
                    continue
                }
                val moved = transferOne(e.item, dest, deleteSource = true)
                if (moved == null) {
                    failed++
                    continue
                }
                done++
                ids += e.id
                rows += moved.copy(rootId = e.item.rootId, hidden = e.item.hidden)
                e.item.path?.let { scanPaths += it }
                moved.path?.let { scanPaths += it }
            } catch (t: Throwable) {
                failed++
                error = t.message
            }
        }
        if (rows.isNotEmpty()) db.insertOrReplace(rows)
        db.deleteTrashRows(ids)
        notifyMediaStore(scanPaths)
        OpResult(done, failed, error)
    }

    /** Elimina davvero i file che sono nel cestino. */
    suspend fun deleteFromTrash(entries: List<TrashEntry>): OpResult = withContext(Dispatchers.IO) {
        var done = 0
        var failed = 0
        var error: String? = null
        val ids = ArrayList<Long>()
        val scanPaths = ArrayList<String>()
        for (e in entries) {
            try {
                val item = e.item
                val deleted = if (item.docId != null && item.treeUri != null) {
                    DocumentsContract.deleteDocument(resolver, docUri(item.treeUri, item.docId))
                } else {
                    item.path?.let { File(it).delete() } ?: false
                }
                // se il file non c'e' piu' la riga va comunque tolta dal cestino
                val gone = deleted || item.path?.let { !File(it).exists() } ?: false
                if (gone) {
                    done++
                    ids += e.id
                    item.path?.let { scanPaths += it }
                } else failed++
            } catch (t: Throwable) {
                failed++
                error = t.message
            }
        }
        db.deleteTrashRows(ids)
        notifyMediaStore(scanPaths)
        OpResult(done, failed, error)
    }

    private fun trashDestination(item: MediaItem, roots: List<StorageRoot>): Destination? {
        val root = roots.firstOrNull { it.id == item.rootId }
        val base: Destination = when {
            root == null -> fallbackTrashDir()
            root.kind == RootKind.SAF -> {
                val docId = runCatching {
                    DocumentsContract.getTreeDocumentId(Uri.parse(root.uri))
                }.getOrNull()
                if (docId == null) fallbackTrashDir() else Destination.Saf(root.uri, docId, root.label)
            }
            else -> Destination.Dir(root.uri, root.label)
        }
        val trash = ensureSubFolders(base, listOf(TRASH_DIR_NAME))
            ?: ensureSubFolders(fallbackTrashDir(), listOf(TRASH_DIR_NAME))
            ?: return null
        ensureNoMedia(trash)
        return trash
    }

    /** Cestino di riserva, nello spazio privato dell'app: sempre scrivibile. */
    private fun fallbackTrashDir(): Destination {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "cestino")
        dir.mkdirs()
        return Destination.Dir(dir.absolutePath, "Cestino dell'app")
    }

    private fun restoreDestination(e: TrashEntry): Destination? {
        if (e.originTreeUri != null && e.originParentDocId != null) {
            return Destination.Saf(e.originTreeUri, e.originParentDocId, e.originFolder)
        }
        val path = e.originParentPath ?: return null
        val dir = File(path)
        if (!dir.isDirectory && !dir.mkdirs()) return null
        return Destination.Dir(path, e.originFolder)
    }

    /** Il cestino non deve finire nelle altre gallerie. */
    private fun ensureNoMedia(dest: Destination) {
        try {
            when (dest) {
                is Destination.Dir -> {
                    val f = File(dest.path, ".nomedia")
                    if (!f.exists()) f.createNewFile()
                }
                is Destination.Saf -> {
                    if (findChild(dest.treeUri, dest.docId, ".nomedia") == null) {
                        DocumentsContract.createDocument(
                            resolver, docUri(dest.treeUri, dest.docId),
                            "application/octet-stream", ".nomedia"
                        )
                    }
                }
            }
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------------------- interne

    private fun transfer(items: List<MediaItem>, dest: Destination, deleteSource: Boolean): OpResult {
        var done = 0
        var failed = 0
        var error: String? = null
        val newRows = ArrayList<ScannedFile>()
        val removed = ArrayList<String>()
        val scanPaths = ArrayList<String>()
        val okUris = ArrayList<String>()

        for (item in items) {
            try {
                val moved = transferOne(item, dest, deleteSource)
                if (moved == null) { failed++; continue }
                done++
                okUris += item.uri.toString()
                newRows += moved
                if (deleteSource) removed += item.uri.toString()
                item.path?.let { scanPaths += it }
                moved.path?.let { scanPaths += it }
            } catch (t: Throwable) {
                failed++
                error = t.message
            }
        }
        if (removed.isNotEmpty()) db.deleteByUris(removed)
        if (newRows.isNotEmpty()) db.insertOrReplace(newRows)
        notifyMediaStore(scanPaths)
        return OpResult(done, failed, error, okUris)
    }

    private fun transferOne(item: MediaItem, dest: Destination, deleteSource: Boolean): ScannedFile? {
        // 1) spostamento nativo SAF (velocissimo, non ricopia i byte)
        if (deleteSource && item.docId != null && item.treeUri != null && dest is Destination.Saf &&
            item.parentDocId != null
        ) {
            val sameProvider = Uri.parse(item.treeUri).authority == Uri.parse(dest.treeUri).authority
            if (sameProvider) {
                try {
                    val newUri = DocumentsContract.moveDocument(
                        resolver,
                        docUri(item.treeUri, item.docId),
                        docUri(item.treeUri, item.parentDocId),
                        docUri(dest.treeUri, dest.docId)
                    )
                    if (newUri != null) return rowForSaf(item, dest, newUri)
                } catch (t: Throwable) {
                    // provider senza FLAG_SUPPORTS_MOVE: si prosegue con copia + cancellazione
                }
            }
        }

        // 2) rinomina diretta sul filesystem (stesso volume)
        if (deleteSource && item.path != null && dest is Destination.Dir) {
            val src = File(item.path)
            val target = uniqueFile(File(dest.path), item.name)
            if (src.renameTo(target)) {
                target.setLastModified(item.modified)
                return rowForFile(item, target)
            }
        }

        // 3) copia byte a byte, poi eventuale cancellazione
        val copied = copyBytes(item, dest) ?: return null
        if (!deleteSource) stampDate(item, copied, dest)
        if (deleteSource) {
            try {
                if (item.docId != null && item.treeUri != null) {
                    DocumentsContract.deleteDocument(resolver, docUri(item.treeUri, item.docId))
                } else item.path?.let { File(it).delete() }
            } catch (t: Throwable) { }
        }
        return copied
    }

    private fun copyBytes(item: MediaItem, dest: Destination): ScannedFile? {
        when (dest) {
            is Destination.Dir -> {
                val target = uniqueFile(File(dest.path), item.name)
                target.parentFile?.mkdirs()
                resolver.openInputStream(item.uri)?.use { input ->
                    FileOutputStream(target).use { out -> input.copyTo(out, 64 * 1024) }
                } ?: return null
                target.setLastModified(item.modified)
                return rowForFile(item, target)
            }
            is Destination.Saf -> {
                val parentUri = docUri(dest.treeUri, dest.docId)
                val newUri = DocumentsContract.createDocument(resolver, parentUri, item.mime, item.name)
                    ?: return null
                resolver.openInputStream(item.uri)?.use { input ->
                    resolver.openOutputStream(newUri)?.use { out -> input.copyTo(out, 64 * 1024) }
                } ?: return null
                return rowForSaf(item, dest, newUri)
            }
        }
    }

    private fun rowForSaf(item: MediaItem, dest: Destination.Saf, newUri: Uri): ScannedFile {
        val newDocId = DocumentsContract.getDocumentId(newUri)
        val name = displayName(newUri) ?: item.name
        val path = StorageUtils.docIdToPath(context, newDocId)
        return ScannedFile(
            rootId = item.rootId,
            uri = newUri.toString(),
            docId = newDocId,
            parentDocId = dest.docId,
            treeUri = dest.treeUri,
            path = path,
            name = name,
            mime = item.mime,
            size = item.size,
            modified = item.modified,
            dateTaken = item.dateTaken,
            dateSource = item.dateSource,
            type = item.type,
            bucketKey = dest.docId,
            bucketName = dest.label.substringAfterLast('/'),
            bucketPath = dest.label,
            hidden = item.hidden
        )
    }

    /**
     * Mette nella copia la data che l'app mostra.
     *
     * Una copia e' un file nuovo, quindi nasce con la data di oggi, e le altre
     * gallerie ordinano per quella: le foto importate finirebbero tutte in cima
     * come scattate oggi. Qui la copia si porta dietro la data ricostruita,
     * nell'EXIF, dove le gallerie la cercano per prima, e nella data del file.
     *
     * Vale solo per le copie, mai per gli spostamenti: un file che l'utente
     * sposta resta com'e'. E se l'immagine una data EXIF ce l'ha gia', quella
     * vale piu' della nostra e non si tocca.
     */
    private fun stampDate(item: MediaItem, copied: ScannedFile, dest: Destination) {
        try {
            when (dest) {
                is Destination.Dir -> {
                    val f = File(copied.path ?: return)
                    if (canCarryExif(item.mime)) writeExifDate(ExifInterface(f), item.dateTaken)
                    // dopo il salvataggio dell'EXIF, che riscrive il file;
                    // serve anche ai video e ai png, che l'EXIF non ce l'hanno
                    f.setLastModified(item.dateTaken)
                }
                is Destination.Saf -> {
                    // con il selettore di sistema la data del file non si puo'
                    // impostare: l'EXIF e' l'unico posto dove scriverla
                    if (!canCarryExif(item.mime)) return
                    resolver.openFileDescriptor(Uri.parse(copied.uri), "rw")?.use { pfd ->
                        writeExifDate(ExifInterface(pfd.fileDescriptor), item.dateTaken)
                    }
                }
            }
        } catch (t: Throwable) {
            // una copia senza data e' comunque una copia buona: non si ferma l'importazione
        }
    }

    private fun writeExifDate(exif: ExifInterface, quando: Long) {
        if (exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) != null) return
        val testo = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.ROOT).format(Date(quando))
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, testo)
        exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, testo)
        exif.setAttribute(ExifInterface.TAG_DATETIME, testo)
        exif.saveAttributes()
    }

    /** L'EXIF si scrive solo in un JPEG: altrove si rischierebbe di rovinare il file. */
    private fun canCarryExif(mime: String?): Boolean =
        mime == "image/jpeg" || mime == "image/jpg"

    private fun rowForFile(item: MediaItem, target: File): ScannedFile = ScannedFile(
        rootId = item.rootId,
        uri = Uri.fromFile(target).toString(),
        docId = null,
        parentDocId = null,
        treeUri = null,
        path = target.absolutePath,
        name = target.name,
        mime = item.mime,
        size = target.length(),
        modified = item.modified,
        dateTaken = item.dateTaken,
        dateSource = item.dateSource,
        type = item.type,
        bucketKey = target.parent ?: "",
        bucketName = target.parentFile?.name ?: "",
        bucketPath = target.parent ?: "",
        hidden = File(target.parentFile, ".nomedia").exists()
    )

    private fun ensureSubFolders(dest: Destination, segments: List<String>): Destination? {
        var current = dest
        for (seg in segments) {
            val safe = seg.replace('/', '-').trim()
            current = when (val c = current) {
                is Destination.Dir -> {
                    val f = File(c.path, safe)
                    if (!f.isDirectory && !f.mkdirs()) return null
                    Destination.Dir(f.absolutePath, c.label + "/" + safe)
                }
                is Destination.Saf -> {
                    val existing = findChildDir(c.treeUri, c.docId, safe)
                    val docId = existing ?: run {
                        val created = DocumentsContract.createDocument(
                            resolver, docUri(c.treeUri, c.docId),
                            DocumentsContract.Document.MIME_TYPE_DIR, safe
                        ) ?: return null
                        DocumentsContract.getDocumentId(created)
                    }
                    Destination.Saf(c.treeUri, docId, c.label + "/" + safe)
                }
            }
        }
        return current
    }

    private fun findChild(treeUri: String, parentDocId: String, name: String): String? =
        findChildInternal(treeUri, parentDocId, name, onlyDir = false)

    private fun findChildDir(treeUri: String, parentDocId: String, name: String): String? =
        findChildInternal(treeUri, parentDocId, name, onlyDir = true)

    private fun findChildInternal(treeUri: String, parentDocId: String, name: String, onlyDir: Boolean): String? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(Uri.parse(treeUri), parentDocId)
        return try {
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                ), null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    val isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                    if (onlyDir && !isDir) continue
                    if (c.getString(1).equals(name, ignoreCase = true)) return c.getString(0)
                }
            }
            null
        } catch (t: Throwable) {
            null
        }
    }

    private fun displayName(uri: Uri): String? = try {
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (t: Throwable) {
        null
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "")
        var i = 1
        while (candidate.exists() && i < 1000) {
            val newName = if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext"
            candidate = File(dir, newName)
            i++
        }
        return candidate
    }

    private fun docUri(treeUri: String, docId: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(Uri.parse(treeUri), docId)

    private fun notifyMediaStore(paths: List<String>) {
        val clean = paths.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        try {
            MediaScannerConnection.scanFile(context, clean.toTypedArray(), null, null)
        } catch (t: Throwable) { }
    }

    fun typeOf(name: String): MediaType =
        if (StorageUtils.isVideoExt(StorageUtils.extensionOf(name))) MediaType.VIDEO else MediaType.IMAGE
}
