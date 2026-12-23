package com.drivelift.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CenterFocusWeak
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.data.LocalFileOpener
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DrivePreviewKind
import com.drivelift.app.drive.classifyDriveFile
import com.drivelift.app.drive.classifyDriveVisualKind
import com.drivelift.app.drive.driveDownloadMimeType
import com.drivelift.app.drive.drivePreviewTypeLabel
import com.drivelift.app.transfer.describeError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import kotlin.math.abs
import kotlin.math.max

internal const val MAX_IMAGE_VIEWER_BYTES = 32L * 1024L * 1024L
internal const val MAX_IMAGE_DECODE_EDGE = 2048

private sealed interface ImageViewerState {
    data object Loading : ImageViewerState
    data class Ready(val bitmap: ImageBitmap) : ImageViewerState
    data object AuthExpired : ImageViewerState
    data class Error(val message: String) : ImageViewerState
}

/**
 * Decodes compressed image bytes downsampled so the longest edge does not exceed [maxEdgePx],
 * applying any EXIF rotation or mirroring metadata so photos render upright.
 */
suspend fun decodeSampledImageBitmap(bytes: ByteArray, maxEdgePx: Int): ImageBitmap? =
    withContext(Dispatchers.Default) {
        val orientation = readExifOrientation(bytes)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        var sample = 1
        val longest = max(bounds.outWidth, bounds.outHeight)
        while (longest / sample > maxEdgePx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@withContext null
        val oriented = applyExifOrientation(decoded, orientation)
        if (oriented !== decoded) decoded.recycle()
        oriented.asImageBitmap()
    }

internal fun readExifOrientation(bytes: ByteArray): Int =
    try {
        ByteArrayInputStream(bytes).use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_UNDEFINED,
            )
        }
    } catch (_: Throwable) {
        ExifInterface.ORIENTATION_UNDEFINED
    }

/**
 * Returns [bitmap] transformed according to an EXIF orientation tag, or [bitmap] unchanged when no
 * rotation or mirroring is needed.
 */
internal fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
            matrix.setRotate(180f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(-90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        else -> return bitmap
    }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

/** The deepest zoom the photo viewer allows, by pinch or by the zoom buttons. */
internal const val MAX_IMAGE_ZOOM = 4f

/** The steps the zoom buttons move between: fitted, double and the deepest zoom. */
internal val IMAGE_ZOOM_STEPS = floatArrayOf(1f, 2f, MAX_IMAGE_ZOOM)

private const val ZOOM_EPSILON = 0.05f

@Stable
internal class ImageTransformState {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    /**
     * Quarter turns clockwise the picture is shown at in this viewer, counted up from 0 so each
     * turn animates forward. The original file is never changed. [turns] is the same turn as 0 to 3.
     */
    var quarterTurns by mutableIntStateOf(0)
        private set

    val turns: Int get() = Math.floorMod(quarterTurns, 4)

    val canZoomIn: Boolean get() = scale < MAX_IMAGE_ZOOM - ZOOM_EPSILON
    val canZoomOut: Boolean get() = scale > 1f + ZOOM_EPSILON

    fun toggleDoubleTap() {
        if (scale > 1.05f) {
            reset()
        } else {
            scale = 2.5f
            offset = Offset.Zero
        }
    }

    fun applyGesture(pan: Offset, zoom: Float, bounds: IntSize) {
        val nextScale = (scale * zoom).coerceIn(1f, MAX_IMAGE_ZOOM)
        val maxX = (bounds.width * (nextScale - 1f)) / 2f
        val maxY = (bounds.height * (nextScale - 1f)) / 2f
        val nextOffset = if (nextScale <= 1.01f) {
            Offset.Zero
        } else {
            Offset(
                x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                y = (offset.y + pan.y).coerceIn(-maxY, maxY),
            )
        }
        scale = nextScale
        offset = nextOffset
    }

    /** One tap on Zoom in: the next step up, keeping the same spot in the middle of the screen. */
    fun zoomIn() {
        val next = IMAGE_ZOOM_STEPS.firstOrNull { it > scale + ZOOM_EPSILON } ?: return
        offset = offset * (next / scale)
        scale = next
    }

    /** One tap on Zoom out: the next step down, back to the fitted picture at the bottom. */
    fun zoomOut(bounds: IntSize) {
        val next = IMAGE_ZOOM_STEPS.lastOrNull { it < scale - ZOOM_EPSILON } ?: return
        if (next <= 1f) {
            reset()
            return
        }
        // Keep the same spot in the middle, inside the smaller limits of the new zoom.
        val target = offset * (next / scale)
        scale = next
        offset = Offset.Zero
        applyGesture(pan = target, zoom = 1f, bounds = bounds)
    }

    /** One tap on Rotate: a quarter turn clockwise, fitted again to the screen. */
    fun rotateClockwise() {
        quarterTurns += 1
        reset()
    }

    /** Back to the fitted picture. The turn is kept, since it is how the user wants to see it. */
    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }
}

/**
 * How much smaller (or larger) a picture of [content] pixels, fitted into [viewport], must be drawn
 * so it still fits after [quarterTurns] quarter turns. A half or whole turn needs no change.
 */
