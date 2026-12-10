package com.drivelift.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.drivelift.app.data.InAppViewerKind
import com.drivelift.app.data.LocalFileOpener
import com.drivelift.app.data.TEXT_VIEWER_MAX_BYTES
import com.drivelift.app.data.TextPreview
import com.drivelift.app.data.ZipBrowse
import com.drivelift.app.data.ZipListResult
import com.drivelift.app.data.ZipViewerRow
import com.drivelift.app.data.fileExtensionLower
import com.drivelift.app.data.fileZipSource
import com.drivelift.app.data.inAppViewerKind
import com.drivelift.app.data.pdfPageHeightPx
import com.drivelift.app.data.pdfRenderWidthPx
import com.drivelift.app.data.readTextPreview
import com.drivelift.app.data.resolveLocalMimeType
import com.drivelift.app.data.zipViewerRows
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DrivePreviewKind
import com.drivelift.app.drive.classifyDriveFile
import com.drivelift.app.drive.driveContentVersion
import com.drivelift.app.transfer.describeError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max

/**
 * In-app viewers for files that are not photos or videos (owner request, 10 December 2026): PDF
 * pages with pinch zoom, plain text and code, audio playback and a ZIP contents list. Drive files
 * are downloaded to the app's cache first; phone files are read where they are. Everything is
 * read only: nothing here writes to, moves or deletes the user's files.
 */

/** Drive files larger than this keep the details card instead of downloading into the viewer. */
internal const val DRIVE_IN_APP_MAX_BYTES = 300L * 1024L * 1024L

/** The furthest a PDF page can be zoomed in. */
private const val PDF_MAX_ZOOM = 5f

/** The zoom a double tap on a PDF page goes to. */
private const val PDF_DOUBLE_TAP_ZOOM = 2.5f

/**
 * Which in-app viewer opens a Drive file, or null when it has none of its own. Google Docs,
 * Sheets and Slides open as their PDF export. Photos, videos, folders and other Google-native
 * types (Forms, Sites) are null.
 */
internal fun driveInAppViewerKind(file: DriveFile): InAppViewerKind? {
    if (file.isFolder) return null
    return when (classifyDriveFile(file)) {
        DrivePreviewKind.IMAGE, DrivePreviewKind.VIDEO -> null
        DrivePreviewKind.PDF, DrivePreviewKind.WORKSPACE_PDF_EXPORT -> InAppViewerKind.PDF
        DrivePreviewKind.UNSUPPORTED ->
            if (file.mimeType.lowercase().startsWith("application/vnd.google-apps.")) null
            else inAppViewerKind(file.name, file.mimeType)
    }
}

/** What a phone file opens in, inside DriveLift. */
internal sealed interface LocalInAppKind {
    data object Image : LocalInAppKind
    data object Video : LocalInAppKind
    data class Document(val kind: InAppViewerKind) : LocalInAppKind
}

private val LOCAL_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")

/** Which viewer opens a phone file named [name] of type [mimeType]; null opens it in another app. */
internal fun localInAppKind(name: String, mimeType: String): LocalInAppKind? {
    val mime = mimeType.lowercase().trim()
    val ext = fileExtensionLower(name)
    return when {
        ext in LOCAL_IMAGE_EXTENSIONS || (mime.startsWith("image/") && ext !in setOf("svg", "ico", "tif", "tiff")) ->
            LocalInAppKind.Image
        mime.startsWith("video/") -> LocalInAppKind.Video
        else -> inAppViewerKind(name, mimeType)?.let { LocalInAppKind.Document(it) }
    }
}

/** A short type label for the viewer's top bar. */
internal fun inAppKindLabel(kind: InAppViewerKind, name: String): String = when (kind) {
    InAppViewerKind.PDF -> "PDF"
    InAppViewerKind.ZIP -> "ZIP archive"
    InAppViewerKind.AUDIO -> "Audio"
    InAppViewerKind.TEXT -> fileExtensionLower(name).uppercase().ifBlank { "Text" }
}

