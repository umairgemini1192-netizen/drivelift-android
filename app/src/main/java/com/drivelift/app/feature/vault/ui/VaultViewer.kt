package com.drivelift.app.feature.vault.ui

import android.graphics.ImageDecoder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex
import androidx.media3.common.util.UnstableApi
import com.drivelift.app.data.readTextPreview
import com.drivelift.app.feature.vault.VaultDataSource
import com.drivelift.app.feature.vault.VaultMediaDataSource
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.ui.AppViewModel
import com.drivelift.app.ui.AudioPlayerView
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.ImageToolsBar
import com.drivelift.app.ui.ImageTransformState
import com.drivelift.app.ui.PdfDocumentView
import com.drivelift.app.ui.TextDocumentView
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.VideoFloatingClose
import com.drivelift.app.ui.VideoMenuItem
import com.drivelift.app.ui.VideoPlayer
import com.drivelift.app.ui.VideoProblem
import com.drivelift.app.ui.VideoSource
import com.drivelift.app.ui.ViewerNoticeCard
import com.drivelift.app.ui.ZoomableImage
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.glassBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/**
 * Shows one vault file inside the vault window with the app's shared viewers: the app's video
 * player (speed, frame step, turn, snapshot), its audio player, its photo zoom and tools, and its
 * PDF and text viewers. Everything is decrypted in memory as it is read: no decrypted copy is
 * written to storage, and the window is protected by FLAG_SECURE. A snapshot of a vault video is
 * encrypted into the vault ([saveFrame]), never saved to Pictures.
 */
@Composable
fun VaultViewer(
    appVm: AppViewModel,
    store: VaultStore,
    entry: VaultEntry,
    actions: VaultViewerActions,
    saveFrame: suspend (android.graphics.Bitmap, String, Long) -> Unit,
    saveEditedVideo: ((java.io.File, String, () -> Boolean, () -> Boolean) -> com.drivelift.app.ui.ClipPublishOutcome)? = null,
) {
    var chromeVisible by remember(entry.id) { mutableStateOf(true) }
    var touches by remember(entry.id) { mutableIntStateOf(0) }
    val autoHide = entry.kind == VaultKind.IMAGE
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
        if (entry.kind == VaultKind.VIDEO) {
            // The app's video player brings its own controls and close button.
            var videoFullScreen by remember(entry.id) { mutableStateOf(true) }
            VaultVideo(appVm, store, entry, actions, saveFrame, saveEditedVideo, onChrome = { chromeVisible = it }, onFullScreen = { videoFullScreen = it })
            if (chromeVisible) {
                VideoFloatingClose(
                    onClose = actions.onClose,
                    framed = !videoFullScreen,
                    modifier = Modifier.align(Alignment.TopStart).zIndex(2f),
                )
            }
        } else {
            when (entry.kind) {
                VaultKind.IMAGE -> VaultImage(store, entry, chromeVisible, onTap = toggleChrome, onTouch = { touches++ })
                VaultKind.AUDIO -> AudioPlayerView(
                    key = entry.id,
                    uri = vaultUri(entry),
                    displayName = entry.name,
                    secondaryLabel = "Export a copy",
                    onSecondary = actions.onExport,
                    dataSourceFactory = VaultDataSource.Factory({ store.openSeekable(entry) }, entry.size),
                )
                VaultKind.PDF -> if (entry.size > MAX_PDF_BYTES) {
                    VaultViewerNotice("This PDF is too large to show here. Export a copy to open it in another app.")
                } else {
                    PdfDocumentView(
                        key = entry.id,
                        open = { inMemoryCopy(store, entry) },
                        externalLabel = "Export a copy",
                        onOpenExternally = actions.onExport,
                    )
                }
                VaultKind.TEXT -> TextDocumentView(entry.id) { readTextPreview(store.openStream(entry), entry.size) }
                else -> VaultViewerNotice(
                    "DriveLift cannot show this kind of file. Export a copy to open it in another app. The exported copy is not encrypted.",
                )
            }
            AnimatedVisibility(
                visible = chromeVisible || !autoHide,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                VaultViewerBar(entry = entry, actions = actions)
            }
        }
    }
}

