package com.drivelift.app.feature.vault.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.drivelift.app.feature.vault.VaultDataSource
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.glassBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction

private sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

/**
 * Shows one vault file inside the vault window. Everything is decrypted in memory as it is read:
 * no decrypted copy is written to storage, and the window is protected by FLAG_SECURE. The top bar
 * hides by itself on photos and videos; a tap brings it back.
 */
@Composable
fun VaultViewer(store: VaultStore, entry: VaultEntry, actions: VaultViewerActions) {
    val autoHide = entry.kind == VaultKind.IMAGE || entry.kind == VaultKind.VIDEO
    var chromeVisible by remember(entry.id) { mutableStateOf(true) }
    var touches by remember(entry.id) { mutableIntStateOf(0) }
    var rotation by remember(entry.id) { mutableIntStateOf(0) }
    LaunchedEffect(entry.id, chromeVisible, touches) {
        if (autoHide && chromeVisible) {
            delay(Tokens.Motion.VIDEO_CONTROLS_HIDE.toLong())
            chromeVisible = false
        }
    }
    val toggleChrome: () -> Unit = {
        chromeVisible = !chromeVisible
        touches++
    }
    Box(Modifier.fillMaxSize().background(GlassPalette.OledBlack).testTag("vault-viewer")) {
        when (entry.kind) {
            VaultKind.IMAGE -> VaultImageView(store, entry, rotation, onTap = toggleChrome)
            VaultKind.VIDEO, VaultKind.AUDIO -> VaultPlayer(store, entry, chromeVisible, onTap = toggleChrome, onInteract = { touches++ })
            VaultKind.PDF -> VaultPdfView(store, entry)
            VaultKind.TEXT -> VaultTextView(store, entry)
            VaultKind.OTHER -> VaultViewerNotice(
                "DriveLift cannot show this kind of file. Export a copy to open it in another app. The exported copy is not encrypted.",
            )
        }
        AnimatedVisibility(
            visible = chromeVisible || !autoHide,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            VaultViewerBar(
                entry = entry,
                showRotate = entry.kind == VaultKind.IMAGE,
                onRotate = {
                    rotation = (rotation + QUARTER_TURN) % FULL_TURN
                    touches++
                },
                actions = actions,
            )
        }
    }
}

@Composable
private fun VaultViewerBar(entry: VaultEntry, showRotate: Boolean, onRotate: () -> Unit, actions: VaultViewerActions) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassBar(Tokens.PanelShape)
            .statusBarsPadding()
            .padding(horizontal = Tokens.Tiny, vertical = Tokens.Tiny)
            .testTag("vault-viewer-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions.onClose, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-viewer-close")) {
            Icon(Icons.Outlined.Close, contentDescription = "Close")
        }
        Column(Modifier.weight(1f).padding(horizontal = Tokens.Tiny)) {
            Text(entry.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                formatBytes(context, entry.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (showRotate) {
            IconButton(onClick = onRotate, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-viewer-rotate")) {
                Icon(Icons.Outlined.RotateRight, contentDescription = "Rotate")
            }
        }
        IconButton(onClick = actions.onExport, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-viewer-export")) {
            Icon(Icons.Outlined.Download, contentDescription = "Export a copy")
        }
        IconButton(onClick = actions.onDelete, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-viewer-delete")) {
            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete from vault")
        }
    }
}

@Composable
private fun VaultViewerNotice(text: String) {
    Box(Modifier.fillMaxSize().padding(Tokens.Edge), contentAlignment = Alignment.Center) {
        GlassPanel(modifier = Modifier.widthIn(max = Tokens.ReadableWidth).testTag("vault-viewer-notice")) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(Tokens.Edge),
            )
        }
    }
}

@Composable
private fun <T> LoadBox(load: Load<T>, content: @Composable (T) -> Unit) {
    when (load) {
        Load.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Load.Failed -> VaultViewerNotice(load.message)
        is Load.Ready -> content(load.value)
    }
}

@Composable
private fun VaultImageView(store: VaultStore, entry: VaultEntry, rotation: Int, onTap: () -> Unit) {
    val load by produceState<Load<ImageBitmap>>(Load.Loading, entry.id) {
        value = withContext(Dispatchers.IO) { decodeImage(store, entry) }
    }
    LoadBox(load) { bitmap ->
        var scale by remember(entry.id) { mutableFloatStateOf(1f) }
        var offset by remember(entry.id) { mutableStateOf(Offset.Zero) }
        var box by remember { mutableStateOf(IntSize.Zero) }
        // A quarter turn swaps the picture's width and height, so it is scaled to fit again.
        val turnedFit = remember(bitmap, box, rotation) {
            if (rotation % FULL_TURN == 0 || rotation % FULL_TURN == HALF_TURN || box.width == 0 || box.height == 0) {
                1f
            } else {
                val fit = minOf(box.width.toFloat() / bitmap.width, box.height.toFloat() / bitmap.height)
                val shownW = bitmap.width * fit
                val shownH = bitmap.height * fit
                minOf(box.width / shownH, box.height / shownW)
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { box = it }
                .pointerInput(entry.id) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = {
                            if (scale > 1f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = DOUBLE_TAP_ZOOM
                            }
                        },
                    )
                }
                .pointerInput(entry.id) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, MAX_ZOOM)
                        offset = if (scale > 1f) offset + pan else Offset.Zero
                    }
                }
                .testTag("vault-image"),
        ) {
            Image(
                bitmap = bitmap,
                contentDescription = entry.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale * turnedFit
                        scaleY = scale * turnedFit
                        translationX = offset.x
                        translationY = offset.y
                        rotationZ = rotation.toFloat()
                    },
            )
        }
    }
}

