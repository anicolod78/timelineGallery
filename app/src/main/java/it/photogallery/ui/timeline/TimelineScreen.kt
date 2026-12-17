package it.photogallery.ui.timeline

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import it.photogallery.model.MediaItem
import it.photogallery.model.Timeline
import it.photogallery.model.TimelineRow
import it.photogallery.ui.common.Thumbnail
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TimelineScreen(
    timeline: Timeline,
    columns: Int,
    selection: Set<Long>,
    selectionMode: Boolean,
    contentPadding: PaddingValues,
    onOpen: (Int) -> Unit,
    onToggle: (MediaItem) -> Unit,
    onSelectSection: (IntRange) -> Unit,
    modifier: Modifier = Modifier
) {
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val rows = timeline.rows

    Box(modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(
                items = rows,
                key = { _, row ->
                    when (row) {
                        is TimelineRow.Header -> "h_" + row.key
                        is TimelineRow.Cell -> row.item.id
                    }
                },
                span = { _, row ->
                    if (row is TimelineRow.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1)
                }
            ) { _, row ->
                when (row) {
                    is TimelineRow.Header -> SectionHeader(
                        row = row,
                        onClick = { onSelectSection(row.itemIndexes) }
                    )

                    is TimelineRow.Cell -> {
                        val selected = row.item.id in selection
                        Thumbnail(
                            item = row.item,
                            selected = selected,
                            modifier = Modifier
                                .aspectRatio(1f)
                                .combinedClickable(
                                    onClick = {
                                        if (selectionMode) onToggle(row.item) else onOpen(row.index)
                                    },
                                    onLongClick = { onToggle(row.item) }
                                )
                        )
                    }
                }
            }
        }

        if (rows.size > columns * 12) {
            FastScroller(
                total = rows.size,
                labels = timeline.scrubLabels,
                gridState = gridState,
                onScrollTo = { index -> scope.launch { gridState.scrollToItem(index) } },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(contentPadding)
            )
        }
    }
}

@Composable
private fun SectionHeader(row: TimelineRow.Header, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium)
        }
        Text(
            "${row.itemCount}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Barra laterale per saltare rapidamente tra i mesi. */
@Composable
private fun FastScroller(
    total: Int,
    labels: List<Pair<Int, String>>,
    gridState: LazyGridState,
    onScrollTo: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragging by remember { mutableStateOf(false) }
    var trackHeight by remember { mutableFloatStateOf(1f) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    // derivedStateOf: la barra si ridisegna solo quando cambia indice, non a ogni pixel
    val firstVisible by remember { derivedStateOf { gridState.firstVisibleItemIndex } }

    val fraction = if (dragging) dragFraction else (firstVisible.toFloat() / total.coerceAtLeast(1))
    val label = remember(fraction, labels) {
        val index = (fraction * total).toInt()
        labels.lastOrNull { it.first <= index }?.second ?: labels.firstOrNull()?.second ?: ""
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .width(44.dp)
            .onSizeChanged { trackHeight = it.height.toFloat() }
            .pointerInput(total) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragFraction = (offset.y / size.height).coerceIn(0f, 1f)
                        onScrollTo((dragFraction * (total - 1)).toInt().coerceAtLeast(0))
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onVerticalDrag = { change, _ ->
                        trackHeight = size.height.toFloat()
                        dragFraction = (change.position.y / size.height).coerceIn(0f, 1f)
                        onScrollTo((dragFraction * (total - 1)).toInt().coerceAtLeast(0))
                    }
                )
            },
        contentAlignment = Alignment.TopEnd
    ) {
        val handleOffset = with(density) {
            ((fraction * (trackHeight - 100f)).coerceAtLeast(0f)).toDp()
        }
        Surface(
            color = if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
            shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
            modifier = Modifier
                .offset(y = handleOffset)
                .height(40.dp)
                .width(if (dragging) 90.dp else 10.dp)
        ) {
            if (dragging) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun TimelineDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Color.Gray.copy(alpha = 0.2f))
            .clip(RoundedCornerShape(1.dp))
    )
}
