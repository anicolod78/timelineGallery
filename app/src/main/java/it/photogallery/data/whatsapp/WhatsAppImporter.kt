package it.photogallery.data.whatsapp

import android.content.Context
import it.photogallery.data.Destination
import it.photogallery.data.FileOps
import it.photogallery.data.GalleryDb
import it.photogallery.data.OpResult
import it.photogallery.model.MediaItem
import it.photogallery.model.MediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/** Esito proposto per una singola immagine. */
enum class ImportState {
    DA_COPIARE,
    SCARTATA,
    GIA_COPIATA,
    DOPPIONE
}

data class ImportCandidate(
    val item: MediaItem,
    val state: ImportState,
    val score: Int,
    /** perche' il filtro ha deciso cosi' */
    val reason: String,
    /** dettaglio aggiuntivo, es. di quale file e' doppione */
    val note: String? = null,
    /** true se la decisione l'ha presa l'utente a mano */
    val manual: Boolean = false
) {
    val selected: Boolean get() = state == ImportState.DA_COPIARE

    /** Doppioni e file gia' copiati non si possono forzare: sarebbero copie inutili. */
    val locked: Boolean get() = state == ImportState.GIA_COPIATA || state == ImportState.DOPPIONE
}

data class ImportProgress(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0
)

/**
 * Copia nella galleria principale le foto ricevute da WhatsApp, lasciando fuori
 * meme e cartoline di auguri, e senza mai creare doppioni.
 *
 * I doppioni vengono esclusi a tre livelli:
 *  1. file gia' copiati in passato, ricordati nell'indice anche se poi li hai spostati;
 *  2. file gia' presenti altrove nella galleria con lo stesso nome e dimensione;
 *  3. la stessa immagine ricevuta piu' volte, riconosciuta anche se ricompressa
 *     (le cartoline inoltrate cambiano byte a ogni giro, ma non aspetto).
 */
