package it.photogallery.ui.trash

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import it.photogallery.model.TrashEntry
import it.photogallery.ui.common.Thumbnail
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrashScreen(
    entries: List<TrashEntry>,
    selection: Set<Long>,
    columns: Int,
    retentionDays: Int,
    contentPadding: PaddingValues,
    onToggle: (TrashEntry) -> Unit,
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
            Text(
                text = if (retentionDays > 0)
                    "I file restano qui $retentionDays giorni, poi vengono eliminati da soli. " +
                        "Occupano ancora spazio sul telefono."
                else
                    "Lo svuotamento automatico e' disattivato: i file restano qui finche' non li elimini.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
        items(entries, key = { it.id }) { entry ->
            val selected = entry.id in selection
            Box(
                Modifier
                    .aspectRatio(1f)
                    .combinedClickable(
                        onClick = { onToggle(entry) },
                        onLongClick = { onToggle(entry) }
                    )
            ) {
                Thumbnail(
                    item = entry.item,
                    selected = selected,
                    showHiddenBadge = false,
                    modifier = Modifier.fillMaxSize()
                )
                val days = daysLeft(entry.deletedAt, retentionDays)
                if (days != null) {
                    Text(
                        text = days,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(24.dp))
        }
    }
}

private fun daysLeft(deletedAt: Long, retentionDays: Int): String? {
    if (retentionDays <= 0) return null
    val elapsed = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - deletedAt)
    val left = retentionDays - elapsed
    return when {
        left <= 0 -> "ultimo giorno"
        left == 1L -> "1 giorno"
        else -> "$left giorni"
    }
}
