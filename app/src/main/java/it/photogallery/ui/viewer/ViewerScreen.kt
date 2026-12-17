package it.photogallery.ui.viewer

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import it.photogallery.model.DateSource
import it.photogallery.model.MediaItem
import it.photogallery.util.MediaIntents
import it.photogallery.util.StorageUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ViewerScreen(
    items: List<MediaItem>,
    startIndex: Int,
    onClose: () -> Unit,
    onDelete: (MediaItem) -> Unit,
    onMove: (MediaItem) -> Unit,
    onCopy: (MediaItem) -> Unit,
    onRename: (MediaItem) -> Unit
) {
    if (items.isEmpty()) {
        onClose()
        return
    }
    val context = LocalContext.current
    val pagerState = rememberPagerState(
        initialPage = startIndex.coerceIn(0, items.size - 1),
        pageCount = { items.size }
    )
    var chromeVisible by remember { mutableStateOf(true) }
    var infoVisible by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    val current = items.getOrNull(pagerState.currentPage) ?: items.first()

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
            val item = items[page]
            if (item.isVideo) {
                VideoPage(uri = item.uri, active = page == pagerState.currentPage)
            } else {
                ZoomableImage(
                    uri = item.uri,
                    onTap = { chromeVisible = !chromeVisible }
                )
            }
        }

        AnimatedVisibility(visible = chromeVisible, modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Chiudi", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        current.name,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        fullDate.format(Date(current.dateTaken)),
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "Altro", tint = Color.White)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Copia in...") },
                        onClick = { menuOpen = false; onCopy(current) })
                    DropdownMenuItem(
                        text = { Text("Rinomina") },
                        onClick = { menuOpen = false; onRename(current) })
                    DropdownMenuItem(
                        text = { Text("Apri con...") },
                        onClick = { menuOpen = false; MediaIntents.openWith(context, current) })
                    DropdownMenuItem(
                        text = { Text("Modifica con...") },
                        onClick = { menuOpen = false; MediaIntents.editWith(context, current) })
                    DropdownMenuItem(
                        text = { Text("Imposta come...") },
                        onClick = { menuOpen = false; MediaIntents.setAs(context, current) })
                }
            }
        }

        AnimatedVisibility(visible = chromeVisible, modifier = Modifier.align(Alignment.BottomCenter)) {
            Column {
                if (infoVisible) InfoPanel(current)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .navigationBarsPadding()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    IconButton(onClick = { MediaIntents.share(context, listOf(current)) }) {
                        Icon(Icons.Default.Share, contentDescription = "Condividi", tint = Color.White)
                    }
                    IconButton(onClick = { onMove(current) }) {
                        Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = "Sposta", tint = Color.White)
                    }
                    IconButton(onClick = { infoVisible = !infoVisible }) {
                        Icon(Icons.Default.Info, contentDescription = "Dettagli", tint = Color.White)
                    }
                    IconButton(onClick = { onDelete(current) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Elimina", tint = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoPanel(item: MediaItem) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.75f))
            .padding(16.dp)
    ) {
        InfoRow("Nome", item.name)
        InfoRow("Cartella", item.path?.substringBeforeLast('/') ?: item.bucketName)
        InfoRow("Dimensione", StorageUtils.humanSize(item.size))
        InfoRow("Data usata", fullDate.format(Date(item.dateTaken)))
        InfoRow(
            "Origine della data", when (item.dateSource) {
                DateSource.FILENAME -> "nome del file (WhatsApp, fotocamera, screenshot)"
                DateSource.EXIF -> "dati EXIF della foto"
                DateSource.METADATA -> "metadati del video"
                DateSource.MODIFIED -> "data di modifica del file"
            }
        )
        InfoRow("Modificato", fullDate.format(Date(item.modified)))
        if (item.hidden) {
            InfoRow("Nota", "La cartella contiene .nomedia: invisibile alle gallerie di sistema")
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.padding(vertical = 2.dp)) {
        Text(
            "$label: ",
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.bodySmall
        )
        Text(value, color = Color.White, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun ZoomableImage(uri: Uri, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val context = LocalContext.current

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(uri) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1.05f) {
                            scale = 1f; offsetX = 0f; offsetY = 0f
                        } else scale = 2.5f
                    }
                )
            }
            .pointerInput(uri) {
                // I gesti vengono consumati solo con due dita o quando l'immagine e' gia' ingrandita:
                // cosi' lo scorrimento a un dito resta al pager e serve a cambiare foto.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val multiTouch = event.changes.count { it.pressed } > 1
                        if (multiTouch || scale > 1f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            scale = (scale * zoom).coerceIn(1f, 8f)
                            if (scale > 1f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context).data(uri).crossfade(true).build(),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY
                )
        )
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun VideoPage(uri: Uri, active: Boolean) {
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(ExoMediaItem.fromUri(uri))
            prepare()
        }
    }
    DisposableEffect(uri) {
        onDispose { player.release() }
    }
    LaunchedEffect(active) {
        if (active) player.play() else player.pause()
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = true
                setShowNextButton(false)
                setShowPreviousButton(false)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

/** Visualizzatore usato quando un'altra app apre un singolo file con questa galleria. */
@Composable
fun SingleUriViewer(uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    val type = context.contentResolver.getType(uri) ?: ""
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (type.startsWith("video")) {
            VideoPage(uri = uri, active = true)
        } else {
            ZoomableImage(uri = uri, onTap = {})
        }
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Chiudi", tint = Color.White)
        }
    }
}

private val fullDate: SimpleDateFormat get() = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.getDefault())
