package it.photogallery.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.photogallery.data.Destination
import it.photogallery.util.Plurals

enum class TransferMode { MOVE, COPY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DestinationSheet(
    mode: TransferMode,
    count: Int,
    destinations: List<Destination>,
    organizePattern: String,
    onPick: (Destination, Boolean) -> Unit,
    onPickOtherFolder: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var organize by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(
                text = (if (mode == TransferMode.MOVE) "Sposta " else "Copia ") +
                    Plurals.elementi(count) + " in...",
                style = MaterialTheme.typography.titleMedium
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Ordina per data", style = MaterialTheme.typography.bodyLarge)
                    val example = remember(organizePattern) {
                        runCatching {
                            java.text.SimpleDateFormat(organizePattern, java.util.Locale.getDefault())
                                .format(java.util.Date())
                        }.getOrDefault(organizePattern)
                    }
                    Text(
                        "Crea sottocartelle tipo $example",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = organize, onCheckedChange = { organize = it })
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(destinations) { dest ->
                ListItem(
                    headlineContent = { Text(dest.label.substringAfterLast('/')) },
                    supportingContent = { Text(dest.label, style = MaterialTheme.typography.bodySmall) },
                    leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
                    modifier = Modifier.clickable { onPick(dest, organize) }
                )
            }
            item {
                HorizontalDivider()
                ListItem(
                    headlineContent = { Text("Scegli un'altra cartella...") },
                    supportingContent = { Text("Apre il selettore di sistema e la aggiunge alle sorgenti") },
                    leadingContent = { Icon(Icons.Default.CreateNewFolder, contentDescription = null) },
                    modifier = Modifier.clickable { onPickOtherFolder(organize) }
                )
            }
            item {
                ListItem(
                    headlineContent = {
                        Text(
                            if (mode == TransferMode.MOVE) "Lo spostamento non ricopia i file quando restano sullo stesso volume"
                            else "La copia mantiene gli originali al loro posto",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null) }
                )
            }
        }
    }
}
