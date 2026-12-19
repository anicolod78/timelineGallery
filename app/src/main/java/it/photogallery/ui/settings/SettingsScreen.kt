package it.photogallery.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.photogallery.data.Prefs
import it.photogallery.model.StorageRoot
import it.photogallery.util.Plurals
import it.photogallery.util.StorageUtils
import java.io.File

@Composable
fun SettingsScreen(
    roots: List<StorageRoot>,
    prefs: Prefs,
    indexedCount: Int,
    trashCount: Int,
    hasAllFilesAccess: Boolean,
    suggestions: List<Triple<String, String, File>>,
    contentPadding: PaddingValues,
    onAddSafFolder: (String?) -> Unit,
    onAddFileFolder: (String, String) -> Unit,
    onRemoveRoot: (Long) -> Unit,
    onToggleRoot: (Long, Boolean) -> Unit,
    onRescan: () -> Unit,
    onOpenTrash: () -> Unit,
    onOpenImport: () -> Unit,
    onForgetImports: () -> Unit,
    importedCount: Int,
    onRequestAllFiles: () -> Unit,
    onPrefsChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    var useExif by remember { mutableStateOf(prefs.useExif) }
    var useVideoMeta by remember { mutableStateOf(prefs.useVideoMetadata) }
    var showHidden by remember { mutableStateOf(prefs.showHidden) }
    var scanOnStart by remember { mutableStateOf(prefs.scanOnStart) }
    var useTrash by remember { mutableStateOf(prefs.useTrash) }
    var retention by remember { mutableIntStateOf(prefs.trashRetentionDays) }

    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = contentPadding) {

        item { SectionTitle("Cartelle da scansionare") }

        items(roots, key = { it.id }) { root ->
            ListItem(
                headlineContent = { Text(root.label) },
                supportingContent = {
                    Text(
                        (if (root.kind.name == "SAF") "Accesso cartella (SAF)" else "Percorso diretto") +
                            "  -  " + root.uri.substringAfterLast(':').substringAfterLast('/'),
                        style = MaterialTheme.typography.bodySmall
                    )
                },
                leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = root.enabled,
                            onCheckedChange = { onToggleRoot(root.id, it) }
                        )
                        IconButton(onClick = { onRemoveRoot(root.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Rimuovi")
                        }
                    }
                }
            )
        }

        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(onClick = { onAddSafFolder(null) }) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text("  Aggiungi cartella")
                }
                OutlinedButton(onClick = onRescan) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Text("  Riscansiona")
                }
            }
        }

        if (suggestions.isNotEmpty()) {
            item { SectionTitle("Cartelle suggerite trovate sul dispositivo") }
            items(suggestions, key = { it.third.absolutePath }) { (label, rel, file) ->
                ListItem(
                    headlineContent = { Text(label) },
                    supportingContent = {
                        Text(file.absolutePath, style = MaterialTheme.typography.bodySmall)
                    },
                    leadingContent = { Icon(Icons.Default.Add, contentDescription = null) },
                    modifier = Modifier.clickable {
                        if (hasAllFilesAccess) onAddFileFolder(file.absolutePath, label)
                        else onAddSafFolder(rel)
                    }
                )
            }
        }

        item { SectionTitle("Accesso ai file") }
        item {
            ListItem(
                headlineContent = { Text("Accesso a tutti i file") },
                supportingContent = {
                    Text(
                        if (hasAllFilesAccess)
                            "Attivo: la scansione usa i percorsi diretti, piu veloce e senza limiti."
                        else
                            "Non attivo. Opzionale: serve solo se vuoi scansionare qualsiasi cartella senza passare dal selettore di sistema."
                    )
                },
                trailingContent = {
                    if (!hasAllFilesAccess) {
                        OutlinedButton(onClick = onRequestAllFiles) { Text("Attiva") }
                    }
                }
            )
        }

        item { SectionTitle("Come viene calcolata la data") }
        item {
            SwitchRow(
                title = "Leggi i dati EXIF",
                subtitle = "Data di scatto reale per le foto che la conservano. Il nome file ha comunque la precedenza (WhatsApp).",
                checked = useExif
            ) { useExif = it; prefs.useExif = it; onPrefsChanged() }
        }
        item {
            SwitchRow(
                title = "Leggi i metadati dei video",
                subtitle = "Piu preciso ma rallenta molto la prima scansione.",
                checked = useVideoMeta
            ) { useVideoMeta = it; prefs.useVideoMetadata = it; onPrefsChanged() }
        }

        item { SectionTitle("Visualizzazione") }
        item {
            SwitchRow(
                title = "Mostra le cartelle nascoste (.nomedia)",
                subtitle = "Tiene visibili i media di WhatsApp e simili che le gallerie di sistema saltano.",
                checked = showHidden
            ) { showHidden = it; prefs.showHidden = it; onPrefsChanged() }
        }
        item {
            SwitchRow(
                title = "Scansiona all'avvio",
                subtitle = "Aggiorna l'indice ogni volta che apri l'app.",
                checked = scanOnStart
            ) { scanOnStart = it; prefs.scanOnStart = it; onPrefsChanged() }
        }

        item { SectionTitle("Cestino") }
        item {
            SwitchRow(
                title = "Usa il cestino",
                subtitle = "L'eliminazione sposta i file in una cartella nascosta della stessa memoria: " +
                    "niente copia dei byte e si puo' tornare indietro.",
                checked = useTrash
            ) { useTrash = it; prefs.useTrash = it; onPrefsChanged() }
        }
        item {
            ListItem(
                headlineContent = { Text("Apri il cestino") },
                supportingContent = {
                    Text(
                        if (trashCount == 0) "Vuoto"
                        else Plurals.file(trashCount) + " in attesa di eliminazione"
                    )
                },
                leadingContent = { Icon(Icons.Default.Delete, contentDescription = null) },
                modifier = Modifier.clickable { onOpenTrash() }
            )
        }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Svuota automaticamente dopo", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 7, 30, 90).forEach { d ->
                        FilterChip(
                            selected = retention == d,
                            onClick = { retention = d; prefs.trashRetentionDays = d; onPrefsChanged() },
                            label = { Text(if (d == 0) "Mai" else "$d gg") }
                        )
                    }
                }
            }
        }

        item { SectionTitle("WhatsApp") }
        item {
            ListItem(
                headlineContent = { Text("Importa le foto nella galleria") },
                supportingContent = {
                    Text(
                        "Copia in DCIM le foto ricevute, lasciando fuori meme e cartoline " +
                            "di buongiorno. Niente doppioni: quelle gia' copiate non tornano."
                    )
                },
                leadingContent = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                modifier = Modifier.clickable { onOpenImport() }
            )
        }
        if (importedCount > 0) {
            item {
                ListItem(
                    headlineContent = { Text("Dimentica le copie fatte") },
                    supportingContent = {
                        Text(
                            Plurals.fileAgg(importedCount, "copiato", "copiati") +
                                " finora. Azzerando, verranno riproposti tutti: serve se hai " +
                                "svuotato la cartella di destinazione."
                        )
                    },
                    leadingContent = { Icon(Icons.Default.Restore, contentDescription = null) },
                    modifier = Modifier.clickable { onForgetImports() }
                )
            }
        }

        item { SectionTitle("Indice") }
        item {
            ListItem(
                headlineContent = { Text(Plurals.fileAgg(indexedCount, "indicizzato", "indicizzati")) },
                supportingContent = {
                    val last = prefs.lastScan
                    Text(
                        if (last == 0L) "Nessuna scansione effettuata"
                        else "Ultima scansione: " + java.text.SimpleDateFormat(
                            "dd/MM/yyyy HH:mm", java.util.Locale.getDefault()
                        ).format(java.util.Date(last))
                    )
                }
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Spazio libero") },
                supportingContent = {
                    val f = StorageUtils.primaryStorage()
                    Text(StorageUtils.humanSize(f.freeSpace) + " liberi su " + StorageUtils.humanSize(f.totalSpace))
                }
            )
        }
        item { HorizontalDivider(Modifier.padding(vertical = 24.dp)) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle, style = MaterialTheme.typography.bodySmall) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        modifier = Modifier.clickable { onChange(!checked) }
    )
}
