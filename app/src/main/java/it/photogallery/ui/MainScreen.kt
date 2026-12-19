package it.photogallery.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import it.photogallery.data.Destination
import it.photogallery.data.Prefs
import it.photogallery.model.GroupMode
import it.photogallery.model.MediaItem
import it.photogallery.model.MediaType
import it.photogallery.ui.common.BusyOverlay
import it.photogallery.ui.common.ConfirmDialog
import it.photogallery.ui.common.DestinationSheet
import it.photogallery.ui.common.EmptyState
import it.photogallery.ui.common.TextInputDialog
import it.photogallery.ui.common.TransferMode
import it.photogallery.ui.folders.FoldersScreen
import it.photogallery.ui.importwa.ImportWhatsAppScreen
import it.photogallery.ui.settings.SettingsScreen
import it.photogallery.ui.timeline.TimelineScreen
import it.photogallery.ui.trash.TrashScreen
import it.photogallery.ui.viewer.ViewerScreen
import it.photogallery.util.MediaIntents
import it.photogallery.util.Plurals
import it.photogallery.util.StorageUtils

private data class PendingTransfer(val mode: TransferMode, val items: List<MediaItem>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: GalleryViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    val snackbar = remember { SnackbarHostState() }

    var pending by remember { mutableStateOf<PendingTransfer?>(null) }
    var sheetOpen by remember { mutableStateOf(false) }
    var organizeAfterPick by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<List<MediaItem>?>(null) }
    var confirmTrashDelete by remember { mutableStateOf<List<it.photogallery.model.TrashEntry>?>(null) }
    var renameTarget by remember { mutableStateOf<MediaItem?>(null) }
    var overflow by remember { mutableStateOf(false) }

    val addRootLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? -> uri?.let { vm.addSafRoot(it) } }

    val destLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        val p = pending
        if (uri != null && p != null) {
            val dest = vm.destinationFromTree(uri)
            if (dest != null) runTransfer(vm, p, dest, organizeAfterPick)
        }
        pending = null
    }

    val importDestLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? -> uri?.let { vm.importDestFromTree(it) } }

    val allFilesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { vm.refresh(startScan = true) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    BackHandler(
        enabled = state.viewerIndex != null || state.selectionMode ||
            state.screen == Screen.TRASH || state.screen == Screen.IMPORT_WA ||
            state.filter.bucketKey != null
    ) {
        when {
            state.viewerIndex != null -> vm.closeViewer()
            state.selectionMode -> vm.clearSelection()
            state.screen == Screen.TRASH -> {
                if (state.trashSelection.isNotEmpty()) vm.clearTrashSelection()
                else vm.setScreen(Screen.SETTINGS)
            }
            state.screen == Screen.IMPORT_WA -> vm.setScreen(Screen.SETTINGS)
            else -> vm.openBucket(null)
        }
    }

    if (state.needsSetup) {
        SetupScreen(
            onPickFolder = { addRootLauncher.launch(null) },
            onPickSuggested = { rel, file ->
                // con l'accesso a tutti i file si aggiunge direttamente il percorso,
                // altrimenti si apre il selettore di sistema gia posizionato sulla cartella
                if (StorageUtils.hasAllFilesAccess()) vm.addFileRoot(file.absolutePath, file.name)
                else addRootLauncher.launch(StorageUtils.initialUriFor(rel))
            },
            suggestions = remember { StorageUtils.existingSuggestions(context) }
        )
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (state.screen == Screen.TRASH) {
                TopAppBar(
                    title = {
                        Column {
                            Text("Cestino")
                            Text(
                                if (state.trashSelection.isEmpty()) Plurals.elementi(state.trash.size)
                                else Plurals.selezionati(state.trashSelection.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = {
                            vm.clearTrashSelection(); vm.setScreen(Screen.SETTINGS)
                        }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                        }
                    },
                    actions = {
                        if (state.trash.isNotEmpty()) {
                            IconButton(onClick = { vm.selectAllTrash() }) {
                                Icon(Icons.Default.DoneAll, contentDescription = "Seleziona tutto")
                            }
                            IconButton(onClick = { confirmTrashDelete = state.trash }) {
                                Icon(Icons.Default.DeleteSweep, contentDescription = "Svuota il cestino")
                            }
                        }
                    }
                )
            } else if (state.screen == Screen.IMPORT_WA) {
                TopAppBar(
                    title = {
                        Column {
                            Text("Importa da WhatsApp")
                            Text(
                                if (state.importProgress.running) "analisi in corso..."
                                else "${Plurals.elementi(state.importToCopy.size)} da copiare",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { vm.setScreen(Screen.SETTINGS) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Indietro")
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.analyzeImport() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Riesamina")
                        }
                    }
                )
            } else if (state.selectionMode) {
                TopAppBar(
                    title = { Text(Plurals.selezionati(state.selection.size)) },
                    navigationIcon = {
                        IconButton(onClick = { vm.clearSelection() }) {
                            Icon(Icons.Default.Close, contentDescription = "Annulla")
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.selectAll() }) {
                            Icon(Icons.Default.DoneAll, contentDescription = "Seleziona tutto")
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        if (state.searchOpen) {
                            OutlinedTextField(
                                value = state.filter.query,
                                onValueChange = { vm.setQuery(it) },
                                placeholder = { Text("Cerca per nome o cartella") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Column {
                                Text(titleFor(state))
                                Text(
                                    if (state.screen == Screen.FOLDERS)
                                        Plurals.cartelle(state.buckets.size) + ", " + Plurals.elementi(state.items.size)
                                    else Plurals.elementi(state.items.size),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.setSearchOpen(!state.searchOpen) }) {
                            Icon(
                                if (state.searchOpen) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "Cerca"
                            )
                        }
                        IconButton(onClick = { overflow = true }) {
                            Icon(Icons.Default.GridView, contentDescription = "Vista")
                        }
                        DropdownMenu(expanded = overflow, onDismissRequest = { overflow = false }) {
                            Text(
                                "Raggruppa per",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                            GroupMode.values().forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            when (mode) {
                                                GroupMode.DAY -> "Giorno"
                                                GroupMode.MONTH -> "Mese"
                                                GroupMode.YEAR -> "Anno"
                                            } + if (state.groupMode == mode) "  *" else ""
                                        )
                                    },
                                    onClick = { overflow = false; vm.setGroupMode(mode) }
                                )
                            }
                            Text(
                                "Colonne",
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                            Row(Modifier.padding(horizontal = 12.dp)) {
                                listOf(2, 3, 4, 5, 6).forEach { n ->
                                    FilterChip(
                                        selected = state.columns == n,
                                        onClick = { vm.setColumns(n) },
                                        label = { Text("$n") },
                                        modifier = Modifier.padding(horizontal = 2.dp)
                                    )
                                }
                            }
                            DropdownMenuItem(
                                text = { Text("Importa da WhatsApp") },
                                onClick = { overflow = false; vm.openImport() }
                            )
                            DropdownMenuItem(
                                text = { Text("Riscansiona ora") },
                                onClick = { overflow = false; vm.rescan() }
                            )
                        }
                    }
                )
            }
        },
        bottomBar = {
            if (state.screen == Screen.IMPORT_WA) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = { vm.runImport() },
                        enabled = state.importToCopy.isNotEmpty() && state.busy == null &&
                            !state.importProgress.running,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null)
                        Text(
                            "  Copia ${Plurals.elementi(state.importToCopy.size)}",
                            maxLines = 1
                        )
                    }
                }
            } else if (state.screen == Screen.TRASH) {
                if (state.trashSelection.isNotEmpty()) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = false,
                            onClick = { vm.restore(state.selectedTrash) },
                            icon = { Icon(Icons.Default.RestoreFromTrash, contentDescription = null) },
                            label = { Text("Ripristina") })
                        NavigationBarItem(
                            selected = false,
                            onClick = { confirmTrashDelete = state.selectedTrash },
                            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null) },
                            label = { Text("Elimina") })
                    }
                }
            } else if (state.selectionMode) {
                SelectionActions(
                    onShare = { MediaIntents.share(context, state.selectedItems) },
                    onMove = {
                        pending = PendingTransfer(TransferMode.MOVE, state.selectedItems); sheetOpen = true
                    },
                    onCopy = {
                        pending = PendingTransfer(TransferMode.COPY, state.selectedItems); sheetOpen = true
                    },
                    onDelete = { confirmDelete = state.selectedItems }
                )
            } else {
                NavigationBar {
                    NavigationBarItem(
                        selected = state.screen == Screen.TIMELINE,
                        onClick = { vm.setScreen(Screen.TIMELINE) },
                        icon = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                        label = { Text("Timeline") }
                    )
                    NavigationBarItem(
                        selected = state.screen == Screen.FOLDERS,
                        onClick = { vm.setScreen(Screen.FOLDERS) },
                        icon = { Icon(Icons.Default.Folder, contentDescription = null) },
                        label = { Text("Cartelle") }
                    )
                    NavigationBarItem(
                        selected = state.screen == Screen.SETTINGS,
                        onClick = { vm.setScreen(Screen.SETTINGS) },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text("Impostazioni") }
                    )
                }
            }
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(
                    top = padding.calculateTopPadding(),
                    bottom = padding.calculateBottomPadding()
                )
        ) {
            if (state.scan.running) {
                ScanBanner(
                    label = state.scan.rootLabel,
                    files = state.scan.filesFound,
                    folders = state.scan.foldersSeen,
                    onStop = { vm.cancelScan() }
                )
            }
            when (state.screen) {
                Screen.TIMELINE -> {
                    if (state.loading && state.items.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else if (state.items.isEmpty()) {
                        EmptyState(
                            title = "Nessun file trovato",
                            subtitle = "Controlla le cartelle selezionate in Impostazioni oppure avvia una nuova scansione."
                        ) {
                            Button(onClick = { vm.rescan() }) { Text("Scansiona ora") }
                        }
                    } else {
                        FilterRow(state, vm)
                        TimelineScreen(
                            timeline = state.timeline,
                            columns = state.columns,
                            selection = state.selection,
                            selectionMode = state.selectionMode,
                            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                            onOpen = { vm.openViewer(it) },
                            onToggle = { vm.toggleSelection(it) },
                            onSelectSection = { vm.selectRange(it) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Screen.TRASH -> {
                    if (state.trash.isEmpty()) {
                        EmptyState(
                            title = "Il cestino e' vuoto",
                            subtitle = "I file che elimini finiscono qui e restano recuperabili."
                        )
                    } else {
                        TrashScreen(
                            entries = state.trash,
                            selection = state.trashSelection,
                            columns = state.columns,
                            retentionDays = prefs.trashRetentionDays,
                            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                            onToggle = { vm.toggleTrashSelection(it) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Screen.IMPORT_WA -> ImportWhatsAppScreen(
                    visible = state.importVisible,
                    show = state.importShow,
                    progress = state.importProgress,
                    strictness = state.importStrictness,
                    includeVideo = state.importIncludeVideo,
                    organize = state.importOrganize,
                    dest = state.importDest,
                    columns = state.columns,
                    toCopy = state.importToCopy.size,
                    discarded = state.importDiscarded,
                    duplicates = state.importDuplicates,
                    alreadyImported = state.importedTotal,
                    contentPadding = PaddingValues(bottom = 16.dp),
                    onShowChange = { vm.setImportShow(it) },
                    onStrictness = { vm.setImportStrictness(it) },
                    onIncludeVideo = { vm.setImportIncludeVideo(it) },
                    onOrganize = { vm.setImportOrganize(it) },
                    onPickDest = { importDestLauncher.launch(StorageUtils.initialUriFor("DCIM")) },
                    onToggle = { vm.toggleImportCandidate(it) },
                    modifier = Modifier.weight(1f)
                )

                Screen.FOLDERS -> FoldersScreen(
                    buckets = state.buckets,
                    contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                    onOpen = { vm.openBucket(it.key) },
                    onToggleVisibility = { bucket, visible -> vm.setBucketVisible(bucket.key, visible) },
                    modifier = Modifier.weight(1f)
                )

                Screen.SETTINGS -> SettingsScreen(
                    roots = state.roots,
                    prefs = prefs,
                    indexedCount = state.items.size,
                    trashCount = state.trash.size,
                    hasAllFilesAccess = StorageUtils.hasAllFilesAccess(),
                    suggestions = remember(state.roots) { StorageUtils.existingSuggestions(context) },
                    contentPadding = PaddingValues(bottom = 24.dp),
                    onAddSafFolder = { rel -> addRootLauncher.launch(rel?.let { StorageUtils.initialUriFor(it) }) },
                    onAddFileFolder = { path, label -> vm.addFileRoot(path, label) },
                    onRemoveRoot = { vm.removeRoot(it) },
                    onToggleRoot = { id, on -> vm.setRootEnabled(id, on) },
                    onRescan = { vm.rescan() },
                    onOpenTrash = { vm.setScreen(Screen.TRASH) },
                    onOpenImport = { vm.openImport() },
                    onForgetImports = { vm.forgetImportHistory() },
                    importedCount = state.importedTotal,
                    onRequestAllFiles = {
                        StorageUtils.allFilesAccessIntent(context)?.let { allFilesLauncher.launch(it) }
                    },
                    onPrefsChanged = { vm.refresh(startScan = false) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    // ------------------------------------------------------------ overlay

    state.viewerIndex?.let { index ->
        ViewerScreen(
            items = state.items,
            startIndex = index,
            onClose = { vm.closeViewer() },
            onDelete = { confirmDelete = listOf(it) },
            onMove = { pending = PendingTransfer(TransferMode.MOVE, listOf(it)); sheetOpen = true },
            onCopy = { pending = PendingTransfer(TransferMode.COPY, listOf(it)); sheetOpen = true },
            onRename = { renameTarget = it }
        )
    }

    if (sheetOpen && pending != null) {
        val p = pending!!
        DestinationSheet(
            mode = p.mode,
            count = p.items.size,
            destinations = remember(state.buckets, state.roots) { vm.destinations() },
            organizePattern = prefs.organizePattern,
            onPick = { dest, organize ->
                sheetOpen = false
                runTransfer(vm, p, dest, organize)
                pending = null
            },
            onPickOtherFolder = { organize ->
                sheetOpen = false
                organizeAfterPick = organize
                destLauncher.launch(null)
            },
            onDismiss = { sheetOpen = false; pending = null }
        )
    }

    confirmDelete?.let { items ->
        ConfirmDialog(
            title = if (state.useTrash) "Spostare ${Plurals.elementi(items.size)} nel cestino?"
            else "Eliminare ${Plurals.elementi(items.size)}?",
            text = if (state.useTrash)
                "Restano sul telefono e li puoi ripristinare dal cestino, in Impostazioni."
            else
                "I file verranno rimossi definitivamente dalla memoria del dispositivo.",
            confirmLabel = if (state.useTrash) "Sposta" else "Elimina",
            onConfirm = { vm.closeViewer(); vm.delete(items) },
            onDismiss = { confirmDelete = null }
        )
    }

    confirmTrashDelete?.let { entries ->
        ConfirmDialog(
            title = "Eliminare definitivamente ${Plurals.elementi(entries.size)}?",
            text = "I file verranno rimossi dalla memoria del dispositivo. L'operazione non si puo' annullare.",
            confirmLabel = "Elimina",
            onConfirm = { vm.deleteFromTrash(entries) },
            onDismiss = { confirmTrashDelete = null }
        )
    }

    renameTarget?.let { item ->
        TextInputDialog(
            title = "Rinomina",
            initial = item.name,
            label = "Nuovo nome",
            onConfirm = { vm.rename(item, it) },
            onDismiss = { renameTarget = null }
        )
    }

    state.busy?.let { BusyOverlay(it) }
}

private fun runTransfer(
    vm: GalleryViewModel,
    pending: PendingTransfer,
    dest: Destination,
    organize: Boolean
) {
    when {
        organize -> vm.organize(pending.items, dest, copyInstead = pending.mode == TransferMode.COPY)
        pending.mode == TransferMode.MOVE -> vm.move(pending.items, dest)
        else -> vm.copy(pending.items, dest)
    }
}

private fun titleFor(state: UiState): String {
    val bucket = state.filter.bucketKey
    if (bucket != null && state.screen == Screen.TIMELINE) {
        val name = state.buckets.firstOrNull { it.key == bucket }?.name
        if (name != null) return name
    }
    return when (state.screen) {
        Screen.TIMELINE -> "Timeline"
        Screen.FOLDERS -> "Cartelle"
        Screen.SETTINGS -> "Impostazioni"
        Screen.TRASH -> "Cestino"
        Screen.IMPORT_WA -> "Importa da WhatsApp"
    }
}

@Composable
private fun FilterRow(state: UiState, vm: GalleryViewModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = state.filter.type == null && !state.filter.onlyHidden && state.filter.bucketKey == null,
            onClick = { vm.clearFilters() },
            label = { Text("Tutto") }
        )
        FilterChip(
            selected = state.filter.type == MediaType.IMAGE,
            onClick = { vm.setTypeFilter(if (state.filter.type == MediaType.IMAGE) null else MediaType.IMAGE) },
            label = { Text("Foto") }
        )
        FilterChip(
            selected = state.filter.type == MediaType.VIDEO,
            onClick = { vm.setTypeFilter(if (state.filter.type == MediaType.VIDEO) null else MediaType.VIDEO) },
            label = { Text("Video") }
        )
        FilterChip(
            selected = state.filter.onlyHidden,
            onClick = { vm.setOnlyHidden(!state.filter.onlyHidden) },
            label = { Text("Nascosti dal sistema") }
        )
        if (state.filter.bucketKey != null) {
            FilterChip(
                selected = true,
                onClick = { vm.openBucket(null) },
                label = { Text("Esci dalla cartella") }
            )
        }
    }
}

@Composable
private fun SelectionActions(
    onShare: () -> Unit,
    onMove: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    NavigationBar {
        NavigationBarItem(
            selected = false, onClick = onShare,
            icon = { Icon(Icons.Default.Share, contentDescription = null) },
            label = { Text("Condividi") })
        NavigationBarItem(
            selected = false, onClick = onMove,
            icon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) },
            label = { Text("Sposta") })
        NavigationBarItem(
            selected = false, onClick = onCopy,
            icon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
            label = { Text("Copia") })
        NavigationBarItem(
            selected = false, onClick = onDelete,
            icon = { Icon(Icons.Default.Delete, contentDescription = null) },
            label = { Text("Elimina") })
    }
}

@Composable
private fun ScanBanner(
    label: String,
    files: Int,
    folders: Int,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth()) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Scansione: $label  -  $files file in $folders cartelle",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onStop) {
                Icon(Icons.Default.Stop, contentDescription = "Interrompi")
            }
        }
    }
}
