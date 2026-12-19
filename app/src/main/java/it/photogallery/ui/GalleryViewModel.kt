package it.photogallery.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.photogallery.data.Destination
import it.photogallery.data.GalleryRepository
import it.photogallery.data.whatsapp.ImportCandidate
import it.photogallery.data.whatsapp.ImportProgress
import it.photogallery.data.whatsapp.ImportState
import it.photogallery.data.whatsapp.ImportStrictness
import it.photogallery.model.Bucket
import it.photogallery.model.GroupMode
import it.photogallery.model.MediaFilter
import it.photogallery.model.MediaItem
import it.photogallery.model.MediaType
import it.photogallery.model.ScanProgress
import it.photogallery.model.StorageRoot
import it.photogallery.model.Timeline
import it.photogallery.model.TrashEntry
import it.photogallery.util.Plurals
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Screen { TIMELINE, FOLDERS, SETTINGS, TRASH, IMPORT_WA }

/** Cosa mostrare nella schermata di importazione. */
enum class ImportShow(val label: String) {
    DA_COPIARE("Da copiare"),
    SCARTATE("Scartate"),
    DOPPIE("Gia' presenti"),
    TUTTE("Tutte")
}

data class UiState(
    val loading: Boolean = true,
    val screen: Screen = Screen.TIMELINE,
    val items: List<MediaItem> = emptyList(),
    val timeline: Timeline = Timeline(),
    val buckets: List<Bucket> = emptyList(),
    val roots: List<StorageRoot> = emptyList(),
    val filter: MediaFilter = MediaFilter(),
    val groupMode: GroupMode = GroupMode.MONTH,
    val columns: Int = 3,
    val scan: ScanProgress = ScanProgress(),
    val selection: Set<Long> = emptySet(),
    val busy: String? = null,
    val message: String? = null,
    val showHidden: Boolean = true,
    val viewerIndex: Int? = null,
    val searchOpen: Boolean = false,
    val trash: List<TrashEntry> = emptyList(),
    val trashSelection: Set<Long> = emptySet(),
    val useTrash: Boolean = true,
    val importCandidates: List<ImportCandidate> = emptyList(),
    val importProgress: ImportProgress = ImportProgress(),
    val importStrictness: ImportStrictness = ImportStrictness.NORMALE,
    val importIncludeVideo: Boolean = false,
    val importOrganize: Boolean = true,
    val importDest: Destination? = null,
    val importShow: ImportShow = ImportShow.DA_COPIARE,
    val importedTotal: Int = 0
) {
    val selectionMode: Boolean get() = selection.isNotEmpty()
    val needsSetup: Boolean get() = roots.isEmpty()
    val selectedItems: List<MediaItem> get() = items.filter { it.id in selection }
    val selectedTrash: List<TrashEntry> get() = trash.filter { it.id in trashSelection }

    val importToCopy: List<MediaItem> get() = importCandidates.filter { it.selected }.map { it.item }
    val importDiscarded: Int get() = importCandidates.count { it.state == ImportState.SCARTATA }
    val importDuplicates: Int
        get() = importCandidates.count {
            it.state == ImportState.DOPPIONE || it.state == ImportState.GIA_COPIATA
        }

    val importVisible: List<ImportCandidate>
        get() = when (importShow) {
            ImportShow.TUTTE -> importCandidates
            ImportShow.DA_COPIARE -> importCandidates.filter { it.state == ImportState.DA_COPIARE }
            ImportShow.SCARTATE -> importCandidates.filter { it.state == ImportState.SCARTATA }
            ImportShow.DOPPIE -> importCandidates.filter {
                it.state == ImportState.DOPPIONE || it.state == ImportState.GIA_COPIATA
            }
        }
}

class GalleryViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = GalleryRepository(app)
    private val prefs = repo.prefs

    private val _state = MutableStateFlow(
        UiState(
            groupMode = prefs.groupMode,
            columns = prefs.columns,
            showHidden = prefs.showHidden,
            useTrash = prefs.useTrash,
            importStrictness = prefs.importStrictness,
            importIncludeVideo = prefs.importIncludeVideo,
            importOrganize = prefs.importOrganize
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var scanJob: Job? = null

    init {
        refresh(startScan = prefs.scanOnStart)
        viewModelScope.launch {
            val purged = repo.purgeOldTrash()
            if (purged > 0) {
                _state.update { it.copy(message = "Cestino: eliminati $purged file vecchi") }
                reload()
            }
        }
    }

    // -------------------------------------------------------------- caricamento

    fun refresh(startScan: Boolean = false) {
        viewModelScope.launch {
            val roots = repo.roots()
            _state.update { it.copy(roots = roots, loading = true) }
            reload()
            if (startScan && roots.isNotEmpty()) rescan()
        }
    }

    private suspend fun reload() {
        val st = _state.value
        val items = repo.load(st.filter)
        val timeline = repo.buildTimeline(items, st.groupMode)
        val buckets = repo.buckets()
        val trash = repo.trash()
        _state.update {
            it.copy(
                items = items,
                timeline = timeline,
                buckets = buckets,
                trash = trash,
                loading = false,
                importedTotal = repo.importer.importedCount(),
                selection = it.selection.intersect(items.map { m -> m.id }.toSet()),
                trashSelection = it.trashSelection.intersect(trash.map { t -> t.id }.toSet())
            )
        }
    }

    fun rescan() {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            try {
                repo.scan { progress ->
                    _state.update { it.copy(scan = progress) }
                }
            } catch (t: Throwable) {
                _state.update { it.copy(message = "Scansione interrotta: ${t.message}") }
            } finally {
                _state.update { it.copy(scan = ScanProgress()) }
                reload()
            }
        }
    }

    fun cancelScan() {
        scanJob?.cancel()
    }

    // ----------------------------------------------------------------- sorgenti

    fun addSafRoot(uri: Uri) {
        viewModelScope.launch {
            val root = repo.addSafRoot(uri)
            if (root == null) {
                _state.update { it.copy(message = "Impossibile usare questa cartella") }
            } else {
                _state.update { it.copy(roots = repo.roots(), message = "Cartella aggiunta: ${root.label}") }
                rescan()
            }
        }
    }

    fun addFileRoot(path: String, label: String? = null) {
        viewModelScope.launch {
            val root = repo.addFileRoot(path, label)
            if (root == null) {
                _state.update { it.copy(message = "Cartella non accessibile") }
            } else {
                _state.update { it.copy(roots = repo.roots(), message = "Cartella aggiunta: ${root.label}") }
                rescan()
            }
        }
    }

    fun removeRoot(rootId: Long) {
        viewModelScope.launch {
            repo.removeRoot(rootId)
            _state.update { it.copy(roots = repo.roots()) }
            reload()
        }
    }

    fun setRootEnabled(rootId: Long, enabled: Boolean) {
        viewModelScope.launch {
            repo.setRootEnabled(rootId, enabled)
            _state.update { it.copy(roots = repo.roots()) }
            reload()
        }
    }

    // ------------------------------------------------------------------- vista

    fun setScreen(screen: Screen) = _state.update { it.copy(screen = screen) }

    fun setGroupMode(mode: GroupMode) {
        prefs.groupMode = mode
        viewModelScope.launch {
            _state.update { it.copy(groupMode = mode) }
            reload()
        }
    }

    fun setColumns(n: Int) {
        prefs.columns = n
        _state.update { it.copy(columns = prefs.columns) }
    }

    fun setShowHidden(show: Boolean) {
        prefs.showHidden = show
        viewModelScope.launch {
            _state.update { it.copy(showHidden = show) }
            reload()
        }
    }

    fun openBucket(bucketKey: String?) {
        viewModelScope.launch {
            _state.update { it.copy(filter = it.filter.copy(bucketKey = bucketKey), screen = Screen.TIMELINE) }
            reload()
        }
    }

    fun setTypeFilter(type: MediaType?) {
        viewModelScope.launch {
            _state.update { it.copy(filter = it.filter.copy(type = type)) }
            reload()
        }
    }

    fun setOnlyHidden(only: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(filter = it.filter.copy(onlyHidden = only)) }
            reload()
        }
    }

    fun setQuery(q: String) {
        viewModelScope.launch {
            _state.update { it.copy(filter = it.filter.copy(query = q)) }
            reload()
        }
    }

    fun setSearchOpen(open: Boolean) {
        _state.update { it.copy(searchOpen = open) }
        if (!open) setQuery("")
    }

    fun clearFilters() {
        viewModelScope.launch {
            _state.update { it.copy(filter = MediaFilter()) }
            reload()
        }
    }

    // --------------------------------------------------------------- selezione

    fun toggleSelection(item: MediaItem) {
        _state.update {
            val s = it.selection.toMutableSet()
            if (!s.add(item.id)) s.remove(item.id)
            it.copy(selection = s)
        }
    }

    fun selectRange(indexes: IntRange) {
        _state.update {
            val ids = it.items.slice(indexes.first.coerceAtLeast(0)..indexes.last.coerceAtMost(it.items.size - 1))
                .map { m -> m.id }
            val s = it.selection.toMutableSet()
            if (ids.all { id -> id in s }) s.removeAll(ids.toSet()) else s.addAll(ids)
            it.copy(selection = s)
        }
    }

    fun selectAll() = _state.update { it.copy(selection = it.items.map { m -> m.id }.toSet()) }
    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    fun openViewer(index: Int) = _state.update { it.copy(viewerIndex = index) }
    fun closeViewer() = _state.update { it.copy(viewerIndex = null) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    // -------------------------------------------------------------- operazioni

    fun move(items: List<MediaItem>, dest: Destination) = runOp("Spostamento in corso...") {
        val r = repo.fileOps.move(items, dest)
        Plurals.fileAgg(r.done, "spostato", "spostati") + " in ${dest.label}" +
            if (r.failed > 0) " (${r.failed} non riusciti)" else ""
    }

    fun copy(items: List<MediaItem>, dest: Destination) = runOp("Copia in corso...") {
        val r = repo.fileOps.copy(items, dest)
        Plurals.fileAgg(r.done, "copiato", "copiati") + " in ${dest.label}" +
            if (r.failed > 0) " (${r.failed} non riusciti)" else ""
    }

    fun organize(items: List<MediaItem>, dest: Destination, copyInstead: Boolean) =
        runOp("Riordino per data...") {
            val r = repo.fileOps.organizeByDate(items, dest, prefs.organizePattern, copyInstead) { done, total ->
                _state.update { it.copy(busy = "Riordino $done / $total") }
            }
            Plurals.fileAgg(r.done, "riordinato", "riordinati") + " in ${dest.label}" +
                if (r.failed > 0) " (${r.failed} non riusciti)" else ""
        }

    /** Elimina: nel cestino se abilitato, altrimenti definitivamente. */
    fun delete(items: List<MediaItem>) =
        if (prefs.useTrash) {
            runOp("Spostamento nel cestino...") {
                val r = repo.moveToTrash(items)
                Plurals.fileAgg(r.done, "spostato", "spostati") + " nel cestino" +
                    if (r.failed > 0) " (${r.failed} non riusciti)" else ""
            }
        } else {
            runOp("Eliminazione...") {
                val r = repo.fileOps.delete(items)
                Plurals.fileAgg(r.done, "eliminato", "eliminati") + if (r.failed > 0) " (${r.failed} non riusciti)" else ""
            }
        }

    fun deleteForever(items: List<MediaItem>) = runOp("Eliminazione definitiva...") {
        val r = repo.fileOps.delete(items)
        Plurals.fileAgg(r.done, "eliminato", "eliminati") + if (r.failed > 0) " (${r.failed} non riusciti)" else ""
    }

    // ------------------------------------------------------------- cestino

    fun toggleTrashSelection(entry: TrashEntry) {
        _state.update {
            val s = it.trashSelection.toMutableSet()
            if (!s.add(entry.id)) s.remove(entry.id)
            it.copy(trashSelection = s)
        }
    }

    fun selectAllTrash() = _state.update { it.copy(trashSelection = it.trash.map { t -> t.id }.toSet()) }
    fun clearTrashSelection() = _state.update { it.copy(trashSelection = emptySet()) }

    fun restore(entries: List<TrashEntry>) = runOp("Ripristino...") {
        val r = repo.restoreFromTrash(entries)
        Plurals.fileAgg(r.done, "ripristinato", "ripristinati") +
            if (r.failed > 0) " (${r.failed} non riusciti: ${r.error ?: "cartella mancante"})" else ""
    }

    fun deleteFromTrash(entries: List<TrashEntry>) = runOp("Eliminazione definitiva...") {
        val r = repo.deleteFromTrash(entries)
        Plurals.fileAgg(r.done, "eliminato", "eliminati") + " definitivamente" +
            if (r.failed > 0) " (${r.failed} non riusciti)" else ""
    }

    fun emptyTrash() = deleteFromTrash(_state.value.trash)

    fun setUseTrash(on: Boolean) {
        prefs.useTrash = on
        _state.update { it.copy(useTrash = on) }
    }

    fun rename(item: MediaItem, newName: String) = runOp("Rinomina...") {
        val r = repo.fileOps.rename(item, newName)
        if (r.ok) "Rinominato in $newName" else "Rinomina non riuscita: ${r.error ?: ""}"
    }

    fun setBucketVisible(bucketKey: String, visible: Boolean) = runOp("Aggiornamento cartella...") {
        val items = _state.value.items.filter { it.bucketKey == bucketKey }
            .ifEmpty { repo.load(MediaFilter(bucketKey = bucketKey)) }
        val r = repo.fileOps.setVisibleToOtherApps(items, visible)
        if (r.ok) {
            if (visible) "Cartella resa visibile alle altre gallerie" else "Cartella nascosta alle altre gallerie"
        } else "Operazione non riuscita: ${r.error ?: ""}"
    }

    fun destinations(): List<Destination> =
        repo.destinationsFor(_state.value.roots, _state.value.buckets, _state.value.items)

    fun destinationFromTree(uri: Uri): Destination? {
        val root = repo.addSafRoot(uri) ?: return null
        _state.update { it.copy(roots = repo.roots()) }
        val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
        return Destination.Saf(uri.toString(), docId, root.label)
    }

    private fun runOp(busyLabel: String, block: suspend () -> String) {
        viewModelScope.launch {
            _state.update { it.copy(busy = busyLabel) }
            val msg = try {
                block()
            } catch (t: Throwable) {
                "Errore: ${t.message}"
            }
            _state.update { it.copy(busy = null, message = msg, selection = emptySet(), trashSelection = emptySet()) }
            reload()
        }
    }

    // ------------------------------------------- importazione da WhatsApp

    private var importJob: Job? = null

    fun openImport() {
        _state.update {
            it.copy(
                screen = Screen.IMPORT_WA,
                importDest = it.importDest ?: repo.importDestination()
            )
        }
        analyzeImport()
    }

    /** Riesamina le immagini di WhatsApp. Le misure gia' fatte vengono riusate. */
    fun analyzeImport() {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch {
            _state.update { it.copy(importProgress = ImportProgress(running = true)) }
            val st = _state.value
            val result = try {
                val all = repo.allIncludingHidden()
                repo.importer.analyze(
                    all = all,
                    strictness = st.importStrictness,
                    includeVideo = st.importIncludeVideo
                ) { done, total ->
                    _state.update {
                        it.copy(importProgress = ImportProgress(true, done, total))
                    }
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        importProgress = ImportProgress(),
                        message = "Analisi non riuscita: ${t.message}"
                    )
                }
                return@launch
            }
            _state.update {
                it.copy(
                    importCandidates = result,
                    importProgress = ImportProgress(),
                    importedTotal = repo.importer.importedCount()
                )
            }
        }
    }

    fun setImportStrictness(s: ImportStrictness) {
        prefs.importStrictness = s
        _state.update { it.copy(importStrictness = s) }
        analyzeImport()
    }

    fun setImportIncludeVideo(v: Boolean) {
        prefs.importIncludeVideo = v
        _state.update { it.copy(importIncludeVideo = v) }
        analyzeImport()
    }

    fun setImportOrganize(v: Boolean) {
        prefs.importOrganize = v
        _state.update { it.copy(importOrganize = v) }
    }

    fun setImportShow(show: ImportShow) = _state.update { it.copy(importShow = show) }

    /** Cambia a mano la decisione presa dal filtro, e se la ricorda. */
    fun toggleImportCandidate(candidate: ImportCandidate) {
        if (candidate.locked) {
            _state.update {
                it.copy(message = "E' gia' nella galleria: non serve copiarla di nuovo")
            }
            return
        }
        val copy = candidate.state != ImportState.DA_COPIARE
        repo.importer.remember(candidate.item, copy)
        _state.update { st ->
            st.copy(
                importCandidates = st.importCandidates.map { c ->
                    if (c.item.id != candidate.item.id) c
                    else c.copy(
                        state = if (copy) ImportState.DA_COPIARE else ImportState.SCARTATA,
                        reason = if (copy) "scelta tua" else "scartata da te",
                        manual = true
                    )
                }
            )
        }
    }

    fun setImportDest(dest: Destination) {
        repo.saveImportDestination(dest)
        _state.update { it.copy(importDest = dest) }
    }

    fun importDestFromTree(uri: Uri) {
        val dest = destinationFromTree(uri) ?: return
        setImportDest(dest)
    }

    /** Copia nella galleria le immagini selezionate. */
    fun runImport() {
        val st = _state.value
        val items = st.importToCopy
        val dest = st.importDest
        if (items.isEmpty()) {
            _state.update { it.copy(message = "Niente di nuovo da copiare") }
            return
        }
        if (dest == null) {
            _state.update { it.copy(message = "Scegli prima dove copiarle") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = "Copia di ${Plurals.file(items.size)}...") }
            val r = try {
                repo.importer.copyToGallery(
                    items = items,
                    dest = dest,
                    organizeByDate = st.importOrganize,
                    pattern = prefs.organizePattern
                ) { done, total ->
                    _state.update { it.copy(busy = "Copia in corso: $done di $total") }
                }
            } catch (t: Throwable) {
                _state.update { it.copy(busy = null, message = "Errore: ${t.message}") }
                return@launch
            }
            val msg = Plurals.fileAgg(r.done, "copiato", "copiati") + " in ${dest.label}" +
                if (r.failed > 0) " (${r.failed} non riusciti)" else ""
            _state.update { it.copy(busy = null, message = msg) }
            reload()
            analyzeImport()
        }
    }

    /** Dimentica le copie gia' fatte: tutto torna in proposta. */
    fun forgetImportHistory() {
        repo.importer.forgetHistory()
        _state.update { it.copy(message = "Memoria delle copie azzerata") }
        analyzeImport()
    }
}