internal fun rotatedFitFactor(content: IntSize, viewport: IntSize, quarterTurns: Int): Float {
    if (Math.floorMod(quarterTurns, 2) == 0) return 1f
    if (content.width <= 0 || content.height <= 0 || viewport.width <= 0 || viewport.height <= 0) return 1f
    val w = viewport.width.toFloat()
    val h = viewport.height.toFloat()
    val upright = minOf(w / content.width, h / content.height)
    val turned = minOf(w / content.height, h / content.width)
    return turned / upright
}

/**
 * Full-screen in-app preview for Google Drive files. Images render natively with pinch zoom, pan,
 * and double-tap zoom using DriveLift's connected account. Unsupported formats display metadata
 * and an explicit external-open button.
 */
@Composable
fun DriveFileViewer(
    vm: AppViewModel,
    file: DriveFile,
    cachedThumb: ImageBitmap?,
    onClose: () -> Unit,
    onOpenExternally: () -> Unit,
    /** Moves this file to Google Drive's trash after confirmation (issue #36). */
    onDelete: (() -> Unit)? = null,
    /** The Drive path the file is shown in, recorded when it is starred. */
    location: String = "",
    /** The Drive folder this file came from, so an edited video can be moved back there. */
    sourceFolder: com.drivelift.app.transfer.Destination? = null,
    /** Current folder listing for swipeable image paging; defaults to just [file]. */
    folderFiles: List<DriveFile> = listOf(file),
    /** Resolves cached thumbnails for adjacent pages in the swipeable image viewer. */
    thumbProvider: (DriveFile) -> ImageBitmap? = { if (it.id == file.id) cachedThumb else null },
    /** Notifies the caller when swiping changes the active image page. */
    onFileChanged: ((DriveFile) -> Unit)? = null,
    /** Optional per-file delete callback when paging through multiple Drive images. */
    onDeleteFile: ((DriveFile) -> Unit)? = null,
    /** Optional per-file external-open callback when paging through multiple Drive images. */
    onOpenFileExternally: ((DriveFile) -> Unit)? = null,
) {
    val context = LocalContext.current
    val conn by vm.driveConn.collectAsStateWithLifecycle()
    val favoriteIds by vm.favoriteIds.collectAsStateWithLifecycle()
    val favoriteAccount by vm.connectedAccountHash.collectAsStateWithLifecycle()
    val kind = remember(file.mimeType, file.name) { classifyDriveFile(file) }
    var saveToPhoneTarget by remember { mutableStateOf<DriveFile?>(null) }
    var pendingMobileSave by remember { mutableStateOf<Triple<DriveFile, String, String>?>(null) }

    BackHandler(onBack = onClose)

    when (kind) {
        // Pictures and videos share one pager: a horizontal swipe goes to the next or previous
        // picture or video of the folder (found in the owner's phone test of preview.56).
        DrivePreviewKind.VIDEO, DrivePreviewKind.IMAGE -> {
            val folderMedia = remember(folderFiles) {
                folderFiles.filter {
                    val k = classifyDriveFile(it)
                    k == DrivePreviewKind.IMAGE || k == DrivePreviewKind.VIDEO
                }
            }
            val mediaFiles = remember(folderMedia, file.id) {
                if (folderMedia.any { it.id == file.id }) folderMedia else listOf(file)
            }
            val initialPage = remember(folderMedia) {
                mediaFiles.indexOfFirst { it.id == file.id }.coerceAtLeast(0)
            }
            val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { mediaFiles.size })
            val transforms = remember { mutableStateMapOf<String, ImageTransformState>() }
            var dismissDragY by remember { mutableFloatStateOf(0f) }

            val activeFile = mediaFiles.getOrElse(pagerState.currentPage) { file }
            val activeIsVideo = classifyDriveFile(activeFile) == DrivePreviewKind.VIDEO
            val activeTransform = transforms.getOrPut(activeFile.id) { ImageTransformState() }
            val currentOnFileChanged by rememberUpdatedState(onFileChanged)
            // For videos the top bar is replaced by a small close button that hides with the controls.
            var chromeVisible by remember(activeFile.id) { mutableStateOf(true) }
            // False while the video is out of full screen (framed); the close button then sits inside the frame.
            var videoFullScreen by remember(activeFile.id) { mutableStateOf(true) }
            // A photo's top bar and tools hide after a quiet spell and come back on a tap.
            val imageChrome = remember { ImageViewerChromeState() }
            var viewport by remember { mutableStateOf(IntSize.Zero) }
            var savingTurned by remember { mutableStateOf(false) }
            // Pages whose full picture is on screen; the bars only start their wait once it is.
            val shownPages = remember { mutableStateMapOf<String, Boolean>() }

            LaunchedEffect(pagerState.currentPage, mediaFiles) {
                mediaFiles.getOrNull(pagerState.currentPage)?.let { currentOnFileChanged?.invoke(it) }
                imageChrome.poke()
            }
            ImageViewerChromeEffects(imageChrome, enabled = !activeIsVideo && shownPages[activeFile.id] == true)

            val openActiveExternally: () -> Unit = {
                if (onOpenFileExternally != null) onOpenFileExternally(activeFile) else onOpenExternally()
            }
            val deleteActive: (() -> Unit)? = when {
                onDeleteFile != null -> { { onDeleteFile(activeFile) } }
                onDelete != null -> onDelete
                else -> null
            }
            val backdropAlpha = if (activeIsVideo) 1f else (1f - (dismissDragY / 900f)).coerceIn(0.35f, 1f)

            Box(
                Modifier
                    .fillMaxSize()
                    .background(GlassPalette.OledBlack.copy(alpha = backdropAlpha))
                    .onSizeChanged { viewport = it }
                    .then(if (activeIsVideo) Modifier.testTag("drive-video-viewer") else Modifier),
            ) {
                Box(Modifier.fillMaxSize().viewerPointerBarrier())
                HorizontalPager(
                    state = pagerState,
                    // A video's own zoom is handled by the player, which keeps a zoomed drag to itself.
                    userScrollEnabled = activeIsVideo || activeTransform.scale <= 1.05f,
                    key = { mediaFiles[it].id },
                    modifier = Modifier.fillMaxSize().testTag("drive-image-pager"),
                ) { page ->
                    val pageFile = mediaFiles[page]
                    val pageOpenExternally: () -> Unit = {
                        if (onOpenFileExternally != null) onOpenFileExternally(pageFile) else onOpenExternally()
                    }
                    if (classifyDriveFile(pageFile) == DrivePreviewKind.VIDEO) {
                        // Only the page the pager has settled on plays; a neighbour is black until it is reached.
                        if (page == pagerState.settledPage) {
                            val driveFavorite = favoriteAccount?.let { vm.isDriveFavorite(favoriteIds, it, pageFile.id) }
                            val pageSourceFolder = sourceFolder?.takeIf { pageFile.parentId == null || it.folderId == pageFile.parentId }
                                ?: pageFile.parentId?.let { parent ->
                                    com.drivelift.app.transfer.Destination(parent, location.ifBlank { "Source Drive folder" })
                                }
                            VideoPreviewContent(
                                vm = vm,
                                file = pageFile,
                                conn = conn,
                                cachedThumb = thumbProvider(pageFile),
                                onOpenExternally = pageOpenExternally,
                                onChromeVisibleChange = { chromeVisible = it },
                                onFullScreenChange = { videoFullScreen = it },
                                sourceFolder = pageSourceFolder,
                                onCloseViewer = onClose,
                                // Name, size and resolution go on the controls' info line (PR A: no top banner).
                                infoLine = buildString {
                                    append(pageFile.name)
                                    if (pageFile.size > 0) append("  ·  ${formatBytes(context, pageFile.size)}")
                                },
                                menuItems = buildList {
                                    add(
                                        VideoMenuItem("Save to Phone", "video-menu-save-phone", Icons.Outlined.Download) {
                                            saveToPhoneTarget = pageFile
                                        },
                                    )
                                    add(
                                        VideoMenuItem("Share", "video-menu-share", Icons.Outlined.Share) {
                                            shareDriveLink(context, pageFile)?.let { vm.messages.tryEmit(it) }
                                        },
                                    )
                                    if (driveFavorite != null) {
                                        add(
                                            VideoMenuItem(
                                                if (driveFavorite) "Remove from favorites" else "Add to favorites",
                                                "video-menu-favorite",
                                                favoriteMenuIcon(driveFavorite),
                                            ) { vm.toggleDriveFavorite(pageFile, location) },
                                        )
                                    }
                                    if (deleteActive != null) {
                                        add(VideoMenuItem("Move to Google Drive's trash", "video-menu-delete", Icons.Outlined.DeleteOutline, deleteActive))
                                    }
                                    add(VideoMenuItem("Open in Google Drive", "video-menu-open", Icons.AutoMirrored.Outlined.OpenInNew, pageOpenExternally))
                                },
                            )
                        } else {
                            Box(Modifier.fillMaxSize().background(GlassPalette.OledBlack))
                        }
                    } else {
                        val pageTransform = transforms.getOrPut(pageFile.id) { ImageTransformState() }
                        ImagePreviewContent(
                            vm = vm,
                            file = pageFile,
                            conn = conn,
                            cachedThumb = thumbProvider(pageFile),
                            transform = pageTransform,
                            onClose = onClose,
                            onOpenExternally = pageOpenExternally,
                            onDismissDragChange = { dismissDragY = it },
                            onTap = { imageChrome.toggle() },
                            onShownChange = { shownPages[pageFile.id] = it },
                        )
                    }
                }
                if (activeIsVideo) {
                    if (chromeVisible) {
                        VideoFloatingClose(
                            onClose = onClose,
                            framed = !videoFullScreen,
                            modifier = Modifier.align(Alignment.TopStart).zIndex(2f),
                        )
                    }
                } else {
                    ImageViewerTopChrome(
                        imageChrome,
                        modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                    ) {
                        ViewerTopBar(
                            title = activeFile.name,
                            subtitle = buildString {
                                append(drivePreviewTypeLabel(activeFile))
                                if (mediaFiles.size > 1) append("  ·  ${pagerState.currentPage + 1} of ${mediaFiles.size}")
                                if (activeFile.size > 0) append("  ·  ${formatBytes(context, activeFile.size)}")
                            },
                            showResetZoom = activeTransform.scale > 1.05f,
                            onResetZoom = { activeTransform.reset() },
                            onClose = onClose,
                            externalLabel = "Open in Google Drive",
                            onOpenExternally = openActiveExternally,
                            onShare = { shareDriveLink(context, activeFile)?.let { vm.messages.tryEmit(it) } },
                            onSaveToPhone = { saveToPhoneTarget = activeFile },
                            onDelete = deleteActive,
                            deleteLabel = "Move to Google Drive's trash",
                            favorite = favoriteAccount?.let { vm.isDriveFavorite(favoriteIds, it, activeFile.id) },
                            onToggleFavorite = { vm.toggleDriveFavorite(activeFile, location) },
                            showTopScrim = true,
                        )
                    }
                    ImageViewerBottomChrome(
                        imageChrome,
                        ready = shownPages[activeFile.id] == true,
                        modifier = Modifier.align(Alignment.BottomCenter).zIndex(2f),
                    ) {
                        ImageToolsBar(
                            transform = activeTransform,
                            viewport = { viewport },
                            saving = savingTurned,
                            onSaveRotated = {
                                val target = activeFile
                                savingTurned = true
                                saveTurnedCopy(
                                    vm = vm,
                                    context = context,
                                    name = target.name,
                                    mime = target.mimeType,
                                    quarterTurns = activeTransform.turns,
                                    loadBytes = { vm.driveFolders.loadPreviewBytes(target, MAX_IMAGE_VIEWER_BYTES) },
                                    onDone = { savingTurned = false },
                                )
                            },
                        )
                    }
                }
            }
        }

        else -> {
            // PDFs, Docs/Sheets/Slides (as PDF), text, audio and ZIPs open in the app; other types
            // keep the details card with Download and open and Open in Google Drive.
            val documentKind = remember(file.id, file.mimeType, file.name) { driveInAppViewerKind(file) }
            // Draw a dedicated backdrop so the underlying Drive grid does not bleed through the viewer.
            GlassBackdrop {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().viewerPointerBarrier())
                    val details: @Composable () -> Unit = {
                        FileDetailsPreview(
                            vm = vm,
                            file = file,
                            kind = kind,
                            cachedThumb = cachedThumb,
                            onSaveToPhone = { saveToPhoneTarget = file },
                            onOpenExternally = onOpenExternally,
                        )
                    }
                    if (documentKind != null) {
                        DriveInAppDocument(
                            vm = vm,
                            file = file,
                            kind = documentKind,
                            onOpenExternally = onOpenExternally,
                            onClose = onClose,
                            tooLarge = details,
                        )
                    } else {
                        details()
                    }
                    ViewerTopBar(
                        title = file.name,
                        subtitle = buildString {
                            append(drivePreviewTypeLabel(file))
                            if (file.size > 0) append("  ·  ${formatBytes(context, file.size)}")
                        },
                        showResetZoom = false,
                        onResetZoom = {},
                        onClose = onClose,
                        externalLabel = "Open in Google Drive",
                        onOpenExternally = onOpenExternally,
                        modifier = Modifier.align(Alignment.TopCenter).zIndex(2f),
                        onShare = { shareDriveLink(context, file)?.let { vm.messages.tryEmit(it) } },
                        onSaveToPhone = { saveToPhoneTarget = file },
                        onDelete = onDelete,
                        deleteLabel = "Move to Google Drive's trash",
                        favorite = favoriteAccount?.let { vm.isDriveFavorite(favoriteIds, it, file.id) },
                        onToggleFavorite = { vm.toggleDriveFavorite(file, location) },
                    )
                }
            }
        }
    }

    saveToPhoneTarget?.let { targetFile ->
        UnifiedMoveSheet(
            vm = vm,
            title = "Save to Phone",
            subtitle = if (targetFile.size > 0L) formatBytes(context, targetFile.size) else null,
            warningText = "Copies to your phone. The Drive file stays untouched.",
            showPhoneFolders = true,
            showDriveOptions = false,
            showVaultOption = false,
            includeSaveDestinations = true,
            confirmLabel = "Save",
            onDismiss = { saveToPhoneTarget = null },
            onBrowseDrive = {},
            onPick = { target ->
                if (target is MoveDestinationTarget.PhoneFolder) {
                    saveToPhoneTarget = null
                    if (!com.drivelift.app.transfer.DriveSaveToPhone.hasEnoughFreeSpace(
                            com.drivelift.app.transfer.DriveSaveToPhone.availablePhoneBytes(),
                            targetFile.size,
                        )
                    ) {
                        vm.messages.tryEmit("Not enough free space on phone to save this file.")
                    } else if (com.drivelift.app.transfer.DriveSaveToPhone.needsMobileDataConfirm(
                            listOf(targetFile),
                            isOnMobileData(context),
                        )
                    ) {
                        pendingMobileSave = Triple(targetFile, target.path, target.name)
                    } else {
                        vm.saveDriveFilesToPhone(listOf(targetFile), target.path, target.name)
                    }
                }
            },
        )
    }
    pendingMobileSave?.let { (targetFile, relPath, label) ->
        MobileDataSaveConfirmDialog(
            fileCount = 1,
            totalBytes = targetFile.size.coerceAtLeast(0L),
            onConfirm = {
                pendingMobileSave = null
                vm.saveDriveFilesToPhone(listOf(targetFile), relPath, label)
            },
            onCancel = { pendingMobileSave = null },
        )
    }
}