/** Shows [file] in the viewer for [kind]. The caller draws the backdrop and the top bar. */
@Composable
internal fun InAppDocumentContent(
    file: File,
    kind: InAppViewerKind,
    displayName: String,
    externalLabel: String,
    onOpenExternally: () -> Unit,
) {
    when (kind) {
        InAppViewerKind.PDF -> PdfPagesView(file, externalLabel, onOpenExternally)
        InAppViewerKind.TEXT -> TextFileView(file)
        InAppViewerKind.AUDIO -> AudioFileView(file, displayName, externalLabel, onOpenExternally)
        InAppViewerKind.ZIP -> ZipContentsView(file, externalLabel, onOpenExternally)
    }
}

// ---------------------------------------------------------------------------------------------
// Drive: download into the cache, then show.

private sealed interface DriveDocState {
    data object Loading : DriveDocState
    data class Ready(val file: File) : DriveDocState
    data object AuthExpired : DriveDocState
    data class Error(val message: String) : DriveDocState
}

/**
 * The body of the Drive viewer for a file that has an in-app viewer: downloads it to the app's
 * cache with progress, then shows it. A file larger than [DRIVE_IN_APP_MAX_BYTES] shows
 * [tooLarge] instead (the details card with Download and open and Open in Google Drive).
 */