class WhatsAppImporter(
    private val context: Context,
    private val db: GalleryDb,
    private val fileOps: FileOps
) {

    companion object {
        /** Motivo registrato quando l'immagine non si riesce proprio ad aprire. */
        const val NON_LEGGIBILE = "non si riesce a leggere l'immagine"

        /** Cartelle di WhatsApp che contengono roba da non importare mai. */
        private val EXCLUDED = listOf(
            "sticker", "animated gifs", "profile photos", ".statuses", "wallpaper",
            "voice notes", "audio", "documents", "wallpapers", ".trash"
        )

        /** Riconosce una cartella media di WhatsApp (anche Business). */
        fun isWhatsAppMedia(item: MediaItem, includeVideo: Boolean): Boolean {
            val p = (item.path ?: item.bucketKey).lowercase()
            if (!p.contains("whatsapp")) return false
            if (EXCLUDED.any { p.contains(it) }) return false
            val isImages = p.contains("whatsapp images")
            val isVideo = p.contains("whatsapp video")
            if (isImages && item.type == MediaType.IMAGE) return true
            return includeVideo && isVideo && item.type == MediaType.VIDEO
        }

        /** Le immagini che hai inviato tu stanno in una sottocartella "Sent". */
        fun isSent(item: MediaItem): Boolean {
            val p = (item.path ?: item.bucketKey).lowercase()
            return p.contains("/sent/") || p.contains("sent/")
        }

        /** Chiave usata per riconoscere lo stesso file gia' presente in galleria. */
        private fun nameSizeKey(name: String, size: Long) = "${name.lowercase()}|$size"
    }

    private val probe = ImageProbe(context)

    fun candidates(all: List<MediaItem>, includeVideo: Boolean): List<MediaItem> =
        all.filter { isWhatsAppMedia(it, includeVideo) }

    /**
     * Esamina le immagini e propone cosa copiare. Le misure gia' fatte vengono riusate
     * dall'indice: la seconda volta la schermata si apre subito.
     */
    suspend fun analyze(
        all: List<MediaItem>,
        strictness: ImportStrictness,
        includeVideo: Boolean,
        onProgress: suspend (Int, Int) -> Unit = { _, _ -> }
    ): List<ImportCandidate> = withContext(Dispatchers.IO) {
        val waItems = candidates(all, includeVideo).sortedByDescending { it.dateTaken }
        if (waItems.isEmpty()) return@withContext emptyList()

        val cache = db.importRows()

        // --- fase 1: misure, in parallelo, riusando quelle gia' fatte ---------
        val measured = HashMap<String, GalleryDb.ImportRow>(waItems.size)
        var processed = 0
        for (chunk in waItems.chunked(24)) {
            val rows = coroutineScope {
                chunk.map { item ->
                    async { measureOne(item, cache) }
                }.map { it.await() }
            }
            for (r in rows) if (r != null) measured[r.uri] = r
            processed += chunk.size
            onProgress(processed, waItems.size)
        }
        // si memorizza solo quello che e' stato misurato davvero
        db.upsertImports(
            measured.values.filter { it.reason != NON_LEGGIBILE && cache[it.uri] != it }
        )

        // --- fase 2: decisione, in sequenza, perche' la dedup dipende dall'ordine ---
        val galleryKeys = HashSet<String>()
        for (m in all) {
            if (isWhatsAppMedia(m, includeVideo = true)) continue
            galleryKeys += nameSizeKey(m.name, m.size)
        }

        val seenHash = HashMap<String, String>()
        val seenThumb = ArrayList<Pair<IntArray, String>>()
        for (done in db.importedFingerprints()) {
            done.contentHash?.takeIf { it.isNotEmpty() }?.let { seenHash[it] = done.name }
            val t = PerceptualHash.decode(done.thumb)
            if (t.isNotEmpty()) seenThumb += t to done.name
        }

        val out = ArrayList<ImportCandidate>(waItems.size)
        for (item in waItems) {
            val row = measured[item.uri.toString()]
            val cached = cache[item.uri.toString()]
            val score = row?.score ?: 0
            val reason = row?.reason.orEmpty()

            // 1. gia' copiata in passato
            if (cached?.alreadyImported == true) {
                out += ImportCandidate(item, ImportState.GIA_COPIATA, score, "copiata in precedenza")
                continue
            }

            // 2. gia' presente in galleria con lo stesso nome e peso
            if (nameSizeKey(item.name, item.size) in galleryKeys) {
                out += ImportCandidate(
                    item, ImportState.DOPPIONE, score,
                    "c'e' gia' un file uguale nella galleria", item.name
                )
                continue
            }

            // 3. doppione fra le immagini di WhatsApp stesse
            val hash = row?.contentHash
            if (!hash.isNullOrEmpty() && seenHash.containsKey(hash)) {
                out += ImportCandidate(
                    item, ImportState.DOPPIONE, score,
                    "identica a un'altra immagine", seenHash[hash]
                )
                continue
            }
            val thumb = PerceptualHash.decode(row?.thumb)
            val simile = if (thumb.isEmpty()) null
                else seenThumb.firstOrNull { PerceptualHash.sameImage(it.first, thumb) }
            if (simile != null) {
                out += ImportCandidate(
                    item, ImportState.DOPPIONE, score,
                    "stessa immagine, ricompressa", simile.second
                )
                continue
            }

            if (!hash.isNullOrEmpty()) seenHash[hash] = item.name
            if (thumb.isNotEmpty()) seenThumb += thumb to item.name

            // 4. scelta fatta a mano in precedenza: comanda sul filtro
            val choice = cached?.choice ?: -1
            if (choice == 1) {
                out += ImportCandidate(item, ImportState.DA_COPIARE, score, "scelta tua", manual = true)
                continue
            }
            if (choice == 0) {
                out += ImportCandidate(item, ImportState.SCARTATA, score, "scartata da te", manual = true)
                continue
            }

            // 5. il filtro
            val keep = item.type == MediaType.VIDEO || score < strictness.threshold
            out += if (keep) {
                val motivo = if (reason == NON_LEGGIBILE) NON_LEGGIBILE else "sembra una foto"
                ImportCandidate(item, ImportState.DA_COPIARE, score, motivo)
            } else {
                ImportCandidate(item, ImportState.SCARTATA, score, reason.ifEmpty { "sembra una grafica" })
            }
        }
        out
    }

    /** Misura una singola immagine, riusando l'analisi gia' in archivio se e' ancora valida. */
    private fun measureOne(item: MediaItem, cache: Map<String, GalleryDb.ImportRow>): GalleryDb.ImportRow? {
        val uri = item.uri.toString()
        val old = cache[uri]
        // un'analisi fallita non vale come risultato: si riprova, altrimenti l'errore
        // resterebbe appiccicato al file per sempre
        // e serve anche la miniatura: senza, il controllo sui quasi-doppioni non puo' lavorare
        val completa = item.type == MediaType.VIDEO || !old?.thumb.isNullOrEmpty()
        val valida = old != null && old.size == item.size && old.modified == item.modified &&
            old.reason != NON_LEGGIBILE && completa
        if (valida) return old

        if (item.type == MediaType.VIDEO) {
            // i video non vengono giudicati dal filtro: si controlla solo che non siano doppi
            return GalleryDb.ImportRow(
                uri = uri, name = item.name, size = item.size, modified = item.modified,
                contentHash = null, phash = 0L, score = 0, reason = null, suggested = true,
                choice = old?.choice ?: -1, importedAt = old?.importedAt ?: 0L, dest = old?.dest
            )
        }

        val p = probe.probe(item, isSent(item)) ?: return GalleryDb.ImportRow(
            uri = uri, name = item.name, size = item.size, modified = item.modified,
            contentHash = null, phash = 0L, score = 0,
            reason = NON_LEGGIBILE, suggested = true,
            choice = old?.choice ?: -1, importedAt = old?.importedAt ?: 0L, dest = old?.dest
        )

        val j = ImportClassifier.judge(p.facts, ImportStrictness.NORMALE)
        return GalleryDb.ImportRow(
            uri = uri, name = item.name, size = item.size, modified = item.modified,
            contentHash = p.contentHash, phash = p.perceptualHash, score = j.score,
            reason = j.reasonDiscard, suggested = j.keep,
            choice = old?.choice ?: -1, importedAt = old?.importedAt ?: 0L, dest = old?.dest,
            thumb = PerceptualHash.encode(p.thumb)
        )
    }

    /** Ricorda la scelta fatta a mano, cosi' resta valida anche dopo una nuova analisi. */
    fun remember(item: MediaItem, copy: Boolean) {
        db.setImportChoice(item.uri.toString(), if (copy) 1 else 0)
    }

    /**
     * Copia davvero. Vengono segnati come importati solo i file copiati con successo,
     * cosi' un errore a meta' strada non fa sparire il resto dalla prossima proposta.
     */
    suspend fun copyToGallery(
        items: List<MediaItem>,
        dest: Destination,
        organizeByDate: Boolean,
        pattern: String,
        onProgress: suspend (Int, Int) -> Unit = { _, _ -> }
    ): OpResult {
        if (items.isEmpty()) return OpResult(0, 0, "niente da copiare")
        val result = if (organizeByDate) {
            fileOps.organizeByDate(items, dest, pattern, copyInstead = true, onProgress = onProgress)
        } else {
            fileOps.copy(items, dest).also { onProgress(items.size, items.size) }
        }
        if (result.doneUris.isNotEmpty()) {
            db.markImported(result.doneUris, dest.label, System.currentTimeMillis())
        }
        return result
    }

    fun importedCount(): Int = db.importedCount()

    /** Dimentica le copie fatte: utile se hai svuotato la cartella di destinazione. */
    fun forgetHistory() = db.forgetImports()
}
