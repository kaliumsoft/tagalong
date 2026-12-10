package cl.bartsch.tagalong

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** Stateful host: wires a live [CameraSession] to the stateless [PhotosContent] / [PhotoViewer]. */
@Composable
fun PhotosScreen(session: CameraSession, onClose: () -> Unit, log: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf(setOf<Int>()) }
    var viewing by remember { mutableStateOf<Int?>(null) }   // index into session.items
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Float?>(null) } // overall 0..1 for the current batch
    var stopping by remember { mutableStateOf(false) }

    LaunchedEffect(session) {
        try { session.loadItems() } catch (e: Exception) { log("ERR list: ${e.javaClass.simpleName}: ${e.message}") }
    }

    fun download(list: List<PtpIp.ObjectInfo>, original: Boolean) {
        if (busy || list.isEmpty()) return
        scope.launch {
            busy = true
            var ok = 0
            var linkDead = false
            for ((n, i) in list.withIndex()) {
                // Stop only between files: aborting mid-transfer leaves the PTP link unusable.
                if (stopping) break
                status = "Saving ${n + 1} of ${list.size} · ${i.name}"
                progress = n.toFloat() / list.size
                try {
                    session.saveToGallery(i, original) { done, total ->
                        if (total > 0) progress = (n + done.toFloat() / total) / list.size
                    }
                    ok++
                } catch (e: java.io.IOException) {
                    // Socket broke mid-transfer: the PTP stream is out of sync, every later op would fail too.
                    log("ERR ${i.name}: ${e.javaClass.simpleName}: ${e.message}"); linkDead = true; break
                } catch (e: Exception) { log("ERR ${i.name}: ${e.javaClass.simpleName}: ${e.message}") }
            }
            val dest = if (original) "Download" else "Pictures"
            status = "Saved $ok of ${list.size} to $dest/${session.folder}" +
                when { linkDead -> " · camera link lost, reopen Photos"; stopping -> " (stopped)"; else -> "" }
            log(status); selected = emptySet(); busy = false; progress = null; stopping = false
        }
    }

    BackHandler {
        when {
            viewing != null -> viewing = null
            selected.isNotEmpty() -> selected = emptySet()
            else -> onClose()
        }
    }

    PhotosContent(
        items = session.items, thumbs = session.thumbs, selected = selected,
        loading = session.loading, status = status, busy = busy, progress = progress,
        onNeedThumb = { h -> scope.launch { runCatching { session.ensureThumb(h) } } },
        onOpen = { idx ->
            val h = session.items[idx].handle
            if (selected.isNotEmpty()) selected = if (h in selected) selected - h else selected + h
            else viewing = idx
        },
        onSelect = { idx -> session.items[idx].handle.let { selected = if (it in selected) selected - it else selected + it } },
        onDownloadJpeg = { download(session.items.filter { it.handle in selected }, original = false) },
        onDownloadOriginal = { download(session.items.filter { it.handle in selected }, original = true) },
        onClearSelection = { selected = emptySet() },
        onBack = onClose,
        onStop = if (busy && !stopping) ({ stopping = true; status = "Stopping after the current file…" }) else null,
    )

    viewing?.let { idx ->
        val item = session.items.getOrNull(idx) ?: return@let
        var bmp by remember(item.handle) { mutableStateOf(session.thumbs[item.handle]) }
        var stage by remember(item.handle) { mutableStateOf<String?>("Loading…") }
        LaunchedEffect(item.handle) {
            try {
                session.largeThumb(item.handle)?.let { bmp = it }
                stage = "Loading full preview…"
                session.preview(item)?.let { bmp = it }
                stage = null
            } catch (e: Exception) { stage = "Preview failed: ${e.message}" }
        }
        PhotoViewer(
            name = item.name, sizeBytes = item.size, bitmap = bmp, stage = stage, busy = busy,
            status = status, progress = progress,
            position = "${idx + 1} of ${session.items.size}",
            hasPrev = idx > 0, hasNext = idx < session.items.lastIndex,
            onPrev = { viewing = idx - 1 }, onNext = { viewing = idx + 1 },
            onDownloadJpeg = { download(listOf(item), original = false) },
            onDownloadOriginal = { download(listOf(item), original = true) },
            onClose = { viewing = null },
        )
    }
}