@Composable
internal fun DriveInAppDocument(
    vm: AppViewModel,
    file: DriveFile,
    kind: InAppViewerKind,
    onOpenExternally: () -> Unit,
    onClose: () -> Unit,
    tooLarge: @Composable () -> Unit,
) {
    if (file.size > DRIVE_IN_APP_MAX_BYTES) {
        tooLarge()
        return
    }
    val version = driveContentVersion(file)
    var state by remember(file.id, version) { mutableStateOf<DriveDocState>(DriveDocState.Loading) }
    var reload by remember(file.id, version) { mutableIntStateOf(0) }
    var loaded by remember(file.id, version) { mutableLongStateOf(0L) }
    var total by remember(file.id, version) { mutableLongStateOf(0L) }

    LaunchedEffect(file.id, version, reload) {
        state = DriveDocState.Loading
        loaded = 0L
        total = file.size
        state = try {
            val cached = withContext(Dispatchers.IO) {
                vm.downloadDriveFileToCache(file) { done, all ->
                    loaded = done
                    if (all > 0) total = all
                }
            }
            DriveDocState.Ready(cached)
        } catch (e: CancellationException) {
            throw e
        } catch (_: AuthRequiredException) {
            DriveDocState.AuthExpired
        } catch (e: Exception) {
            DriveDocState.Error(describeError(e))
        }
    }

    Box(Modifier.fillMaxSize().testTag("drive-document-viewer"), contentAlignment = Alignment.Center) {
        when (val s = state) {
            DriveDocState.Loading -> GlassPanel(modifier = Modifier.padding(Tokens.Edge), shape = Tokens.PanelShape) {
                Column(Modifier.padding(Tokens.Edge), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (total > 0 && loaded > 0) {
                        LinearProgressIndicator(
                            progress = { (loaded.toFloat() / total).coerceIn(0f, 1f) },
                            modifier = Modifier.width(Tokens.ViewerProgressWidth),
                        )
                    } else {
                        CircularProgressIndicator()
                    }
                    Spacer(Modifier.height(Tokens.Medium))
                    Text("Opening ${file.name}", style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = onClose, modifier = Modifier.padding(top = Tokens.Tiny)) { Text("Cancel") }
                }
            }
            DriveDocState.AuthExpired -> ViewerNoticeCard(
                title = "Google Drive authorization expired",
                body = "Sign in to your connected Google Drive account again to open this file.",
                primaryLabel = "Reconnect",
                onPrimary = { vm.connectDrive(interactive = true) },
                secondaryLabel = "Try again",
                onSecondary = { reload++ },
            )
            is DriveDocState.Error -> ViewerNoticeCard(
                title = "Could not open this file",
                body = s.message,
                primaryLabel = "Try again",
                onPrimary = { reload++ },
                secondaryLabel = "Open in Google Drive",
                onSecondary = onOpenExternally,
            )
            is DriveDocState.Ready -> InAppDocumentContent(
                file = s.file,
                kind = kind,
                displayName = file.name,
                externalLabel = "Open in Google Drive",
                onOpenExternally = onOpenExternally,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Phone files from the file explorer.

/**
 * Full-screen viewer for a file picked in the phone's file explorer: photos, videos, PDFs, text,
 * audio and ZIP archives open here. Share and Open in another app stay in the top bar.
 */
@Composable
internal fun LocalFileViewer(
    vm: AppViewModel,
    path: String,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val file = remember(path) { File(path) }
    val name = file.name
    val mime = remember(path) { resolveLocalMimeType(name) }
    val kind = remember(path) { localInAppKind(name, mime) }
    val size = remember(path) { file.length() }
    val openElsewhere: () -> Unit = {
        LocalFileOpener.openFile(context, file, mime)?.let { vm.messages.tryEmit(it) }
    }
    val share: () -> Unit = { shareLocalFile(context, file, mime)?.let { vm.messages.tryEmit(it) } }
    var chromeVisible by remember(path) { mutableStateOf(true) }
    var videoFullScreen by remember(path) { mutableStateOf(true) }

    when (kind) {
        LocalInAppKind.Video -> Box(
            Modifier.fillMaxSize().background(GlassPalette.OledBlack).testTag("local-file-video"),
        ) {
            Box(Modifier.fillMaxSize().viewerPointerBarrier())
            LocalFileVideo(
                vm = vm,
                file = file,
                onOpenExternally = openElsewhere,
                onShare = share,
                onChromeVisibleChange = { chromeVisible = it },
                onFullScreenChange = { videoFullScreen = it },
            )
            if (chromeVisible) {
                VideoFloatingClose(
                    onClose = onClose,
                    framed = !videoFullScreen,
                    modifier = Modifier.align(Alignment.TopStart).zIndex(2f),
                )
            }
        }

        LocalInAppKind.Image -> {
            val transform = remember(path) { ImageTransformState() }
            Box(Modifier.fillMaxSize().background(GlassPalette.OledBlack).testTag("local-file-image")) {
                Box(Modifier.fillMaxSize().viewerPointerBarrier())
                LocalFileImage(file = file, transform = transform, onClose = onClose, onOpenExternally = openElsewhere)
                ViewerTopBar(
                    title = name,
                    subtitle = buildString {
                        append(mime.substringAfter('/', "Photo").uppercase())
                        if (size > 0) append("  ·  ${formatBytes(context, size)}")
                    },
                    showResetZoom = transform.scale > 1.05f,
                    onResetZoom = { transform.reset() },
                    onClose = onClose,
                    externalLabel = "Open in another app",
                    onOpenExternally = openElsewhere,
                    modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                    onShare = share,
                    showTopScrim = true,
                )
            }
        }

        is LocalInAppKind.Document -> GlassBackdrop {
            Box(Modifier.fillMaxSize().testTag("local-file-document")) {
                Box(Modifier.fillMaxSize().viewerPointerBarrier())
                InAppDocumentContent(
                    file = file,
                    kind = kind.kind,
                    displayName = name,
                    externalLabel = "Open in another app",
                    onOpenExternally = openElsewhere,
                )
                ViewerTopBar(
                    title = name,
                    subtitle = buildString {
                        append(inAppKindLabel(kind.kind, name))
                        if (size > 0) append("  ·  ${formatBytes(context, size)}")
                    },
                    showResetZoom = false,
                    onResetZoom = {},
                    onClose = onClose,
                    externalLabel = "Open in another app",
                    onOpenExternally = openElsewhere,
                    modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                    onShare = share,
                )
            }
        }

        null -> {
            // Not expected: the explorer opens only files that have a viewer here.
            LaunchedEffect(path) {
                openElsewhere()
                onClose()
            }
        }
    }
}

/** Shares a phone file through Android's standard chooser. Null on success, else what went wrong. */
internal fun shareLocalFile(context: Context, file: File, mimeType: String): String? {
    val uri = try {
        LocalFileOpener.buildFileProviderUri(context, file)
    } catch (_: IllegalArgumentException) {
        return "DriveLift could not share this file path with another app."
    }
    val send = Intent(Intent.ACTION_SEND)
        .setType(mimeType.ifBlank { "application/octet-stream" })
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return try {
        context.startActivity(Intent.createChooser(send, "Share ${file.name}"))
        null
    } catch (_: ActivityNotFoundException) {
        "No app on this phone can share this file."
    }
}

private sealed interface LocalPhotoState {
    data object Loading : LocalPhotoState
    data class Ready(val bitmap: ImageBitmap) : LocalPhotoState
    data class Error(val message: String) : LocalPhotoState
}

@Composable
private fun LocalFileImage(
    file: File,
    transform: ImageTransformState,
    onClose: () -> Unit,
    onOpenExternally: () -> Unit,
) {
    var state by remember(file.path) { mutableStateOf<LocalPhotoState>(LocalPhotoState.Loading) }
    var reload by remember(file.path) { mutableIntStateOf(0) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(file.path, reload) {
        state = LocalPhotoState.Loading
        state = try {
            val length = withContext(Dispatchers.IO) { file.length() }
            if (length > MAX_IMAGE_VIEWER_BYTES) {
                LocalPhotoState.Error("This photo is larger than DriveLift's viewer opens (32 MB). You can open it in another app.")
            } else {
                val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                decodeSampledImageBitmap(bytes, MAX_IMAGE_DECODE_EDGE)?.let { LocalPhotoState.Ready(it) }
                    ?: LocalPhotoState.Error("This phone could not decode this photo's format. You can open it in another app.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LocalPhotoState.Error("The photo could not be read from this phone. It may have been moved or deleted.")
        }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { boxSize = it }, contentAlignment = Alignment.Center) {
        when (val s = state) {
            is LocalPhotoState.Ready -> ZoomableImage(
                bitmap = s.bitmap,
                contentDescription = file.name,
                key = file.path,
                transform = transform,
                onDismiss = onClose,
            ) { boxSize }
            LocalPhotoState.Loading -> CircularProgressIndicator()
            is LocalPhotoState.Error -> ViewerNoticeCard(
                title = "Could not open photo",
                body = s.message,
                primaryLabel = "Try again",
                onPrimary = { reload++ },
                secondaryLabel = "Open in another app",
                onSecondary = onOpenExternally,
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LocalFileVideo(
    vm: AppViewModel,
    file: File,
    onOpenExternally: () -> Unit,
    onShare: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit,
    onFullScreenChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var problem by remember(file.path) { mutableStateOf<VideoProblem?>(null) }
    var reload by remember(file.path) { mutableIntStateOf(0) }
    val source = remember(file.path, reload) {
        VideoSource(
            key = "file:${file.path}",
            name = file.name,
            uri = Uri.fromFile(file).toString(),
            dataSourceFactory = DefaultDataSource.Factory(context),
            local = true,
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val p = problem
        if (p == null) {
            VideoPlayer(
                vm,
                source,
                onProblem = { problem = it },
                onChromeVisibleChange = onChromeVisibleChange,
                onFullScreenChange = onFullScreenChange,
                infoLine = buildString {
                    append(file.name)
                    val size = file.length()
                    if (size > 0) append("  ·  ${formatBytes(context, size)}")
                },
                menuItems = listOf(
                    VideoMenuItem("Share", "video-menu-share", Icons.Outlined.Share, onShare),
                    VideoMenuItem("Open in another app", "video-menu-open", Icons.AutoMirrored.Outlined.OpenInNew, onOpenExternally),
                ),
            )
        } else {
            ViewerNoticeCard(
                title = "Could not play video",
                body = (p as? VideoProblem.Failed)?.message ?: LOCAL_VIDEO_UNREADABLE,
                primaryLabel = "Try again",
                onPrimary = {
                    problem = null
                    reload++
                },
                secondaryLabel = "Open in another app",
                onSecondary = onOpenExternally,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// PDF

/**
 * One open PDF. [PdfRenderer] allows one page open at a time and is not thread safe, so every
 * use goes through [lock]. Closing waits for a page being drawn to finish.
 */
private class OpenPdf(private val descriptor: ParcelFileDescriptor, private val renderer: PdfRenderer) {
    private val lock = Any()
    private var closed = false

    /** Page sizes in points, read once when the file is opened. */
    val pageSizes: List<IntSize> = (0 until renderer.pageCount).map { index ->
        val page = renderer.openPage(index)
        try {
            IntSize(page.width, page.height)
        } finally {
            page.close()
        }
    }

    fun render(index: Int, widthPx: Int): Bitmap = synchronized(lock) {
        if (closed) throw IOException("The PDF is closed")
        val page = renderer.openPage(index)
        try {
            val heightPx = pdfPageHeightPx(widthPx, page.width, page.height)
            val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        } finally {
            page.close()
        }
    }

    fun close() {
        synchronized(lock) {
            if (!closed) {
                closed = true
                runCatching { renderer.close() }
                runCatching { descriptor.close() }
            }
        }
    }

    companion object {
        fun open(file: File): OpenPdf {
            val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var renderer: PdfRenderer? = null
            try {
                renderer = PdfRenderer(descriptor)
                // Every real PDF has at least one page; none means Android could not read it.
                if (renderer.pageCount <= 0) throw IOException("The PDF has no readable pages")
                return OpenPdf(descriptor, renderer)
            } catch (e: Throwable) {
                runCatching { renderer?.close() }
                runCatching { descriptor.close() }
                throw e
            }
        }
    }
}

private sealed interface PdfState {
    data object Loading : PdfState
    data class Ready(val pdf: OpenPdf) : PdfState
    data class Error(val message: String) : PdfState
}

/** Pinch zoom and sideways pan over the page list; the list itself scrolls up and down. */
@Stable
private class PdfZoomState {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    fun transform(zoom: Float, pan: Offset, bounds: IntSize) {
        val next = (scale * zoom).coerceIn(1f, PDF_MAX_ZOOM)
        scale = next
        offset = clamp(offset + pan, bounds)
    }

    fun panBy(pan: Offset, bounds: IntSize) {
        offset = clamp(offset + Offset(pan.x, 0f), bounds)
    }

    fun toggle() {
        if (scale > 1.05f) {
            scale = 1f
            offset = Offset.Zero
        } else {
            scale = PDF_DOUBLE_TAP_ZOOM
            offset = Offset.Zero
        }
    }

    private fun clamp(o: Offset, bounds: IntSize): Offset {
        if (scale <= 1.01f) return Offset.Zero
        val maxX = bounds.width * (scale - 1f) / 2f
        val maxY = bounds.height * (scale - 1f) / 2f
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
}

@Composable
private fun PdfPagesView(file: File, externalLabel: String, onOpenExternally: () -> Unit) {
    var state by remember(file.path) { mutableStateOf<PdfState>(PdfState.Loading) }
    var reload by remember(file.path) { mutableIntStateOf(0) }

    LaunchedEffect(file.path, reload) {
        state = PdfState.Loading
        // Set inside the IO block, so a PDF that finishes opening after the viewer closed is
        // still known here and can be closed. Once state holds it, the DisposableEffect owns it.
        var opened: OpenPdf? = null
        state = try {
            withContext(Dispatchers.IO) { opened = OpenPdf.open(file) }
            PdfState.Ready(checkNotNull(opened))
        } catch (e: CancellationException) {
            opened?.close()
            throw e
        } catch (_: SecurityException) {
            PdfState.Error("This PDF is protected with a password, which DriveLift's viewer cannot open.")
        } catch (_: Throwable) {
            // Includes errors from Android's PDF library itself, so a bad file never crashes the app.
            PdfState.Error("This PDF could not be read. It may be damaged or not a PDF.")
        }
    }
    val ready = state as? PdfState.Ready
    DisposableEffect(ready) {
        onDispose { ready?.pdf?.close() }
    }

    when (val s = state) {
        PdfState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is PdfState.Error -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ViewerNoticeCard(
                title = "Could not open this PDF",
                body = s.message,
                primaryLabel = externalLabel,
                onPrimary = onOpenExternally,
                secondaryLabel = "Try again",
                onSecondary = { reload++ },
            )
        }
        is PdfState.Ready -> PdfPageList(s.pdf)
    }
}

@Composable
private fun PdfPageList(pdf: OpenPdf) {
    val pageCount = pdf.pageSizes.size
    val zoom = remember(pdf) { PdfZoomState() }
    val listState = rememberLazyListState()
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    val currentPage by remember(pdf) {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceIn(1, max(1, pageCount)) }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .testTag("pdf-viewer")
            .onSizeChanged { bounds = it }
            .pointerInput(pdf) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            zoom.transform(event.calculateZoom(), event.calculatePan(), bounds)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (pressed == 1 && zoom.scale > 1.01f) {
                            // Sideways drags pan the zoomed page; the list keeps scrolling up and down.
                            zoom.panBy(event.calculatePan(), bounds)
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(pdf) {
                detectTapGestures(onDoubleTap = { zoom.toggle() })
            },
    ) {
        val renderWidth = pdfRenderWidthPx(constraints.maxWidth)
        val cache = remember(pdf, renderWidth) { pdfPageCache() }
        if (pageCount == 0) {
            Text(
                "This PDF has no pages.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.offset.x
                        translationY = zoom.offset.y
                    },
                contentPadding = PaddingValues(
                    top = Tokens.ViewerTopClearance,
                    start = Tokens.Small,
                    end = Tokens.Small,
                    bottom = Tokens.PlayerLead + Tokens.Edge,
                ),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                items(pageCount, key = { it }) { index ->
                    PdfPage(pdf, index, pageCount, renderWidth, cache)
                }
            }
            Text(
                "$currentPage / $pageCount",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = Tokens.Gutter)
                    .clip(Tokens.PillShape)
                    .background(GlassPalette.Well)
                    .border(Tokens.Hairline, GlassPalette.WellEdge, Tokens.PillShape)
                    .padding(horizontal = Tokens.Medium, vertical = Tokens.Tiny)
                    .testTag("pdf-page-counter"),
            )
        }
    }
}

/** Keeps recently drawn pages, sized so a long PDF cannot exhaust memory. */
private fun pdfPageCache(): LruCache<Int, Bitmap> {
    val maxKb = (minOf(48L * 1024L * 1024L, Runtime.getRuntime().maxMemory() / 6) / 1024L).toInt().coerceAtLeast(1024)
    return object : LruCache<Int, Bitmap>(maxKb) {
        override fun sizeOf(key: Int, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }
}

@Composable
private fun PdfPage(pdf: OpenPdf, index: Int, pageCount: Int, renderWidth: Int, cache: LruCache<Int, Bitmap>) {
    val size = pdf.pageSizes[index]
    val ratio = if (size.width > 0 && size.height > 0) size.width.toFloat() / size.height else 1f / 1.414f
    var bitmap by remember(pdf, index, renderWidth) { mutableStateOf<ImageBitmap?>(cache.get(index)?.asImageBitmap()) }
    var failed by remember(pdf, index, renderWidth) { mutableStateOf(false) }
    LaunchedEffect(pdf, index, renderWidth) {
        if (bitmap != null) return@LaunchedEffect
        try {
            val drawn = withContext(Dispatchers.IO) { pdf.render(index, renderWidth) }
            cache.put(index, drawn)
            bitmap = drawn.asImageBitmap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            failed = true
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics { contentDescription = "Page ${index + 1} of $pageCount" },
        contentAlignment = Alignment.Center,
    ) {
        val b = bitmap
        when {
            b != null -> Image(
                bitmap = b,
                contentDescription = null,
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxSize(),
            )
            failed -> Text(
                "Page ${index + 1} could not be drawn.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> CircularProgressIndicator(modifier = Modifier.size(Tokens.Icon), strokeWidth = Tokens.Stroke)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Text

private sealed interface TextState {
    data object Loading : TextState
    data class Ready(val preview: TextPreview) : TextState
    data class Error(val message: String) : TextState
}

@Composable
private fun TextFileView(file: File) {
    val context = LocalContext.current
    var state by remember(file.path) { mutableStateOf<TextState>(TextState.Loading) }
    LaunchedEffect(file.path) {
        state = try {
            TextState.Ready(withContext(Dispatchers.IO) { readTextPreview(file) })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            TextState.Error("This file could not be read. It may have been moved or deleted.")
        }
    }
    when (val s = state) {
        TextState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is TextState.Error -> TextNotice(s.message)
        is TextState.Ready -> {
            val preview = s.preview
            when {
                preview.binary -> TextNotice("This file is not plain text, so DriveLift cannot show it as text. You can open it in another app.")
                preview.lines.isEmpty() && !preview.truncated -> TextNotice("This file is empty.")
                else -> SelectionContainer {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().testTag("text-viewer"),
                        contentPadding = PaddingValues(
                            top = Tokens.ViewerTopClearance,
                            start = Tokens.Edge,
                            end = Tokens.Edge,
                            bottom = Tokens.Edge + Tokens.Section,
                        ),
                    ) {
                        if (preview.truncated) {
                            item(key = "truncated") {
                                Text(
                                    "Showing the first ${formatBytes(context, TEXT_VIEWER_MAX_BYTES.toLong())} of " +
                                        "${formatBytes(context, preview.totalBytes)}. Open it in another app to see the rest.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = Tokens.Small),
                                )
                            }
                        }
                        items(preview.lines.size) { i ->
                            Text(
                                preview.lines[i],
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextNotice(message: String) {
    Box(
        Modifier.fillMaxSize().padding(top = Tokens.ViewerTopClearance, start = Tokens.Edge, end = Tokens.Edge),
        contentAlignment = Alignment.Center,
    ) {
        GlassPanel(modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth)) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Tokens.Edge),
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Audio

@Composable
private fun AudioFileView(file: File, displayName: String, externalLabel: String, onOpenExternally: () -> Unit) {
    val context = LocalContext.current
    var reload by remember(file.path) { mutableIntStateOf(0) }
    val player = remember(file.path, reload) {
        ExoPlayer.Builder(context)
            // Takes audio focus like any media app, so a call or another player pauses this one,
            // and unplugging headphones pauses instead of switching to the speaker.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
            setMediaItem(androidx.media3.common.MediaItem.fromUri(Uri.fromFile(file)))
            prepare()
        }
    }
    var playing by remember(player) { mutableStateOf(false) }
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var error by remember(player) { mutableStateOf<String?>(null) }
    var seeking by remember(player) { mutableStateOf<Float?>(null) }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
            }

            override fun onPlayerError(e: PlaybackException) {
                error = "This audio file could not be played on this phone."
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.pause()
                    player.seekTo(0)
                }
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
            position = player.currentPosition.coerceAtLeast(0L)
            val d = player.duration
            duration = if (d > 0) d else 0L
            delay(250)
        }
    }

    Box(
        Modifier.fillMaxSize().padding(top = Tokens.ViewerTopClearance, start = Tokens.Edge, end = Tokens.Edge, bottom = Tokens.Edge),
        contentAlignment = Alignment.Center,
    ) {
        val e = error
        if (e != null) {
            ViewerNoticeCard(
                title = "Could not play audio",
                body = e,
                primaryLabel = "Try again",
                onPrimary = { reload++ },
                secondaryLabel = externalLabel,
                onSecondary = onOpenExternally,
            )
        } else GlassPanel(modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth).testTag("audio-player")) {
            Column(Modifier.padding(Tokens.Edge), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Tokens.EmptyState),
                )
                Spacer(Modifier.height(Tokens.Medium))
                Text(
                    displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(Tokens.Gutter))
                val shown = seeking ?: if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                Slider(
                    value = shown,
                    onValueChange = { seeking = it },
                    onValueChangeFinished = {
                        seeking?.let { if (duration > 0) player.seekTo((it * duration).toLong()) }
                        seeking = null
                    },
                    enabled = duration > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = "Playback position" },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val shownPosition = seeking?.let { (it * duration).toLong() } ?: position
                    Text(
                        formatDuration(shownPosition),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        if (duration > 0) formatDuration(duration) else "--:--",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(Tokens.Small))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Gutter)) {
                    IconButton(
                        onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) },
                        modifier = Modifier.size(Tokens.TouchTarget),
                    ) {
                        Icon(Icons.Outlined.Replay10, contentDescription = "Back 10 seconds")
                    }
                    FilledIconButton(
                        onClick = { if (player.isPlaying) player.pause() else player.play() },
                        modifier = Modifier.size(Tokens.PlayerLead).testTag("audio-play-pause"),
                    ) {
                        Icon(
                            if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                            contentDescription = if (playing) "Pause" else "Play",
                        )
                    }
                    IconButton(
                        onClick = {
                            val end = if (duration > 0) duration else Long.MAX_VALUE
                            player.seekTo((player.currentPosition + 10_000L).coerceAtMost(end))
                        },
                        modifier = Modifier.size(Tokens.TouchTarget),
                    ) {
                        Icon(Icons.Outlined.Forward10, contentDescription = "Forward 10 seconds")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// ZIP

private sealed interface ZipState {
    data object Loading : ZipState
    data class Listed(val rows: List<ZipViewerRow>, val totalBytes: Long) : ZipState
    data class Refused(val reason: String) : ZipState
}

@Composable
private fun ZipContentsView(file: File, externalLabel: String, onOpenExternally: () -> Unit) {
    val context = LocalContext.current
    var state by remember(file.path) { mutableStateOf<ZipState>(ZipState.Loading) }
    var reload by remember(file.path) { mutableIntStateOf(0) }
    LaunchedEffect(file.path, reload) {
        state = ZipState.Loading
        state = try {
            when (val r = withContext(Dispatchers.IO) { ZipBrowse.list(fileZipSource(file)) }) {
                is ZipListResult.Listed -> ZipState.Listed(zipViewerRows(r.entries), r.totalBytes)
                is ZipListResult.Refused -> ZipState.Refused(r.reason)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ZipState.Refused(describeError(e))
        }
    }
    when (val s = state) {
        ZipState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(Tokens.Medium))
                Text("Reading the archive", style = MaterialTheme.typography.bodyMedium)
            }
        }
        is ZipState.Refused -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ViewerNoticeCard(
                title = "Could not list this archive",
                body = s.reason,
                primaryLabel = externalLabel,
                onPrimary = onOpenExternally,
                secondaryLabel = "Try again",
                onSecondary = { reload++ },
            )
        }
        is ZipState.Listed -> Box(
            Modifier.fillMaxSize().padding(top = Tokens.ViewerTopClearance, start = Tokens.Edge, end = Tokens.Edge, bottom = Tokens.Edge),
        ) {
            GlassPanel(modifier = Modifier.fillMaxSize().testTag("zip-viewer")) {
                Column(Modifier.fillMaxSize()) {
                    val files = s.rows.count { !it.isDirectory }
                    val folders = s.rows.size - files
                    Text(
                        buildString {
                            append(if (files == 1) "1 file" else "$files files")
                            if (folders > 0) append(if (folders == 1) ", 1 folder" else ", $folders folders")
                            if (s.totalBytes > 0) append("  ·  ${formatBytes(context, s.totalBytes)} unpacked")
                        },
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = Tokens.Edge, vertical = Tokens.Medium),
                    )
                    if (s.rows.isEmpty()) {
                        Text(
                            "No entries to show.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Tokens.Edge),
                        )
                    }
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = Tokens.Medium),
                    ) {
                        items(s.rows) { row ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Tokens.Edge, vertical = Tokens.Small),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    if (row.isDirectory) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile,
                                    contentDescription = if (row.isDirectory) "Folder" else "File",
                                    tint = if (row.isDirectory) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(Tokens.Icon),
                                )
                                Spacer(Modifier.width(Tokens.Medium))
                                Text(
                                    row.path,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (!row.isDirectory) {
                                    Spacer(Modifier.width(Tokens.Small))
                                    Text(
                                        formatBytes(context, row.size),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