/** The vault video in the app's one video player, with the vault's own actions in its More menu. */
@OptIn(UnstableApi::class)
@Composable
private fun VaultVideo(
    appVm: AppViewModel,
    store: VaultStore,
    entry: VaultEntry,
    actions: VaultViewerActions,
    saveFrame: suspend (android.graphics.Bitmap, String, Long) -> Unit,
    saveEditedVideo: ((java.io.File, String, () -> Boolean, () -> Boolean) -> com.drivelift.app.ui.ClipPublishOutcome)?,
    onChrome: (Boolean) -> Unit,
    onFullScreen: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var problem by remember(entry.id) { mutableStateOf<VideoProblem?>(null) }
    var reload by remember(entry.id) { mutableIntStateOf(0) }
    val source = remember(entry.id, reload) {
        VideoSource(
            key = "vault:${entry.id}",
            name = entry.name,
            uri = vaultUri(entry).toString(),
            dataSourceFactory = VaultDataSource.Factory({ store.openSeekable(entry) }, entry.size),
            local = true,
            // Fails closed: no bookmarks, drafts, Compare or PiP for vault files.
            restricted = true,
            sizeBytes = entry.size,
            openMediaDataSource = { VaultMediaDataSource({ store.openSeekable(entry) }, entry.size) },
        )
    }
    Box(Modifier.fillMaxSize().background(GlassPalette.OledBlack), contentAlignment = Alignment.Center) {
        val p = problem
        if (p == null) {
            VideoPlayer(
                appVm,
                source,
                onProblem = { problem = it },
                onChromeVisibleChange = onChrome,
                onFullScreenChange = onFullScreen,
                infoLine = "${entry.name}  ·  ${formatBytes(context, entry.size)}",
                menuItems = listOf(
                    VideoMenuItem("Move to Drive", "video-menu-move-to-drive", Icons.Outlined.CloudUpload, actions.onMoveToDrive),
                    VideoMenuItem("Move to a phone folder", "video-menu-move-to-phone", Icons.AutoMirrored.Outlined.DriveFileMove, actions.onMoveToPhone),
                    VideoMenuItem("Export a copy", "video-menu-export", Icons.Outlined.Download, actions.onExport),
                    VideoMenuItem("Delete from vault", "video-menu-delete", Icons.Outlined.DeleteOutline, actions.onDelete),
                ),
                saveFrame = saveFrame,
                saveEditedVideo = saveEditedVideo,
            )
        } else {
            ViewerNoticeCard(
                title = "Could not play video",
                body = (p as? VideoProblem.Failed)?.message ?: "This video could not be read from the vault.",
                primaryLabel = "Try again",
                onPrimary = {
                    problem = null
                    reload++
                },
                secondaryLabel = "Export a copy",
                onSecondary = actions.onExport,
            )
        }
    }
}

/** A vault photo with the app's shared zoom, turn and tools. */
@Composable
private fun VaultImage(store: VaultStore, entry: VaultEntry, chromeVisible: Boolean, onTap: () -> Unit, onTouch: () -> Unit) {
    val load by produceState<ImageLoad>(ImageLoad.Loading, entry.id) {
        value = withContext(Dispatchers.IO) { decodeImage(store, entry) }
    }
    val transform = remember(entry.id) { ImageTransformState() }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged { viewport = it }, contentAlignment = Alignment.Center) {
        when (val l = load) {
            ImageLoad.Loading -> CircularProgressIndicator()
            is ImageLoad.Failed -> VaultViewerNotice(l.message)
            is ImageLoad.Ready -> {
                Box(Modifier.fillMaxSize().testTag("vault-image")) {
                    ZoomableImage(
                        bitmap = l.bitmap,
                        contentDescription = entry.name,
                        key = entry.id,
                        transform = transform,
                        onTap = onTap,
                    ) { viewport }
                }
                AnimatedVisibility(
                    visible = chromeVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Box(Modifier.fillMaxWidth()) {
                        ImageToolsBar(transform = transform, viewport = { viewport.also { onTouch() } })
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultViewerBar(entry: VaultEntry, actions: VaultViewerActions) {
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
        IconButton(onClick = actions.onMoveToDrive, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-viewer-move")) {
            Icon(Icons.Outlined.CloudUpload, contentDescription = "Move to Drive")
        }
        IconButton(onClick = actions.onMoveToPhone, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-viewer-move-to-phone")) {
            Icon(Icons.AutoMirrored.Outlined.DriveFileMove, contentDescription = "Move to a phone folder")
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

private sealed interface ImageLoad {
    data object Loading : ImageLoad
    data class Ready(val bitmap: ImageBitmap) : ImageLoad
    data class Failed(val message: String) : ImageLoad
}

/** The address the players are given for a vault file; only the vault's own data source reads it. */
private fun vaultUri(entry: VaultEntry): Uri = Uri.parse("vault://item/${entry.id}")

private fun decodeImage(store: VaultStore, entry: VaultEntry): ImageLoad {
    if (entry.size > MAX_IMAGE_BYTES) return ImageLoad.Failed("This picture is too large to show here. Export a copy to open it in another app.")
    return try {
        val bytes = store.openStream(entry).use { it.readBytes() }
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            var sample = 1
            while (longest / sample > MAX_IMAGE_SIDE) sample *= 2
            decoder.setTargetSampleSize(sample)
        }
        ImageLoad.Ready(bitmap.asImageBitmap())
    } catch (e: Exception) {
        ImageLoad.Failed("This picture could not be shown. Export a copy to open it in another app.")
    }
}

/**
 * The decrypted file in anonymous memory (memfd), never in a file, as a descriptor the app's PDF
 * viewer can read and seek. The viewer owns and closes it.
 */
private fun inMemoryCopy(store: VaultStore, entry: VaultEntry): ParcelFileDescriptor {
    val fd = Os.memfd_create("vault-doc", 0)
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
        return ParcelFileDescriptor.dup(fd)
    } finally {
        Os.close(fd)
    }
}

private const val MAX_IMAGE_SIDE = 4096
private const val MAX_IMAGE_BYTES = 80L * 1024 * 1024
private const val MAX_PDF_BYTES = 150L * 1024 * 1024
private const val COPY_BUFFER_BYTES = 64 * 1024