private fun decodeImage(store: VaultStore, entry: VaultEntry): Load<ImageBitmap> {
    if (entry.size > MAX_IMAGE_BYTES) return Load.Failed("This picture is too large to show here. Export a copy to open it in another app.")
    return try {
        val bytes = store.openStream(entry).use { it.readBytes() }
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            var sample = 1
            while (longest / sample > MAX_IMAGE_SIDE) sample *= 2
            decoder.setTargetSampleSize(sample)
        }
        Load.Ready(bitmap.asImageBitmap())
    } catch (e: Exception) {
        Load.Failed("This picture could not be shown. Export a copy to open it in another app.")
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VaultPlayer(
    store: VaultStore,
    entry: VaultEntry,
    chromeVisible: Boolean,
    onTap: () -> Unit,
    onInteract: () -> Unit,
) {
    val context = LocalContext.current
    val player = remember(entry.id) {
        val factory = VaultDataSource.Factory({ store.openSeekable(entry) }, entry.size)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(ProgressiveMediaSource.Factory(factory))
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(Uri.parse("vault://item/${entry.id}")))
                prepare()
                playWhenReady = true
            }
    }
    var playing by remember(entry.id) { mutableStateOf(false) }
    var aspect by remember(entry.id) { mutableFloatStateOf(DEFAULT_VIDEO_ASPECT) }
    var failed by remember(entry.id) { mutableStateOf(false) }
    var position by remember(entry.id) { mutableLongStateOf(0L) }
    var duration by remember(entry.id) { mutableLongStateOf(0L) }
    var dragging by remember(entry.id) { mutableStateOf<Float?>(null) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                failed = true
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.coerceAtLeast(0L)
            delay(Tokens.Motion.VIDEO_POSITION_REFRESH.toLong())
        }
    }
    if (failed) {
        VaultViewerNotice("This file could not be played here. Export a copy to open it in another app. The exported copy is not encrypted.")
        return
    }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(entry.id) { detectTapGestures(onTap = { onTap() }) }
            .testTag("vault-player"),
    ) {
        if (entry.kind == VaultKind.VIDEO) {
            BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val wide = maxHeight.value > 0f && maxWidth.value / maxHeight.value > aspect
                AndroidView(
                    factory = { viewContext -> TextureView(viewContext).also { player.setVideoTextureView(it) } },
                    modifier = if (wide) {
                        Modifier.fillMaxHeight().aspectRatio(aspect, matchHeightConstraintsFirst = true)
                    } else {
                        Modifier.fillMaxWidth().aspectRatio(aspect)
                    },
                )
            }
        } else {
            Column(
                Modifier.fillMaxSize().padding(Tokens.Edge),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Tokens.EmptyState),
                )
                Text(
                    entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Tokens.Medium),
                )
            }
        }
        AnimatedVisibility(
            visible = chromeVisible || entry.kind == VaultKind.AUDIO,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .glassBar(Tokens.PanelShape)
                    .navigationBarsPadding()
                    .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny)
                    .testTag("vault-player-controls"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        onInteract()
                        if (player.isPlaying) {
                            player.pause()
                        } else {
                            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                            player.play()
                        }
                    },
                    modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-player-play"),
                ) {
                    Icon(
                        if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = if (playing) "Pause" else "Play",
                    )
                }
                Slider(
                    value = dragging ?: position.toFloat(),
                    onValueChange = {
                        dragging = it
                        onInteract()
                    },
                    onValueChangeFinished = {
                        dragging?.let { player.seekTo(it.toLong()) }
                        dragging = null
                    },
                    valueRange = 0f..maxOf(duration.toFloat(), 1f),
                    modifier = Modifier.weight(1f).padding(horizontal = Tokens.Small),
                )
                Text(
                    clock(position) + " / " + clock(duration),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

private fun clock(ms: Long): String {
    val total = ms / MILLIS_PER_SECOND
    val h = total / SECONDS_PER_HOUR
    val m = (total % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val s = total % SECONDS_PER_MINUTE
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** A PDF held in anonymous memory (memfd), never in a file. Pages render one at a time. */
private class VaultPdf(private val renderer: PdfRenderer, val pageRatios: List<Float>) : Closeable {
    private val mutex = Mutex()
    private var closed = false

    suspend fun render(index: Int, widthPx: Int): ImageBitmap? = mutex.withLock {
        if (closed) return@withLock null
        val page = renderer.openPage(index)
        try {
            val height = (widthPx.toLong() * page.height / maxOf(page.width, 1)).toInt().coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(widthPx, height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap.asImageBitmap()
        } finally {
            page.close()
        }
    }

    override fun close() {
        // Waits for a page that is rendering, so the renderer is never closed under it.
        kotlinx.coroutines.runBlocking {
            mutex.withLock {
                closed = true
                runCatching { renderer.close() }
            }
        }
    }
}

private fun openPdf(store: VaultStore, entry: VaultEntry): Load<VaultPdf> {
    if (entry.size > MAX_PDF_BYTES) return Load.Failed("This PDF is too large to show here. Export a copy to open it in another app.")
    return try {
        val fd = Os.memfd_create("vault-pdf", 0)
        try {
            store.openStream(entry).use { input ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    var written = 0
                    while (written < n) written += Os.write(fd, buffer, written, n - written)
                }
            }
            Os.lseek(fd, 0L, OsConstants.SEEK_SET)
            val renderer = PdfRenderer(ParcelFileDescriptor.dup(fd))
            val ratios = (0 until minOf(renderer.pageCount, MAX_PDF_PAGES)).map { i ->
                val page = renderer.openPage(i)
                try {
                    page.width.toFloat() / maxOf(page.height, 1)
                } finally {
                    page.close()
                }
            }
            Load.Ready(VaultPdf(renderer, ratios))
        } finally {
            Os.close(fd)
        }
    } catch (e: Exception) {
        Load.Failed("This PDF could not be shown. Export a copy to open it in another app.")
    }
}

@Composable
private fun VaultPdfView(store: VaultStore, entry: VaultEntry) {
    val load by produceState<Load<VaultPdf>>(Load.Loading, entry.id) {
        value = withContext(Dispatchers.IO) { openPdf(store, entry) }
    }
    val doc = (load as? Load.Ready)?.value
    DisposableEffect(doc) {
        onDispose { doc?.close() }
    }
    LoadBox(load) { pdf ->
        val density = LocalDensity.current
        val widthPx = with(density) {
            minOf(LocalConfiguration.current.screenWidthDp, MAX_PDF_WIDTH_DP).toFloat() * this.density
        }.toInt().coerceAtLeast(1)
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("vault-pdf"),
            contentPadding = PaddingValues(top = Tokens.ViewerTopClearance, bottom = Tokens.Section, start = Tokens.Small, end = Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(pdf.pageRatios.size) { index ->
                val page by produceState<ImageBitmap?>(null, pdf, index, widthPx) {
                    value = withContext(Dispatchers.IO) { runCatching { pdf.render(index, widthPx) }.getOrNull() }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .widthIn(max = Tokens.ReadableWidth)
                        .aspectRatio(pdf.pageRatios[index].coerceIn(MIN_PAGE_RATIO, MAX_PAGE_RATIO))
                        .background(GlassPalette.Well),
                    contentAlignment = Alignment.Center,
                ) {
                    val bitmap = page
                    if (bitmap != null) {
                        Image(bitmap, contentDescription = "Page ${index + 1}", modifier = Modifier.fillMaxSize())
                    } else {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultTextView(store: VaultStore, entry: VaultEntry) {
    val load by produceState<Load<String>>(Load.Loading, entry.id) {
        value = withContext(Dispatchers.IO) {
            try {
                val bytes = store.openStream(entry).use { input ->
                    val buffer = ByteArray(MAX_TEXT_BYTES)
                    var total = 0
                    while (total < buffer.size) {
                        val n = input.read(buffer, total, buffer.size - total)
                        if (n < 0) break
                        total += n
                    }
                    buffer.copyOf(total)
                }
                val decoder = Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                val text: CharBuffer = decoder.decode(ByteBuffer.wrap(bytes))
                val more = if (entry.size > bytes.size) "\n\nOnly the start of this file is shown. Export a copy to read all of it." else ""
                Load.Ready(text.toString() + more)
            } catch (e: Exception) {
                Load.Failed("This file could not be shown. Export a copy to open it in another app.")
            }
        }
    }
    LoadBox(load) { text ->
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = Tokens.ViewerTopClearance, start = Tokens.Gutter, end = Tokens.Gutter, bottom = Tokens.Section)
                .testTag("vault-text"),
        )
    }
}

private const val QUARTER_TURN = 90
private const val HALF_TURN = 180
private const val FULL_TURN = 360
private const val DOUBLE_TAP_ZOOM = 2.5f
private const val MAX_ZOOM = 6f
private const val MAX_IMAGE_SIDE = 4096
private const val MAX_IMAGE_BYTES = 80L * 1024 * 1024
private const val MAX_PDF_BYTES = 150L * 1024 * 1024
private const val MAX_PDF_PAGES = 2000
private const val MAX_PDF_WIDTH_DP = 720
private const val MIN_PAGE_RATIO = 0.2f
private const val MAX_PAGE_RATIO = 5f
private const val MAX_TEXT_BYTES = 256 * 1024
private const val COPY_BUFFER_BYTES = 64 * 1024
private const val DEFAULT_VIDEO_ASPECT = 16f / 9f
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L
