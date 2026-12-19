package it.photogallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import it.photogallery.model.Bucket
import it.photogallery.model.DateSource
import it.photogallery.model.MediaFilter
import it.photogallery.model.MediaItem
import it.photogallery.model.MediaType
import it.photogallery.model.RootKind
import it.photogallery.model.StorageRoot
import it.photogallery.model.TrashEntry

/** Riga pronta per l'inserimento, prodotta dallo scanner. */
data class ScannedFile(
    val rootId: Long,
    val uri: String,
    val docId: String?,
    val parentDocId: String?,
    val treeUri: String?,
    val path: String?,
    val name: String,
    val mime: String,
    val size: Long,
    val modified: Long,
    val dateTaken: Long,
    val dateSource: DateSource,
    val type: MediaType,
    val bucketKey: String,
    val bucketName: String,
    val bucketPath: String,
    val hidden: Boolean
)

data class KnownFile(val modified: Long, val size: Long, val dateTaken: Long, val dateSource: DateSource)

/**
 * Indice locale dei file. SQLite "a mano": nessun processore di annotazioni, avvio immediato
 * e inserimenti in blocco molto rapidi anche con decine di migliaia di file.
 */
class GalleryDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "gallery-index.db"
        private const val DB_VERSION = 4

        @Volatile private var instance: GalleryDb? = null

        fun get(context: Context): GalleryDb =
            instance ?: synchronized(this) {
                instance ?: GalleryDb(context).also { instance = it }
            }
    }

    override fun onOpen(db: SQLiteDatabase) {
        // rete di sicurezza: qualunque sia la versione di partenza, le tabelle ci sono
        if (!db.isReadOnly) {
            createTrashTable(db)
            createImportTable(db)
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(false)
        try { db.enableWriteAheadLogging() } catch (e: Exception) { }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE roots(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                label TEXT NOT NULL,
                kind TEXT NOT NULL,
                uri TEXT NOT NULL UNIQUE,
                enabled INTEGER NOT NULL DEFAULT 1,
                include_hidden INTEGER NOT NULL DEFAULT 1,
                position INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE media(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                root_id INTEGER NOT NULL,
                uri TEXT NOT NULL UNIQUE,
                doc_id TEXT,
                parent_doc_id TEXT,
                tree_uri TEXT,
                path TEXT,
                name TEXT NOT NULL,
                mime TEXT NOT NULL,
                size INTEGER NOT NULL,
                modified INTEGER NOT NULL,
                date_taken INTEGER NOT NULL,
                date_source TEXT NOT NULL,
                type TEXT NOT NULL,
                bucket_key TEXT NOT NULL,
                bucket_name TEXT NOT NULL,
                bucket_path TEXT NOT NULL,
                hidden INTEGER NOT NULL DEFAULT 0,
                scan_token INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_media_date ON media(date_taken DESC)")
        db.execSQL("CREATE INDEX idx_media_bucket ON media(bucket_key)")
        db.execSQL("CREATE INDEX idx_media_root ON media(root_id)")
        createTrashTable(db)
        createImportTable(db)
    }

    private fun createTrashTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS trash(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                root_id INTEGER NOT NULL,
                origin_uri TEXT NOT NULL,
                origin_path TEXT,
                origin_parent_doc_id TEXT,
                origin_tree_uri TEXT,
                origin_parent_path TEXT,
                origin_folder TEXT NOT NULL,
                cur_uri TEXT NOT NULL UNIQUE,
                cur_doc_id TEXT,
                cur_parent_doc_id TEXT,
                cur_tree_uri TEXT,
                cur_path TEXT,
                name TEXT NOT NULL,
                mime TEXT NOT NULL,
                size INTEGER NOT NULL,
                modified INTEGER NOT NULL,
                date_taken INTEGER NOT NULL,
                date_source TEXT NOT NULL,
                type TEXT NOT NULL,
                hidden INTEGER NOT NULL DEFAULT 0,
                deleted_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_trash_deleted ON trash(deleted_at DESC)")
    }

    /**
     * Memoria delle immagini WhatsApp gia' esaminate e gia' copiate.
     * Serve a tre cose: non rianalizzare ogni volta, ricordare le scelte fatte a mano,
     * e soprattutto non ricopiare quello che e' gia' stato copiato.
     */
    private fun createImportTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS wa_import(
                uri TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                size INTEGER NOT NULL,
                modified INTEGER NOT NULL,
                content_hash TEXT,
                phash INTEGER NOT NULL DEFAULT 0,
                score INTEGER NOT NULL DEFAULT 0,
                reason TEXT,
                suggested INTEGER NOT NULL DEFAULT 1,
                choice INTEGER NOT NULL DEFAULT -1,
                imported_at INTEGER NOT NULL DEFAULT 0,
                dest TEXT,
                thumb TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_wa_hash ON wa_import(content_hash)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_wa_imported ON wa_import(imported_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // il cestino e' stato aggiunto nella versione 2: le cartelle configurate
        // e l'indice gia' costruito non vanno persi
        if (oldVersion < 2) createTrashTable(db)
        // versione 3: memoria delle importazioni da WhatsApp
        if (oldVersion < 3) createImportTable(db)
        // versione 4: miniatura salvata per riconoscere i quasi-doppioni
        if (oldVersion < 4) {
            try { db.execSQL("ALTER TABLE wa_import ADD COLUMN thumb TEXT") } catch (e: Exception) { }
        }
    }

    // ---------------------------------------------------------------- roots

    fun roots(): List<StorageRoot> {
        val out = ArrayList<StorageRoot>()
        readableDatabase.query("roots", null, null, null, null, null, "position ASC, id ASC").use { c ->
            while (c.moveToNext()) {
                out += StorageRoot(
                    id = c.getLong(c.getColumnIndexOrThrow("id")),
                    label = c.getString(c.getColumnIndexOrThrow("label")),
                    kind = RootKind.valueOf(c.getString(c.getColumnIndexOrThrow("kind"))),
                    uri = c.getString(c.getColumnIndexOrThrow("uri")),
                    enabled = c.getInt(c.getColumnIndexOrThrow("enabled")) == 1,
                    includeHidden = c.getInt(c.getColumnIndexOrThrow("include_hidden")) == 1
                )
            }
        }
        return out
    }

    fun addRoot(root: StorageRoot): Long {
        val cv = ContentValues().apply {
            put("label", root.label)
            put("kind", root.kind.name)
            put("uri", root.uri)
            put("enabled", if (root.enabled) 1 else 0)
            put("include_hidden", if (root.includeHidden) 1 else 0)
        }
        val id = writableDatabase.insertWithOnConflict("roots", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        if (id == -1L) {
            readableDatabase.query("roots", arrayOf("id"), "uri=?", arrayOf(root.uri), null, null, null).use {
                if (it.moveToFirst()) return it.getLong(0)
            }
        }
        return id
    }

    fun removeRoot(rootId: Long) {
        writableDatabase.delete("media", "root_id=?", arrayOf(rootId.toString()))
        writableDatabase.delete("roots", "id=?", arrayOf(rootId.toString()))
    }

    fun setRootEnabled(rootId: Long, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("roots", cv, "id=?", arrayOf(rootId.toString()))
    }

    fun renameRoot(rootId: Long, label: String) {
        val cv = ContentValues().apply { put("label", label) }
        writableDatabase.update("roots", cv, "id=?", arrayOf(rootId.toString()))
    }

    // ---------------------------------------------------------------- scansione

    /** uri -> dati già noti, per evitare di rileggere EXIF di file non modificati. */
    fun knownFiles(rootId: Long): HashMap<String, KnownFile> {
        val map = HashMap<String, KnownFile>()
        readableDatabase.query(
            "media", arrayOf("uri", "modified", "size", "date_taken", "date_source"),
            "root_id=?", arrayOf(rootId.toString()), null, null, null
        ).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = KnownFile(
                    modified = c.getLong(1),
                    size = c.getLong(2),
                    dateTaken = c.getLong(3),
                    dateSource = runCatching { DateSource.valueOf(c.getString(4)) }.getOrDefault(DateSource.MODIFIED)
                )
            }
        }
        return map
    }

    fun insertBatch(files: List<ScannedFile>, scanToken: Long) {
        if (files.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO media
                (root_id, uri, doc_id, parent_doc_id, tree_uri, path, name, mime, size, modified,
                 date_taken, date_source, type, bucket_key, bucket_name, bucket_path, hidden, scan_token)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """.trimIndent()
            )
            for (f in files) {
                stmt.clearBindings()
                stmt.bindLong(1, f.rootId)
                stmt.bindString(2, f.uri)
                f.docId?.let { stmt.bindString(3, it) }
                f.parentDocId?.let { stmt.bindString(4, it) }
                f.treeUri?.let { stmt.bindString(5, it) }
                f.path?.let { stmt.bindString(6, it) }
                stmt.bindString(7, f.name)
                stmt.bindString(8, f.mime)
                stmt.bindLong(9, f.size)
                stmt.bindLong(10, f.modified)
                stmt.bindLong(11, f.dateTaken)
                stmt.bindString(12, f.dateSource.name)
                stmt.bindString(13, f.type.name)
                stmt.bindString(14, f.bucketKey)
                stmt.bindString(15, f.bucketName)
                stmt.bindString(16, f.bucketPath)
                stmt.bindLong(17, if (f.hidden) 1 else 0)
                stmt.bindLong(18, scanToken)
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Rimuove dall'indice i file non più presenti nella cartella. */
    fun purgeStale(rootId: Long, scanToken: Long): Int =
        writableDatabase.delete("media", "root_id=? AND scan_token<>?", arrayOf(rootId.toString(), scanToken.toString()))

    fun clearRoot(rootId: Long) {
        writableDatabase.delete("media", "root_id=?", arrayOf(rootId.toString()))
    }

    // ---------------------------------------------------------------- lettura

    fun loadAll(filter: MediaFilter = MediaFilter()): List<MediaItem> {
        val where = StringBuilder("1=1")
        val args = ArrayList<String>()
        filter.rootId?.let { where.append(" AND root_id=?"); args += it.toString() }
        filter.bucketKey?.let { where.append(" AND bucket_key=?"); args += it }
        filter.type?.let { where.append(" AND type=?"); args += it.name }
        if (filter.onlyHidden) where.append(" AND hidden=1")
        if (filter.query.isNotBlank()) {
            where.append(" AND (name LIKE ? OR bucket_name LIKE ?)")
            val q = "%${filter.query}%"
            args += q; args += q
        }
        val out = ArrayList<MediaItem>()
        readableDatabase.query(
            "media", null, where.toString(), args.toTypedArray(),
            null, null, "date_taken DESC, id DESC"
        ).use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iUri = c.getColumnIndexOrThrow("uri")
            val iDoc = c.getColumnIndexOrThrow("doc_id")
            val iParent = c.getColumnIndexOrThrow("parent_doc_id")
            val iTree = c.getColumnIndexOrThrow("tree_uri")
            val iPath = c.getColumnIndexOrThrow("path")
            val iName = c.getColumnIndexOrThrow("name")
            val iMime = c.getColumnIndexOrThrow("mime")
            val iSize = c.getColumnIndexOrThrow("size")
            val iMod = c.getColumnIndexOrThrow("modified")
            val iDate = c.getColumnIndexOrThrow("date_taken")
            val iSrc = c.getColumnIndexOrThrow("date_source")
            val iType = c.getColumnIndexOrThrow("type")
            val iBk = c.getColumnIndexOrThrow("bucket_key")
            val iBn = c.getColumnIndexOrThrow("bucket_name")
            val iRoot = c.getColumnIndexOrThrow("root_id")
            val iHidden = c.getColumnIndexOrThrow("hidden")
            while (c.moveToNext()) {
                out += MediaItem(
                    id = c.getLong(iId),
                    uri = Uri.parse(c.getString(iUri)),
                    name = c.getString(iName),
                    mime = c.getString(iMime),
                    size = c.getLong(iSize),
                    modified = c.getLong(iMod),
                    dateTaken = c.getLong(iDate),
                    dateSource = runCatching { DateSource.valueOf(c.getString(iSrc)) }.getOrDefault(DateSource.MODIFIED),
                    type = if (c.getString(iType) == MediaType.VIDEO.name) MediaType.VIDEO else MediaType.IMAGE,
                    bucketKey = c.getString(iBk),
                    bucketName = c.getString(iBn),
                    rootId = c.getLong(iRoot),
                    path = c.getString(iPath),
                    docId = c.getString(iDoc),
                    parentDocId = c.getString(iParent),
                    treeUri = c.getString(iTree),
                    hidden = c.getInt(iHidden) == 1
                )
            }
        }
        return out
    }

    /** Elenco cartelle calcolato in SQL: una sola query, con copertina e conteggi. */
    fun bucketsAggregated(includeHidden: Boolean): List<Bucket> {
        val where = if (includeHidden) "" else "WHERE hidden=0 "
        val sql = """
            SELECT bucket_key, bucket_name, bucket_path, root_id, hidden,
                   COUNT(*) AS cnt, MAX(date_taken) AS newest,
                   id, uri, name, mime, size, modified, date_source, type, doc_id, parent_doc_id, tree_uri, path
            FROM media $where
            GROUP BY bucket_key
            ORDER BY newest DESC
        """.trimIndent()
        val out = ArrayList<Bucket>()
        readableDatabase.rawQuery(sql, null).use { c ->
            while (c.moveToNext()) {
                val hidden = c.getInt(4) == 1
                val cover = MediaItem(
                    id = c.getLong(7),
                    uri = Uri.parse(c.getString(8)),
                    name = c.getString(9),
                    mime = c.getString(10),
                    size = c.getLong(11),
                    modified = c.getLong(12),
                    dateTaken = c.getLong(6),
                    dateSource = runCatching { DateSource.valueOf(c.getString(13)) }.getOrDefault(DateSource.MODIFIED),
                    type = if (c.getString(14) == MediaType.VIDEO.name) MediaType.VIDEO else MediaType.IMAGE,
                    bucketKey = c.getString(0),
                    bucketName = c.getString(1),
                    rootId = c.getLong(3),
                    path = c.getString(18),
                    docId = c.getString(15),
                    parentDocId = c.getString(16),
                    treeUri = c.getString(17),
                    hidden = hidden
                )
                out += Bucket(
                    key = c.getString(0),
                    name = c.getString(1),
                    path = c.getString(2),
                    count = c.getInt(5),
                    hidden = hidden,
                    rootId = c.getLong(3),
                    cover = cover,
                    newest = c.getLong(6)
                )
            }
        }
        return out
    }

    fun count(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM media", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }


    // ---------------------------------------------------------------- cestino

    /** Riga da inserire nel cestino: posizione attuale + posizione di origine. */
    data class TrashRow(
        val rootId: Long,
        val originUri: String,
        val originPath: String?,
        val originParentDocId: String?,
        val originTreeUri: String?,
        val originParentPath: String?,
        val originFolder: String,
        val current: ScannedFile,
        val deletedAt: Long
    )

    fun insertTrash(rows: List<TrashRow>) {
        if (rows.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (r in rows) {
                val cv = ContentValues().apply {
                    put("root_id", r.rootId)
                    put("origin_uri", r.originUri)
                    put("origin_path", r.originPath)
                    put("origin_parent_doc_id", r.originParentDocId)
                    put("origin_tree_uri", r.originTreeUri)
                    put("origin_parent_path", r.originParentPath)
                    put("origin_folder", r.originFolder)
                    put("cur_uri", r.current.uri)
                    put("cur_doc_id", r.current.docId)
                    put("cur_parent_doc_id", r.current.parentDocId)
                    put("cur_tree_uri", r.current.treeUri)
                    put("cur_path", r.current.path)
                    put("name", r.current.name)
                    put("mime", r.current.mime)
                    put("size", r.current.size)
                    put("modified", r.current.modified)
                    put("date_taken", r.current.dateTaken)
                    put("date_source", r.current.dateSource.name)
                    put("type", r.current.type.name)
                    put("hidden", if (r.current.hidden) 1 else 0)
                    put("deleted_at", r.deletedAt)
                }
                db.insertWithOnConflict("trash", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun trashEntries(): List<TrashEntry> {
        val out = ArrayList<TrashEntry>()
        readableDatabase.query("trash", null, null, null, null, null, "deleted_at DESC, id DESC").use { c ->
            val iId = c.getColumnIndexOrThrow("id")
            val iRoot = c.getColumnIndexOrThrow("root_id")
            val iOrigUri = c.getColumnIndexOrThrow("origin_uri")
            val iOrigParentDoc = c.getColumnIndexOrThrow("origin_parent_doc_id")
            val iOrigTree = c.getColumnIndexOrThrow("origin_tree_uri")
            val iOrigParentPath = c.getColumnIndexOrThrow("origin_parent_path")
            val iOrigFolder = c.getColumnIndexOrThrow("origin_folder")
            val iCurUri = c.getColumnIndexOrThrow("cur_uri")
            val iCurDoc = c.getColumnIndexOrThrow("cur_doc_id")
            val iCurParent = c.getColumnIndexOrThrow("cur_parent_doc_id")
            val iCurTree = c.getColumnIndexOrThrow("cur_tree_uri")
            val iCurPath = c.getColumnIndexOrThrow("cur_path")
            val iName = c.getColumnIndexOrThrow("name")
            val iMime = c.getColumnIndexOrThrow("mime")
            val iSize = c.getColumnIndexOrThrow("size")
            val iMod = c.getColumnIndexOrThrow("modified")
            val iDate = c.getColumnIndexOrThrow("date_taken")
            val iSrc = c.getColumnIndexOrThrow("date_source")
            val iType = c.getColumnIndexOrThrow("type")
            val iHidden = c.getColumnIndexOrThrow("hidden")
            val iDeleted = c.getColumnIndexOrThrow("deleted_at")
            while (c.moveToNext()) {
                val id = c.getLong(iId)
                val item = MediaItem(
                    id = -id,
                    uri = Uri.parse(c.getString(iCurUri)),
                    name = c.getString(iName),
                    mime = c.getString(iMime),
                    size = c.getLong(iSize),
                    modified = c.getLong(iMod),
                    dateTaken = c.getLong(iDate),
                    dateSource = runCatching { DateSource.valueOf(c.getString(iSrc)) }.getOrDefault(DateSource.MODIFIED),
                    type = if (c.getString(iType) == MediaType.VIDEO.name) MediaType.VIDEO else MediaType.IMAGE,
                    bucketKey = "trash",
                    bucketName = c.getString(iOrigFolder),
                    rootId = c.getLong(iRoot),
                    path = c.getString(iCurPath),
                    docId = c.getString(iCurDoc),
                    parentDocId = c.getString(iCurParent),
                    treeUri = c.getString(iCurTree),
                    hidden = c.getInt(iHidden) == 1
                )
                out += TrashEntry(
                    id = id,
                    item = item,
                    originUri = c.getString(iOrigUri),
                    originFolder = c.getString(iOrigFolder),
                    originParentDocId = c.getString(iOrigParentDoc),
                    originTreeUri = c.getString(iOrigTree),
                    originParentPath = c.getString(iOrigParentPath),
                    deletedAt = c.getLong(iDeleted)
                )
            }
        }
        return out
    }

    fun trashCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM trash", null).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }

    fun trashSize(): Long =
        readableDatabase.rawQuery("SELECT IFNULL(SUM(size), 0) FROM trash", null).use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        }

    fun deleteTrashRows(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement("DELETE FROM trash WHERE id=?")
            for (id in ids) {
                stmt.clearBindings(); stmt.bindLong(1, id); stmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
    // ---------------------------------------------------------------- aggiornamenti puntuali

    fun deleteByUri(uri: String) {
        writableDatabase.delete("media", "uri=?", arrayOf(uri))
    }

    fun deleteByUris(uris: Collection<String>) {
        if (uris.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val stmt = db.compileStatement("DELETE FROM media WHERE uri=?")
            for (u in uris) {
                stmt.clearBindings(); stmt.bindString(1, u); stmt.executeUpdateDelete()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun insertOrReplace(files: List<ScannedFile>) = insertBatch(files, System.currentTimeMillis())

    fun renameInIndex(oldUri: String, newUri: String, newName: String) {
        val cv = ContentValues().apply {
            put("uri", newUri)
            put("name", newName)
        }
        writableDatabase.update("media", cv, "uri=?", arrayOf(oldUri))
    }

    // ------------------------------------------- importazione da WhatsApp

    /** Una riga della memoria di importazione. choice: -1 non scelto, 0 scarta, 1 copia. */
    data class ImportRow(
        val uri: String,
        val name: String,
        val size: Long,
        val modified: Long,
        val contentHash: String?,
        val phash: Long,
        val score: Int,
        val reason: String?,
        val suggested: Boolean,
        val choice: Int = -1,
        val importedAt: Long = 0L,
        val dest: String? = null,
        /** miniatura in scala di grigi, esadecimale */
        val thumb: String? = null
    ) {
        val alreadyImported: Boolean get() = importedAt > 0L
    }

    private fun readImportRow(c: android.database.Cursor) = ImportRow(
        uri = c.getString(0),
        name = c.getString(1),
        size = c.getLong(2),
        modified = c.getLong(3),
        contentHash = c.getString(4),
        phash = c.getLong(5),
        score = c.getInt(6),
        reason = c.getString(7),
        suggested = c.getInt(8) == 1,
        choice = c.getInt(9),
        importedAt = c.getLong(10),
        dest = c.getString(11),
        thumb = c.getString(12)
    )

    private val importColumns = arrayOf(
        "uri", "name", "size", "modified", "content_hash", "phash",
        "score", "reason", "suggested", "choice", "imported_at", "dest", "thumb"
    )

    /** Tutto quello che si sa gia', indicizzato per uri. */
    fun importRows(): HashMap<String, ImportRow> {
        val out = HashMap<String, ImportRow>()
        readableDatabase.query("wa_import", importColumns, null, null, null, null, null)
            .use { c -> while (c.moveToNext()) { val r = readImportRow(c); out[r.uri] = r } }
        return out
    }

    /** Impronte di quello che e' gia' stato copiato: serve a non rifarlo. */
    fun importedFingerprints(): List<ImportRow> {
        val out = ArrayList<ImportRow>()
        readableDatabase.query(
            "wa_import", importColumns, "imported_at>0", null, null, null, null
        ).use { c -> while (c.moveToNext()) out += readImportRow(c) }
        return out
    }

    fun upsertImports(rows: List<ImportRow>) {
        if (rows.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (r in rows) {
                val cv = ContentValues().apply {
                    put("uri", r.uri)
                    put("name", r.name)
                    put("size", r.size)
                    put("modified", r.modified)
                    put("content_hash", r.contentHash)
                    put("phash", r.phash)
                    put("score", r.score)
                    put("reason", r.reason)
                    put("suggested", if (r.suggested) 1 else 0)
                    put("choice", r.choice)
                    put("imported_at", r.importedAt)
                    put("dest", r.dest)
                    put("thumb", r.thumb)
                }
                db.insertWithOnConflict("wa_import", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setImportChoice(uri: String, choice: Int) {
        val cv = ContentValues().apply { put("choice", choice) }
        writableDatabase.update("wa_import", cv, "uri=?", arrayOf(uri))
    }

    /** Segna come copiate: da qui in poi non verranno piu' proposte. */
    fun markImported(uris: Collection<String>, dest: String, at: Long) {
        if (uris.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            val cv = ContentValues().apply {
                put("imported_at", at)
                put("dest", dest)
            }
            for (u in uris) db.update("wa_import", cv, "uri=?", arrayOf(u))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun importedCount(): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM wa_import WHERE imported_at>0", null)
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** Dimentica le copie fatte: la prossima volta vengono riproposte tutte. */
    fun forgetImports() {
        writableDatabase.delete("wa_import", null, null)
    }
}