/**
 * Thumbnail grid. In selection mode the top bar becomes a "N selected" bar with a clear action and
 * a bottom bar offers the two save actions, so the destructive-looking save is never a tiny text link.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PhotosContent(
    items: List<PtpIp.ObjectInfo>,
    thumbs: Map<Int, Bitmap>,
    selected: Set<Int>,
    loading: Boolean,
    status: String,
    busy: Boolean,
    progress: Float? = null,
    onNeedThumb: (Int) -> Unit,
    onOpen: (Int) -> Unit,
    onSelect: (Int) -> Unit,
    onDownloadJpeg: () -> Unit,
    onDownloadOriginal: () -> Unit,
    onClearSelection: () -> Unit,
    onBack: () -> Unit,
    onStop: (() -> Unit)? = null,
) {
    val selecting = selected.isNotEmpty()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (selecting) "${selected.size} selected"
                        else "Photos" + if (items.isNotEmpty()) " (${items.size}${if (loading) "+" else ""})" else "",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = if (selecting) onClearSelection else onBack) {
                        Icon(if (selecting) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (selecting) "Clear selection" else "Back")
                    }
                },
            )
        },
        bottomBar = {
            if (selecting) {
                Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(enabled = !busy, onClick = onDownloadJpeg,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Save JPEG") }
                        Button(enabled = !busy, onClick = onDownloadOriginal,
                            modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Save NEF (RAW)") }
                    }
                }
            }
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            // Progress / status strip. Stays at a fixed height so the grid does not jump.
            if (loading || busy) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    val p = progress
                    if (busy && p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(status.ifBlank { "Reading the memory card…" }, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f).padding(top = 4.dp))
                        if (busy && onStop != null) TextButton(onClick = onStop) { Text("Stop") }
                    }
                }
            } else if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            } else if (items.isNotEmpty() && !selecting) {
                Text("Tap to open · long-press to select", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }

            when {
                items.isEmpty() && loading -> EmptyMessage(
                    "Reading the memory card…", "This can take half a minute for a full card.", showSpinner = true)
                items.isEmpty() -> EmptyMessage(
                    "No photos on the card", "Check the camera is still on, then go back and try again.")
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(items.size, key = { items[it].handle }) { idx ->
                        val item = items[idx]
                        val isSel = item.handle in selected
                        LaunchedEffect(item.handle) { if (thumbs[item.handle] == null) onNeedThumb(item.handle) }
                        val a11y = item.name +
                            (if (item.name.endsWith(".NEF", true)) ", raw" else "") +
                            (if (isSel) ", selected" else "")
                        Box(
                            Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .then(if (isSel) Modifier.border(3.dp, MaterialTheme.colorScheme.primary,
                                    MaterialTheme.shapes.small) else Modifier)
                                .semantics {
                                    contentDescription = a11y
                                    onLongClick(label = "Select") { onSelect(idx); true }
                                }
                                .combinedClickable(onClick = { onOpen(idx) }, onLongClick = { onSelect(idx) }),
                        ) {
                            thumbs[item.handle]?.let {
                                Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                            Text(
                                item.name.substringBeforeLast('.') + if (item.name.endsWith(".NEF", true)) " · RAW" else "",
                                style = MaterialTheme.typography.labelSmall, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, color = Color.White,
                                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                    .background(Color(0xA6000000)).padding(horizontal = 6.dp, vertical = 3.dp))
                            if (isSel) {
                                Box(Modifier.matchParentSize().background(Color(0x4D1F5FD6)))
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.Check, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyMessage(title: String, body: String, showSpinner: Boolean = false) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (showSpinner) {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Full-screen viewer: swipe or use the arrows to move, save the JPEG or the original NEF.
 * Always rendered with the dark scheme, since it sits on a black photo background.
 */
@Composable
fun PhotoViewer(
    name: String,
    sizeBytes: Long,
    bitmap: Bitmap?,
    stage: String?,
    busy: Boolean,
    status: String,
    progress: Float? = null,
    position: String = "",
    hasPrev: Boolean,
    hasNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDownloadJpeg: () -> Unit,
    onDownloadOriginal: () -> Unit,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        MaterialTheme(colorScheme = TagalongDarkScheme) {
            Surface(Modifier.fillMaxSize(), color = Color.Black) {
                Column(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 8.dp)) {
                    // Top bar: close + name/position
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Filled.Close, contentDescription = "Close photo", tint = Color.White)
                        }
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(name, style = MaterialTheme.typography.titleSmall, color = Color.White,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(listOf(position, "${sizeBytes / 1_000_000} MB").filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = Color(0xFFB0B8C4))
                        }
                    }

                    // Image area: horizontal swipe to change photo.
                    Box(
                        Modifier.weight(1f).fillMaxWidth().pointerInput(name) {
                            var dx = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dx = 0f },
                                onDragEnd = { if (dx > 150f && hasPrev) onPrev() else if (dx < -150f && hasNext) onNext() },
                                onHorizontalDrag = { _, d -> dx += d })
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        bitmap?.let {
                            Image(it.asImageBitmap(), name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                        stage?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White,
                                modifier = Modifier.align(Alignment.BottomCenter)
                                    .background(Color(0xA6000000), MaterialTheme.shapes.small)
                                    .padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }

                    if (busy || status.isNotBlank()) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            val p = progress
                            if (busy && p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                            else if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(status, style = MaterialTheme.typography.bodySmall, color = Color.White,
                                modifier = Modifier.padding(top = 4.dp))
                        }
                    }

                    // Bottom bar: previous / save JPEG / save NEF / next
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(enabled = hasPrev, onClick = onPrev) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous photo", tint = Color.White)
                        }
                        OutlinedButton(enabled = !busy, onClick = onDownloadJpeg, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                            Text("Save JPEG", color = Color.White)
                        }
                        Button(enabled = !busy, onClick = onDownloadOriginal, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) {
                            Text("Save NEF")
                        }
                        IconButton(enabled = hasNext, onClick = onNext) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next photo", tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