/** Shared confirmation dialog before large (or unknown-size) Save-to-Phone downloads on mobile data. */
@Composable
internal fun MobileDataSaveConfirmDialog(
    fileCount: Int,
    totalBytes: Long,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val sizeText = if (totalBytes > 0L) formatBytes(context, totalBytes) else "an unknown size"
    val subject = if (fileCount == 1) "This file" else "These $fileCount files"
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Save over mobile data?") },
        text = {
            Text(
                "$subject ($sizeText) will be copied to your phone using mobile data. The Drive copy stays untouched.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("save-mobile-dialog"),
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-mobile-confirm"),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(
                onClick = onCancel,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-mobile-cancel"),
            ) { Text("Cancel") }
        },
    )
}

/** Shares a Drive file's view link via Android's standard `ACTION_SEND` chooser. */
internal fun shareDriveLink(context: Context, file: DriveFile): String? {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, file.name)
        .putExtra(Intent.EXTRA_TEXT, driveViewUrl(file.id))
    val chooser = Intent.createChooser(send, "Share ${file.name}")
    return try {
        context.startActivity(chooser)
        null
    } catch (_: ActivityNotFoundException) {
        "No app on this phone can share this link."
    }
}

/**
 * The viewer's top bar, shared by the Drive and Phone viewers: close, name and details, reset
 * zoom while zoomed, share, favorite, delete, and opening the file in another app. Touch targets
 * are at least 48 dp. When [showTopScrim] is true a dark top gradient scrim runs behind the bar
 * so icons stay readable over bright/white videos and photos.
 */
