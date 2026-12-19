package it.photogallery.ui.importwa

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.photogallery.data.Destination
import it.photogallery.data.whatsapp.ImportCandidate
import it.photogallery.data.whatsapp.ImportProgress
import it.photogallery.data.whatsapp.ImportState
import it.photogallery.data.whatsapp.ImportStrictness
import it.photogallery.ui.ImportShow
import it.photogallery.ui.common.Thumbnail
import it.photogallery.util.Plurals

/**
 * Propone quali foto di WhatsApp copiare nella galleria principale.
 *
 * La schermata mostra sempre anche quello che verrebbe lasciato fuori, con il motivo:
 * il filtro sbaglia e deve essere facile correggerlo, con un tocco sulla miniatura.
 */
@Composable
fun ImportWhatsAppScreen(
    visible: List<ImportCandidate>,
    show: ImportShow,
    progress: ImportProgress,
    strictness: ImportStrictness,
    includeVideo: Boolean,
    organize: Boolean,
    dest: Destination?,
    columns: Int,
    toCopy: Int,
    discarded: Int,
    duplicates: Int,
    alreadyImported: Int,
    contentPadding: PaddingValues,
    onShowChange: (ImportShow) -> Unit,
    onStrictness: (ImportStrictness) -> Unit,
    onIncludeVideo: (Boolean) -> Unit,
    onOrganize: (Boolean) -> Unit,
    onPickDest: () -> Unit,
    onToggle: (ImportCandidate) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier.fillMaxSize()
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                if (progress.running) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(
                            "Esame delle immagini: ${progress.done} di ${progress.total}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        LinearProgressIndicator(
                            progress = {
                                if (progress.total == 0) 0f
                                else progress.done.toFloat() / progress.total
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                        )
                    }
                } else {
                    Text(
                        text = riepilogo(toCopy, discarded, duplicates, alreadyImported),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }

                ListItem(
                    headlineContent = { Text("Copia in") },
                    supportingContent = {
                        Text(dest?.label ?: "Scegli la cartella di destinazione")
                    },
                    leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
                    trailingContent = { TextButton(onClick = onPickDest) { Text("Cambia") } },
                    modifier = Modifier.clickable(onClick = onPickDest)
                )

                SwitchRow(
                    title = "Ordina per anno e mese",
                    subtitle = "Crea le sottocartelle dentro alla destinazione",
                    checked = organize,
                    onChange = onOrganize
                )
                SwitchRow(
                    title = "Includi anche i video",
                    subtitle = "Sui video il filtro non si applica, resta solo il controllo sui doppioni",
                    checked = includeVideo,
                    onChange = onIncludeVideo
                )

                Text(
                    "Severita' del filtro",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 16.dp, top = 12.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    for (s in ImportStrictness.values()) {
                        FilterChip(
                            selected = s == strictness,
                            onClick = { onStrictness(s) },
                            label = { Text(s.label) }
                        )
                    }
                }
                Text(
                    strictness.hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    for (f in ImportShow.values()) {
                        FilterChip(
                            selected = f == show,
                            onClick = { onShowChange(f) },
                            label = { Text(f.label) }
                        )
                    }
                }
            }
        }

        if (visible.isEmpty() && !progress.running) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = vuoto(show),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp)
                )
            }
        }

        items(visible, key = { it.item.id }) { c ->
            CandidateCell(c, onToggle)
        }
    }
}

@Composable
private fun CandidateCell(c: ImportCandidate, onToggle: (ImportCandidate) -> Unit) {
    Column(Modifier.clickable { onToggle(c) }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            Thumbnail(
                item = c.item,
                selected = c.selected,
                showHiddenBadge = false,
                modifier = Modifier.fillMaxSize()
            )
            if (!c.selected) {
                // velo scuro: si vede comunque cosa viene lasciato fuori
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)))
            }
            when {
                c.selected -> Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = "Da copiare",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(20.dp)
                )
                c.state == ImportState.GIA_COPIATA || c.state == ImportState.DOPPIONE -> Icon(
                    Icons.Default.ContentCopy,
                    contentDescription = "Gia' presente",
                    tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(18.dp)
                )
                else -> Icon(
                    Icons.Default.Lock,
                    contentDescription = "Scartata",
                    tint = Color.White.copy(alpha = 0.0f),
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(1.dp)
                )
            }
            if (!c.selected && c.score > 0) {
                Text(
                    "${c.score}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 4.dp)
                )
            }
        }
        Text(
            text = c.note?.let { "${c.reason}: $it" } ?: c.reason,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 3.dp, vertical = 2.dp)
        )
    }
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
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        modifier = Modifier.clickable { onChange(!checked) }
    )
}

private fun riepilogo(toCopy: Int, discarded: Int, duplicates: Int, already: Int): String {
    if (toCopy == 0 && discarded == 0 && duplicates == 0) {
        return "Nessuna immagine di WhatsApp nell'indice. Aggiungi la cartella di WhatsApp " +
            "fra le cartelle da scansionare, in Impostazioni."
    }
    val parti = ArrayList<String>(3)
    parti += "${Plurals.elementi(toCopy)} da copiare"
    if (discarded > 0) parti += "$discarded sembrano meme o auguri"
    if (duplicates > 0) parti += "$duplicates gia' in galleria"
    val coda = if (already > 0) " In passato ne hai copiate $already." else ""
    return parti.joinToString(", ") + "." + coda
}

private fun vuoto(show: ImportShow): String = when (show) {
    ImportShow.DA_COPIARE -> "Niente di nuovo da copiare: tutto quello che serviva e' gia' nella galleria."
    ImportShow.SCARTATE -> "Il filtro non ha scartato niente."
    ImportShow.DOPPIE -> "Nessun doppione."
    ImportShow.TUTTE -> "Nessuna immagine di WhatsApp trovata."
}