// ---- previews ----

private fun sampleItems() = listOf(
    PtpIp.ObjectInfo(1, 0x3000, 27_595_078, 6048, 4024, "_MBR0337.NEF"),
    PtpIp.ObjectInfo(2, 0x3000, 30_080_871, 6048, 4024, "_MBR0338.NEF"),
    PtpIp.ObjectInfo(3, 0x3801, 9_400_000, 6048, 4024, "_MBR0339.JPG"),
    PtpIp.ObjectInfo(4, 0x3000, 28_990_938, 6048, 4024, "_MBR0340.NEF"),
)

private fun sampleBitmap(color: Int) = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

@Preview(showBackground = true, name = "Photos grid")
@Composable
private fun PhotosContentPreview() {
    TagalongTheme {
        PhotosContent(
            items = sampleItems(),
            thumbs = mapOf(1 to sampleBitmap(0xFF6D8FB3.toInt()), 2 to sampleBitmap(0xFFB38F6D.toInt()), 3 to sampleBitmap(0xFF8FB36D.toInt())),
            selected = setOf(2), loading = false, status = "", busy = false,
            onNeedThumb = {}, onOpen = {}, onSelect = {}, onDownloadJpeg = {}, onDownloadOriginal = {},
            onClearSelection = {}, onBack = {},
        )
    }
}

@Preview(showBackground = true, name = "Photos loading card")
@Composable
private fun PhotosContentLoadingPreview() {
    TagalongTheme {
        PhotosContent(
            items = emptyList(), thumbs = emptyMap(), selected = emptySet(), loading = true, status = "", busy = false,
            onNeedThumb = {}, onOpen = {}, onSelect = {}, onDownloadJpeg = {}, onDownloadOriginal = {},
            onClearSelection = {}, onBack = {},
        )
    }
}

@Preview(showBackground = true, name = "Photos empty card")
@Composable
private fun PhotosContentEmptyPreview() {
    TagalongTheme {
        PhotosContent(
            items = emptyList(), thumbs = emptyMap(), selected = emptySet(), loading = false, status = "", busy = false,
            onNeedThumb = {}, onOpen = {}, onSelect = {}, onDownloadJpeg = {}, onDownloadOriginal = {},
            onClearSelection = {}, onBack = {},
        )
    }
}

@Preview(showBackground = true, name = "Downloading")
@Composable
private fun PhotosContentDownloadingPreview() {
    TagalongTheme {
        PhotosContent(
            items = sampleItems(), thumbs = emptyMap(), selected = setOf(1, 2), loading = false,
            status = "Saving 1 of 2 · _MBR0337.NEF", busy = true, progress = 0.25f,
            onNeedThumb = {}, onOpen = {}, onSelect = {}, onDownloadJpeg = {}, onDownloadOriginal = {},
            onClearSelection = {}, onBack = {}, onStop = {},
        )
    }
}

@Preview(showBackground = true, name = "Viewer")
@Composable
private fun PhotoViewerPreview() {
    TagalongTheme {
        PhotoViewer(
            name = "_MBR0337.NEF", sizeBytes = 27_595_078, bitmap = sampleBitmap(0xFF6D8FB3.toInt()),
            stage = "Loading full preview…", busy = false, status = "", position = "1 of 652",
            hasPrev = false, hasNext = true, onPrev = {}, onNext = {},
            onDownloadJpeg = {}, onDownloadOriginal = {}, onClose = {},
        )
    }
}

@Preview(showBackground = true, name = "Viewer (saving)")
@Composable
private fun PhotoViewerLoadingPreview() {
    TagalongTheme {
        PhotoViewer(
            name = "_MBR0338.NEF", sizeBytes = 30_080_871, bitmap = null,
            stage = "Loading…", busy = true, status = "Saving 1 of 1 · _MBR0338.NEF", progress = 0.1f,
            position = "2 of 652", hasPrev = true, hasNext = true, onPrev = {}, onNext = {},
            onDownloadJpeg = {}, onDownloadOriginal = {}, onClose = {},
        )
    }
}