@Composable
internal fun ViewerTopBar(
    title: String,
    subtitle: String,
    showResetZoom: Boolean,
    onResetZoom: () -> Unit,
    onClose: () -> Unit,
    externalLabel: String,
    onOpenExternally: () -> Unit,
    modifier: Modifier = Modifier,
    /** Shares this item via Android's standard ACTION_SEND chooser. */
    onShare: (() -> Unit)? = null,
    /** Opens Save to Phone for this Drive file without moving or deleting the original. */
    onSaveToPhone: (() -> Unit)? = null,
    /** Moves this file to the trash after confirmation (the phone's or Google Drive's). */
    onDelete: (() -> Unit)? = null,
    deleteLabel: String = "Move to this phone's trash",
    /** Null hides the star; otherwise whether this file is a favorite. */
    favorite: Boolean? = null,
    onToggleFavorite: () -> Unit = {},
    /** Draws a dark top gradient scrim behind the header bar for legibility over bright frames. */
    showTopScrim: Boolean = false,
) {
    val compact = LocalConfiguration.current.screenWidthDp < Tokens.COMPACT_WIDTH_DP
    val outerHorizontalPad = if (compact) Tokens.Small else Tokens.Edge
    val scrimModifier = if (showTopScrim) {
        Modifier
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        GlassPalette.VideoHeaderScrimTop,
                        GlassPalette.VideoHeaderScrimMid,
                        GlassPalette.VideoHeaderScrimBottom,
                    ),
                ),
            )
            .testTag("video-header-scrim")
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(scrimModifier)
            .pointerInput(Unit) {
                detectTapGestures { /* Keep taps on header chrome isolated from tap-to-hide. */ }
            }
            .padding(bottom = if (showTopScrim) Tokens.VideoHeaderScrimPadding else Tokens.NoInset),
    ) {
        GlassPanel(
            modifier = Modifier
                .fillMaxWidth()
                // The viewer fills the screen behind the status bar; the bar stays below it.
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = outerHorizontalPad, vertical = Tokens.Medium),
            shape = Tokens.PanelShape,
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Tokens.Tiny, vertical = Tokens.Tiny),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose, modifier = Modifier.size(Tokens.ViewerControl)) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close viewer")
                }
                Column(Modifier.weight(1f).padding(horizontal = Tokens.Tiny)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showResetZoom) {
                    IconButton(onClick = onResetZoom, modifier = Modifier.size(Tokens.ViewerControl)) {
                        Icon(Icons.Outlined.CenterFocusWeak, contentDescription = "Reset zoom")
                    }
                }
                if (onSaveToPhone != null) {
                    IconButton(
                        onClick = onSaveToPhone,
                        modifier = Modifier.size(Tokens.ViewerControl).testTag("viewer-save-phone"),
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = "Save to Phone")
                    }
                }
                if (onShare != null) {
                    IconButton(
                        onClick = onShare,
                        modifier = Modifier.size(Tokens.ViewerControl).testTag("viewer-share"),
                    ) {
                        Icon(Icons.Outlined.Share, contentDescription = "Share")
                    }
                }
                if (favorite != null) {
                    FavoriteStar(favorite = favorite, name = title, onToggle = onToggleFavorite)
                }
                if (onDelete != null) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(Tokens.ViewerControl)) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = deleteLabel)
                    }
                }
                IconButton(onClick = onOpenExternally, modifier = Modifier.size(Tokens.ViewerControl)) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = externalLabel)
                }
            }
        }
    }
}

