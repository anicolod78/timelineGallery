package it.photogallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

@Composable
fun SetupScreen(
    suggestions: List<Triple<String, String, File>>,
    onPickFolder: () -> Unit,
    onPickSuggested: (String, File) -> Unit
) {
    Surface(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                Column(Modifier.padding(top = 64.dp, bottom = 16.dp)) {
                    Text("Timeline Gallery", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Scegli quali cartelle vuoi vedere. L'app le legge direttamente dal disco: " +
                            "niente MediaStore, quindi compaiono anche i media di WhatsApp che le " +
                            "gallerie di sistema nascondono a causa del file .nomedia.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }
            item {
                Button(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                    Text("  Scegli una cartella")
                }
            }
            if (suggestions.isNotEmpty()) {
                item {
                    Text(
                        "Trovate sul dispositivo",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 24.dp, bottom = 4.dp)
                    )
                }
                items(suggestions, key = { it.third.absolutePath }) { (label, rel, file) ->
                    ListItem(
                        headlineContent = { Text(label) },
                        supportingContent = {
                            Text(file.absolutePath, style = MaterialTheme.typography.bodySmall)
                        },
                        leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
                        modifier = Modifier.clickable { onPickSuggested(rel, file) }
                    )
                    HorizontalDivider()
                }
            }
            item {
                Text(
                    "Suggerimento: su Android 11 e successivi il selettore non permette di " +
                        "scegliere la radice della memoria interna. Aggiungi le cartelle una per una " +
                        "(DCIM, Pictures, WhatsApp) oppure attiva l'accesso a tutti i file dalle impostazioni.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            }
        }
    }
}