/** Stops taps and drags on the viewer's empty backdrop from reaching the screen beneath it. */
internal fun Modifier.viewerPointerBarrier(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        while (true) {
            val event = awaitPointerEvent()
            event.changes.forEach { it.consume() }
            if (event.changes.none { it.pressed }) break
        }
    }
}

/**
 * A picture fitted to the screen with pinch zoom, zoomed pan, double-tap zoom, unzoomed horizontal
 * passthrough for [HorizontalPager], and vertical swipe-down to dismiss. It is drawn at the
 * transform's quarter turn, fitted to the screen again after each turn, and a single tap calls
 * [onTap] (the viewer shows or hides its bars).
 */
@Composable
internal fun ZoomableImage(
    bitmap: ImageBitmap,
    contentDescription: String,
    key: Any,
    transform: ImageTransformState,
    onDismiss: (() -> Unit)? = null,
    onDismissDragChange: ((Float) -> Unit)? = null,
    onTap: (() -> Unit)? = null,
    bounds: () -> IntSize,
) {
    var layoutSize by remember { mutableStateOf(IntSize.Zero) }
    val rotation by animateFloatAsState(
        targetValue = transform.quarterTurns * 90f,
        animationSpec = AppMotion.spec<Float>(Tokens.Motion.NAVIGATE),
        label = "image-rotation",
    )
    val fitFactor by animateFloatAsState(
        targetValue = rotatedFitFactor(IntSize(bitmap.width, bitmap.height), layoutSize, transform.quarterTurns),
        animationSpec = AppMotion.spec<Float>(Tokens.Motion.NAVIGATE),
        label = "image-rotation-fit",
    )
    val currentOnTap by rememberUpdatedState(onTap)
    var dismissOffsetY by remember(key) { mutableFloatStateOf(0f) }
    val dismissThresholdPx = with(LocalDensity.current) { Tokens.SwipeDismissThreshold.toPx() }
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val currentOnDismissDrag by rememberUpdatedState(onDismissDragChange)
    val dismissScale = if (dismissOffsetY > 0f) {
        (1f - (dismissOffsetY / 1600f)).coerceIn(0.85f, 1f)
    } else {
        1f
    }

    Image(
        bitmap = bitmap,
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .testTag("viewer-image")
            .onSizeChanged { layoutSize = it }
            .pointerInput(key, transform) {
                detectTapGestures(
                    onTap = { currentOnTap?.invoke() },
                    onDoubleTap = { transform.toggleDoubleTap() },
                )
            }
            .pointerInput(key, transform, dismissThresholdPx) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var verticalDismissActive = false
                    var cumulativePan = Offset.Zero
                    val touchSlop = viewConfiguration.touchSlop
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            if (verticalDismissActive) {
                                val shouldDismiss = dismissOffsetY >= dismissThresholdPx
                                dismissOffsetY = 0f
                                currentOnDismissDrag?.invoke(0f)
                                if (shouldDismiss) currentOnDismiss?.invoke()
                            }
                            break
                        }
                        if (pressed.size >= 2) {
                            if (verticalDismissActive) {
                                verticalDismissActive = false
                                dismissOffsetY = 0f
                                currentOnDismissDrag?.invoke(0f)
                            }
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            if (zoom != 1f || pan != Offset.Zero) {
                                transform.applyGesture(pan = pan, zoom = zoom, bounds = bounds())
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        } else {
                            val change = pressed.first()
                            val delta = change.position - change.previousPosition
                            if (transform.scale > 1.05f) {
                                if (delta != Offset.Zero) {
                                    transform.applyGesture(pan = delta, zoom = 1f, bounds = bounds())
                                    if (change.positionChanged()) change.consume()
                                }
                            } else if (currentOnDismiss != null) {
                                cumulativePan += delta
                                if (!verticalDismissActive) {
                                    if (
                                        cumulativePan.y > touchSlop &&
                                        abs(cumulativePan.y) > abs(cumulativePan.x) * 1.2f
                                    ) {
                                        verticalDismissActive = true
                                    }
                                }
                                if (verticalDismissActive) {
                                    dismissOffsetY = (dismissOffsetY + delta.y).coerceAtLeast(0f)
                                    currentOnDismissDrag?.invoke(dismissOffsetY)
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        }
                    }
                }
            }
            .graphicsLayer(
                scaleX = transform.scale * dismissScale * fitFactor,
                scaleY = transform.scale * dismissScale * fitFactor,
                rotationZ = rotation,
                translationX = transform.offset.x,
                translationY = transform.offset.y + dismissOffsetY,
            ),
    )
}

@Composable
private fun ImagePreviewContent(
    vm: AppViewModel,
    file: DriveFile,
    conn: DriveConn,
    cachedThumb: ImageBitmap?,
    transform: ImageTransformState,
    onClose: () -> Unit,
    onOpenExternally: () -> Unit,
    onDismissDragChange: (Float) -> Unit = {},
    onTap: (() -> Unit)? = null,
    /** Told whether the full picture (not a placeholder, notice or progress) is on screen. */
    onShownChange: (Boolean) -> Unit = {},
) {
    var state by remember(file.id) { mutableStateOf<ImageViewerState>(ImageViewerState.Loading) }
    val currentOnShown by rememberUpdatedState(onShownChange)
    val shown = state is ImageViewerState.Ready
    LaunchedEffect(shown) { currentOnShown(shown) }
    var reload by remember(file.id) { mutableIntStateOf(0) }
    var loadedBytes by remember(file.id) { mutableLongStateOf(0L) }
    var totalBytes by remember(file.id) { mutableLongStateOf(file.size) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val currentBoxSize by rememberUpdatedState(boxSize)

    LaunchedEffect(file.id, reload, conn) {
        if (state is ImageViewerState.AuthExpired && conn != DriveConn.CONNECTED) {
            return@LaunchedEffect
        }
        state = ImageViewerState.Loading
        loadedBytes = 0L
        totalBytes = file.size
        try {
            val bytes = withContext(Dispatchers.IO) {
                vm.driveFolders.loadPreviewBytes(file, MAX_IMAGE_VIEWER_BYTES) { read, total ->
                    loadedBytes = read
                    if (total > 0) totalBytes = total
                }
            }
            val decoded = decodeSampledImageBitmap(bytes, MAX_IMAGE_DECODE_EDGE)
            state = if (decoded != null) {
                ImageViewerState.Ready(decoded)
            } else {
                ImageViewerState.Error("Drive returned an image format this device could not decode.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: AuthRequiredException) {
            state = ImageViewerState.AuthExpired
        } catch (e: Exception) {
            state = ImageViewerState.Error(describeError(e))
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { boxSize = it },
        contentAlignment = Alignment.Center,
    ) {
        val displayBitmap = when (val s = state) {
            is ImageViewerState.Ready -> s.bitmap
            else -> cachedThumb
        }

        if (displayBitmap != null) {
            ZoomableImage(
                bitmap = displayBitmap,
                contentDescription = file.name,
                key = file.id,
                transform = transform,
                onDismiss = onClose,
                onDismissDragChange = onDismissDragChange,
                onTap = onTap,
            ) { currentBoxSize }
        }

        // Until the full image is ready the cached thumbnail is only context. Dim it with the shared
        // scrim so the translucent glass notice above stays readable over bright pictures.
        if (displayBitmap != null && state !is ImageViewerState.Ready) {
            Box(
                Modifier
                    .fillMaxSize()
                    .testTag("viewer-placeholder-scrim")
                    .background(GlassPalette.ThumbScrim),
            )
        }

        when (val s = state) {
            ImageViewerState.Loading -> {
                GlassPanel(
                    modifier = Modifier.padding(Tokens.Edge),
                    shape = Tokens.PanelShape,
                ) {
                    Column(
                        Modifier.padding(Tokens.Edge),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (totalBytes > 0 && loadedBytes > 0) {
                            LightFillBar(
                                fraction = (loadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f),
                                status = LightFillStatus.RUNNING,
                                modifier = Modifier.width(Tokens.ViewerProgressWidth),
                            )
                        } else {
                            DriveLiftLoader()
                        }
                        Spacer(Modifier.height(Tokens.Medium))
                        Text("Loading image preview", style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onClose, modifier = Modifier.padding(top = Tokens.Tiny)) {
                            Text("Cancel")
                        }
                    }
                }
            }

            ImageViewerState.AuthExpired -> {
                ViewerNoticeCard(
                    title = "Google Drive authorization expired",
                    body = "Sign in to your connected Google Drive account again to load this image.",
                    primaryLabel = "Reconnect",
                    onPrimary = { vm.connectDrive(interactive = true) },
                    secondaryLabel = "Try again",
                    onSecondary = { reload++ },
                )
            }

            is ImageViewerState.Error -> {
                ViewerNoticeCard(
                    title = "Could not load image",
                    body = s.message,
                    primaryLabel = "Try again",
                    onPrimary = { reload++ },
                    secondaryLabel = "Open in Google Drive",
                    onSecondary = onOpenExternally,
                )
            }

            is ImageViewerState.Ready -> Unit
        }
    }
}

@Composable
private fun FileDetailsPreview(
    vm: AppViewModel,
    file: DriveFile,
    kind: DrivePreviewKind,
    cachedThumb: ImageBitmap?,
    onSaveToPhone: (() -> Unit)? = null,
    onOpenExternally: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember(file.id) { mutableStateOf(false) }
    var downloadError by remember(file.id) { mutableStateOf<String?>(null) }
    val visualKind = remember(file.id, file.mimeType, file.name) { classifyDriveVisualKind(file) }
    val icon = driveVisualIcon(visualKind)
    val iconTint = driveVisualIconTint(visualKind)
    val summary = when (kind) {
        DrivePreviewKind.WORKSPACE_PDF_EXPORT ->
            "Download a PDF copy to open on this phone, or open directly in Google Drive."
        DrivePreviewKind.PDF ->
            "Download this PDF to open in your phone's PDF viewer, or open in Google Drive."
        else ->
            "Download a local copy to open with an app on this phone, or open in Google Drive."
    }

    Box(
        Modifier
            .fillMaxSize()
            .padding(
                top = Tokens.ViewerTopClearance,
                start = Tokens.Edge,
                end = Tokens.Edge,
                bottom = Tokens.Edge,
            ),
        contentAlignment = Alignment.Center,
    ) {
        GlassPanel(modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth)) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .testTag("viewer-details")
                    .verticalScroll(rememberScrollState())
                    .padding(Tokens.Edge),
            ) {
                if (cachedThumb != null) {
                    Image(
                        bitmap = cachedThumb,
                        contentDescription = file.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(Tokens.GaugeHeight)
                            .clip(Tokens.ThumbShape)
                            .padding(bottom = Tokens.Gutter),
                    )
                } else {
                    Icon(
                        icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.padding(bottom = Tokens.Medium).size(Tokens.EmptyState),
                    )
                }
                Text(file.name, style = MaterialTheme.typography.titleLarge)
                val details = buildString {
                    append(drivePreviewTypeLabel(file))
                    if (file.size > 0) append("  \u00B7  ${formatBytes(context, file.size)}")
                    if (file.durationMillis > 0) append("  \u00B7  ${formatDuration(file.durationMillis)}")
                }
                Text(
                    details,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Tiny),
                )
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Medium, bottom = Tokens.Gutter),
                )
                if (downloadError != null) {
                    Text(
                        downloadError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = Tokens.Small),
                    )
                }
                OutlinedButton(
                    enabled = !downloading,
                    onClick = {
                        downloading = true
                        downloadError = null
                        scope.launch {
                            try {
                                val cached = withContext(Dispatchers.IO) {
                                    vm.downloadDriveFileToCache(file)
                                }
                                val openErr = LocalFileOpener.openFile(
                                    context,
                                    cached,
                                    driveDownloadMimeType(file),
                                )
                                if (openErr != null) {
                                    downloadError = openErr
                                    vm.messages.tryEmit(openErr)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: AuthRequiredException) {
                                downloadError = "Google Drive authorization expired. Reconnect and try again."
                            } catch (e: Exception) {
                                downloadError = describeError(e)
                            } finally {
                                downloading = false
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = Tokens.TouchTarget)
                        .testTag("viewer-download-open"),
                ) {
                    if (downloading) {
                        DriveLiftLoader(
                            modifier = Modifier.size(Tokens.IconSmall),
                            strokeWidth = Tokens.Stroke,
                        )
                    } else {
                        Icon(
                            Icons.Outlined.Download,
                            contentDescription = null,
                            modifier = Modifier.size(Tokens.IconSmall),
                        )
                    }
                    Spacer(Modifier.width(Tokens.Small))
                    Text(if (downloading) "Downloading..." else "Download and open")
                }
                if (onSaveToPhone != null) {
                    Spacer(Modifier.height(Tokens.Small))
                    OutlinedButton(
                        onClick = onSaveToPhone,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = Tokens.TouchTarget)
                            .testTag("viewer-details-save-phone"),
                    ) {
                        Icon(
                            Icons.Outlined.Download,
                            contentDescription = null,
                            modifier = Modifier.size(Tokens.IconSmall),
                        )
                        Spacer(Modifier.width(Tokens.Small))
                        Text("Save to Phone")
                    }
                }
                Spacer(Modifier.height(Tokens.Small))
                Button(
                    onClick = onOpenExternally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = Tokens.TouchTarget),
                ) {
                    Icon(
                        Icons.AutoMirrored.Outlined.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(Tokens.IconSmall),
                    )
                    Spacer(Modifier.width(Tokens.Small))
                    Text("Open in Google Drive")
                }
            }
        }
    }
}

@Composable
internal fun ViewerNoticeCard(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
) {
    val stacked = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE ||
        LocalConfiguration.current.screenWidthDp < Tokens.COMPACT_WIDTH_DP
    GlassPanel(
        modifier = Modifier
            .padding(
                top = Tokens.ViewerTopClearance,
                start = Tokens.Edge,
                end = Tokens.Edge,
                bottom = Tokens.Edge,
            )
            .widthIn(max = Tokens.ReadableWidth),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(Tokens.Edge)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Tiny, bottom = Tokens.Gutter),
            )
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    Button(onClick = onPrimary, modifier = Modifier.fillMaxWidth()) { Text(primaryLabel) }
                    OutlinedButton(onClick = onSecondary, modifier = Modifier.fillMaxWidth()) { Text(secondaryLabel) }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    Button(onClick = onPrimary) { Text(primaryLabel) }
                    OutlinedButton(onClick = onSecondary) { Text(secondaryLabel) }
                }
            }
        }
    }
}
