package com.drivelift.app.ui

import androidx.annotation.OptIn
import android.view.TextureView
import android.view.WindowManager
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import kotlin.math.roundToInt
import androidx.compose.ui.zIndex
import androidx.compose.runtime.SideEffect
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.view.WindowCompat
import kotlin.math.abs
import android.graphics.Bitmap
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.media3.common.VideoSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material.icons.outlined.SwipeLeft
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.drivelift.app.drive.AccountChangedException
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveHttpException
import com.drivelift.app.drive.VidsRenderException
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DriveVideoStream
import com.drivelift.app.transfer.describeError
import kotlinx.coroutines.CancellationException

internal sealed interface VideoProblem {
    data object AuthExpired : VideoProblem
    data class Failed(val message: String) : VideoProblem
}

/**
 * What the shared player plays: a Drive stream (with the account's authorized connection) or a
 * video on this phone (read through its content URI, no account or network involved).
 */
/** How often the editor's preview is prepared again after a playback error before it stops trying. */
private const val EDITOR_PREVIEW_RETRIES = 2

internal class VideoSource(
    /** Stable identity for saved position, speed and zoom. */
    val key: String,
    /** File name, used for saved frames. */
    val name: String,
    val uri: String,
    val dataSourceFactory: androidx.media3.datasource.DataSource.Factory,
    val local: Boolean,
    /**
     * A private source (the vault): nothing about it is kept outside it, so the player keeps no
     * bookmarks for it and reads no frame outside the player's own decoder. Fails closed.
     */
    val restricted: Boolean = false,
    /**
     * Where the video's place and bookmarks are kept on this phone (see [videoMemoryKey]): the
     * source, the account, the video's id and its revision. Null keeps nothing (the vault).
     */
    val memoryKey: String? = null,
    /** Known byte size for sources where ContentResolver cannot query OpenableColumns.SIZE (vault). */
    val sizeBytes: Long? = null,
    /** Optional seekable [android.media.MediaDataSource] factory for restricted sources (vault). */
    val openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
    /** The vault's own encrypted editor drafts; null uses the app's drafts (or none for restricted sources). */
    val editorDrafts: com.drivelift.app.feature.editor.EditorDraftStore? = null,
)

/** Turns a player error into what the viewer shows. */
@OptIn(UnstableApi::class)
internal fun videoProblemFor(error: PlaybackException, local: Boolean = false): VideoProblem {
    var cause: Throwable? = error
    while (cause != null) {
        if (cause is HttpDataSource.InvalidResponseCodeException) {
            return when (cause.responseCode) {
                401 -> VideoProblem.AuthExpired
                403, 404, 410 -> VideoProblem.Failed("Google Drive did not allow this video to stream. It may have been moved or deleted.")
                else -> VideoProblem.Failed("Google Drive returned an error (HTTP ${cause.responseCode}) while streaming this video.")
            }
        }
        cause = cause.cause
    }
    if (local && error.errorCode in LOCAL_READ_ERRORS) {
        return VideoProblem.Failed(LOCAL_VIDEO_UNREADABLE)
    }
    return when (error.errorCode) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_DECODING_FAILED ->
            VideoProblem.Failed(
                if (local) "This phone can't play this video's format. You can open it in another app instead."
                else "This phone can't play this video's format. You can open it in Google Drive instead.",
            )
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            VideoProblem.Failed("Connection problem while streaming. Check the connection and try again.")
        else -> VideoProblem.Failed(
            "The video stopped (" + error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ') + ").",
        )
    }
}

/**
 * Why a Drive video could not be opened, for the Could not play video card. The shared
 * [describeError] is written for transfers ("Connection problem", "destination folder"), which
 * reads wrong here, so the cases a video meets get their own words.
 */
internal fun describeVideoError(e: Throwable): String = when {
    e is VidsRenderException -> e.message ?: com.drivelift.app.drive.VIDS_RENDER_FAILED
    e is AccountChangedException -> "The connected Google account changed. Open the video again."
    e is DriveHttpException && e.code == 404 ->
        "This video was not found in Google Drive, or this account cannot open it."
    e is DriveHttpException && e.code == 403 && e.reason?.contains("RateLimit", ignoreCase = true) != true ->
        "Google Drive did not allow this account to play this video."
    else -> describeError(e)
}

/** Player errors that, for a file on this phone, mean it could not be read. */
private val LOCAL_READ_ERRORS = setOf(
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
)

/**
 * Streams a Drive video inside DriveLift with the connected account. Nothing is downloaded in
 * full first, playback pauses when the app leaves the screen, and the player is released when
 * the viewer closes.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoPreviewContent(
    vm: AppViewModel,
    file: DriveFile,
    conn: DriveConn,
    cachedThumb: ImageBitmap?,
    onOpenExternally: () -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit = {},
    onFullScreenChange: (Boolean) -> Unit = {},
    sourceFolder: com.drivelift.app.transfer.Destination? = null,
    onCloseViewer: () -> Unit = {},
    infoLine: String = "",
    menuItems: List<VideoMenuItem> = emptyList(),
) {
    val context = LocalContext.current
    var reload by remember(file.id) { mutableIntStateOf(0) }
    var stream by remember(file.id) { mutableStateOf<DriveVideoStream?>(null) }
    var problem by remember(file.id) { mutableStateOf<VideoProblem?>(null) }

    LaunchedEffect(file.id, reload, conn) {
        if (problem == VideoProblem.AuthExpired && conn != DriveConn.CONNECTED) return@LaunchedEffect
        stream = null
        problem = null
        try {
            stream = vm.openVideoStream(file)
        } catch (e: CancellationException) {
            throw e
        } catch (_: AuthRequiredException) {
            problem = VideoProblem.AuthExpired
        } catch (e: Exception) {
            problem = VideoProblem.Failed(describeVideoError(e))
        }
    }

    Box(
        Modifier.fillMaxSize().background(GlassPalette.OledBlack),
        contentAlignment = Alignment.Center,
    ) {
        val current = stream
        if (current != null && problem == null) {
            val source = remember(current) {
                VideoSource(
                    file.id,
                    file.name,
                    current.url,
                    // Wrap OkHttpDataSource in DefaultDataSource so the same shared player can
                    // both stream HTTPS from Drive and play a downloaded local file inside the editor.
                    androidx.media3.datasource.DefaultDataSource.Factory(context, OkHttpDataSource.Factory(current.callFactory)),
                    local = false,
                    // Kept per account, and forgotten when the file on Drive is replaced.
                    memoryKey = vm.connectedAccountHash.value?.let { account ->
                        videoMemoryKey("drive", account, file.id, "${file.size}/${file.modifiedTime.orEmpty()}")
                    },
                )
            }
            val editConfig = remember(file, sourceFolder, onCloseViewer) {
                DriveEditConfig(file = file, sourceFolder = sourceFolder, onCloseViewer = onCloseViewer)
            }
            VideoPlayer(
                vm,
                source,
                // A stream the player could not use is not kept: Try again asks Drive afresh.
                onProblem = { vm.forgetVideoStream(file); problem = it },
                onChromeVisibleChange = onChromeVisibleChange,
                onFullScreenChange = onFullScreenChange,
                infoLine = infoLine,
                menuItems = menuItems,
                driveEdit = editConfig,
            )
        } else {
            if (cachedThumb != null) {
                Image(
                    bitmap = cachedThumb,
                    contentDescription = file.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Same scrim as the image viewer, so notices stay readable over bright frames.
            Box(Modifier.fillMaxSize().testTag("video-placeholder-scrim").background(GlassPalette.ThumbScrim))
            when (val p = problem) {
                null -> GlassPanel(Modifier.padding(Tokens.Edge)) {
                    Column(Modifier.padding(Tokens.Edge), horizontalAlignment = Alignment.CenterHorizontally) {
                        DriveLiftLoader()
                        Spacer(Modifier.height(Tokens.Medium))
                        Text("Preparing video", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                VideoProblem.AuthExpired -> ViewerNoticeCard(
                    title = "Google Drive authorization expired",
                    body = "Sign in to your connected Google Drive account again to play this video.",
                    primaryLabel = "Reconnect",
                    onPrimary = { vm.connectDrive(interactive = true) },
                    secondaryLabel = "Try again",
                    onSecondary = { reload++ },
                )
                is VideoProblem.Failed -> ViewerNoticeCard(
                    title = "Could not play video",
                    body = p.message,
                    primaryLabel = "Try again",
                    onPrimary = { reload++ },
                    secondaryLabel = "Open in Google Drive",
                    onSecondary = onOpenExternally,
                )
            }
        }
    }
}

/**
 * Test seam for screenshots only. Robolectric cannot draw the real video surface (a TextureView),
 * so a screenshot test sets this to draw a plain frame in its place. The controls, the menu and
 * the full-screen state stay real. The app never sets it, so the real surface is used.
 */
internal val LocalVideoSurfaceOverride = compositionLocalOf<(@Composable (Modifier) -> Unit)?> { null }

@OptIn(UnstableApi::class)
@Composable
internal fun VideoPlayer(
    vm: AppViewModel,
    source: VideoSource,
    onProblem: (VideoProblem) -> Unit,
    onChromeVisibleChange: (Boolean) -> Unit,
    /** Tells the screen whether the video is full screen, so its close button can follow the frame. */
    onFullScreenChange: (Boolean) -> Unit = {},
    /** File name and size for the controls' info line. */
    infoLine: String = "",
    /** Actions behind the More button in the controls. */
    menuItems: List<VideoMenuItem> = emptyList(),
    /**
     * Where the snapshot button saves a frame. By default a frame goes to Pictures; the vault
     * passes its own, so a frame of a vault video is encrypted into the vault instead.
     */
    saveFrame: (suspend (android.graphics.Bitmap, String, Long) -> Unit)? = null,
    /** Set for Drive videos so Edit timeline downloads the file first, then opens this same editor. */
    driveEdit: DriveEditConfig? = null,
    /**
     * Where an edited video is saved in vault mode (encrypted into the vault, never Movies).
     * Non-null together with [VideoSource.restricted] enables vault edit mode.
     */
    saveEditedVideo: ((java.io.File, String, () -> Boolean, () -> Boolean) -> ClipPublishOutcome)? = null,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    // Playback memory (player brief stage 5; see VideoMemory.kt): where this video was left last
    // time, at what speed and turned which way. Nothing is kept for the vault.
    val memoryKey = source.memoryKey?.takeIf { !source.restricted }
    var memoryOn by remember { mutableStateOf(VideoMemory.enabled(context)) }
    val resume = remember(source.key) { memoryKey?.let { VideoMemory.load(context, it) } }
    // A screen Android brings back for a player this process never opened (the process ended in
    // between) opens paused, so no sound starts by itself.
    val openedBefore = rememberSaveable(source.key) { mutableStateOf(false) }
    val startPaused = remember(source.key) { opensPaused(openedBefore.value, LivePlayback.firstOpen(source.key)) }
    SideEffect { openedBefore.value = true }
    // The two locks (VideoLocks.kt). The privacy lock outlives a rotation, so the picture never
    // shows in between.
    var touchLocked by remember(source.key) { mutableStateOf(false) }
    var unlockHint by remember(source.key) { mutableStateOf(false) }
    var unlockHintAt by remember(source.key) { mutableLongStateOf(0L) }
    var privacyLocked by rememberSaveable(source.key) { mutableStateOf(false) }
    var privacyProblem by remember(source.key) { mutableStateOf<String?>(null) }
    // Survive rotation and process recreation: where the video was, its speed and whether it played.
    // A video opened afresh starts where it was left, if memory kept it.
    var savedPosition by rememberSaveable(source.key) { mutableLongStateOf(resume?.positionMs ?: 0L) }
    var savedSpeed by rememberSaveable(source.key) { mutableFloatStateOf(resume?.speed ?: 1f) }
    var savedPlay by rememberSaveable(source.key) { mutableStateOf(true) }
    // "Resumed at 1:23" with Restart, for a moment after a video opens where it was left.
    var resumedAt by rememberSaveable(source.key) { mutableStateOf(resume?.positionMs?.takeIf { it > 0L }) }
    val currentOnChrome by rememberUpdatedState(onChromeVisibleChange)
    // The Skip time setting (More menu): seconds jumped by the skip buttons and a double tap.
    val skipSeconds by vm.skipSeconds.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val currentOnProblem by rememberUpdatedState(onProblem)
    val player = remember(source) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source.dataSourceFactory))
            // Takes audio focus like any media app: other audio pauses or ducks, and a call or
            // another player pauses this one. Unplugging headphones pauses instead of blaring.
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            // Keeps recently played media, so a step or skip back reuses it instead of fetching
            // it from Drive again. Bounded by the player's usual buffer size limit.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBackBuffer(Tokens.Motion.VIDEO_BACK_BUFFER, /* retainBackBufferFromKeyframe = */ true)
                    .build(),
            )
            .build()
            .apply {
                // The name is the title Android's media notification and the small window show;
                // a vault video has none.
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(source.uri)
                        .setMediaMetadata(
                            androidx.media3.common.MediaMetadata.Builder()
                                .setTitle(if (source.restricted) null else source.name)
                                .build(),
                        )
                        .build(),
                    savedPosition,
                )
                setPlaybackSpeed(savedSpeed)
                prepare()
                playWhenReady = savedPlay && !startPaused && !privacyLocked && vm.activeEditorFor(source.key) == null
            }
    }
    var playing by remember(player) { mutableStateOf(false) }
    // What the user asked for, which stays true while a playing stream buffers.
    var wantPlay by remember(player) { mutableStateOf(savedPlay && !startPaused && !privacyLocked && vm.activeEditorFor(source.key) == null) }
    var ended by remember(player) { mutableStateOf(false) }
    var position by remember(player) { mutableLongStateOf(0L) }
    var duration by remember(player) { mutableLongStateOf(0L) }
    var buffered by remember(player) { mutableLongStateOf(0L) }
    var quality by remember(player) { mutableStateOf(qualityLabel(0, 0, -1f)) }
    var capturing by remember(player) { mutableStateOf(false) }
    var controlsVisible by remember(player) { mutableStateOf(true) }
    var interaction by remember(player) { mutableIntStateOf(0) }
    // True while the More menu is open; the controls then stay up.
    var menuOpen by remember(player) { mutableStateOf(false) }
    // Full screen (system bars hidden) for this video. Opens on; the corners button turns it off
    // for this video only. The next video opens full screen again.
    var fullScreen by rememberVideoFullScreen(source.key)
    // While a finger is dragging/tapping the scrubber the poller never overwrites position and
    // controls stay open so the seek is never fought or lost.
    var isSeeking by remember(player) { mutableStateOf(false) }
    // Pending seek target held briefly until ExoPlayer reports the settled position, preventing
    // the 250ms position poller from snapping the scrubber back on scrub release or +/-10s skips.
    var pendingSeekTarget by remember(player) { mutableStateOf<Long?>(null) }
    var pendingSeekAtMs by remember(player) { mutableLongStateOf(0L) }
    // The last position this player was told to seek to. While the video is still there, the
    // frame on screen is the one at or after it; after playback it is the one at or before.
    // Restoring after rotation or recreation is itself a seek to the saved position.
    var lastSeekTarget by remember(player) { mutableStateOf<Long?>(savedPosition) }
    val liveSeek = remember(player) { LiveSeekController(now = { android.os.SystemClock.elapsedRealtime() }) }
    // Fit (contain) vs Fill (edge-to-edge center crop), remembered across videos and restarts.
    val fillMode by vm.videoFill.collectAsStateWithLifecycle()
    // Step seeks run one at a time; see StepController. [stepGeneration] starts the give-up
    // timer for the step seek that is running now, and only that one.
    var stepGeneration by remember(player) { mutableIntStateOf(0) }
    // Read on the playback thread: frame times are only passed on while a step seek runs.
    val stepRunning = remember(player) { java.util.concurrent.atomic.AtomicBoolean(false) }
    val steps = remember(player) {
        StepController(
            now = { android.os.SystemClock.elapsedRealtime() },
            issue = { target, generation ->
                player.seekTo(target)
                lastSeekTarget = target
                stepGeneration = generation
                stepRunning.set(true)
            },
            frameDurationMs = {
                val fps = player.videoFormat?.frameRate?.takeIf { it > 0f } ?: DEFAULT_FRAME_RATE
                1000.0 / fps
            },
            // Local log only, to measure step latency on a phone (adb logcat -s DriveLiftStep).
            log = { android.util.Log.d("DriveLiftStep", it) },
        )
    }
    // Precision (player brief stage 4): the A-B loop, Review and bookmarks; see VideoPrecision.kt.
    var aMs by remember(player) { mutableStateOf<Long?>(null) }
    var bMs by remember(player) { mutableStateOf<Long?>(null) }
    // The video editor (Pro > Editing > Edit timeline; see VideoEditor.kt), open while set. It plays
    // through this same player, so nothing else of the player's runs while it is open.
    val initialEditor = remember(source.key) { vm.activeEditorFor(source.key) }
    var editing by remember(source.key) { mutableStateOf<com.drivelift.app.feature.editor.EditorSession?>(initialEditor?.session) }
    var editorPreviewRetries by remember(source.key) { mutableIntStateOf(0) }
    LaunchedEffect(editing == null) { editorPreviewRetries = 0 }
    var editorNavState by remember(source.key) { mutableStateOf(initialEditor?.navState ?: com.drivelift.app.feature.editor.EditorUiNavState()) }
    var abActive by remember(player) { mutableStateOf(false) }
    // Kept through a rotation with the rest of the playback state, so Exit review still has the
    // place, speed and play state to go back to.
    var review by rememberSaveable(source.key, stateSaver = ReviewSnapshotSaver) { mutableStateOf<ReviewSnapshot?>(null) }
    val bookmarks = remember(source.key) {
        androidx.compose.runtime.mutableStateListOf<Long>().apply {
            memoryKey?.let { addAll(VideoBookmarks.loadMoving(context, it, legacyKey = source.key)) }
        }
    }
    var bookmarksOpen by remember(player) { mutableStateOf(false) }
    val activeLoop: LoopRange? = review?.range ?: (if (abActive) abLoop(aMs, bMs) else null)
    val currentLoop by rememberUpdatedState(activeLoop)
    val currentIsSeeking by rememberUpdatedState(isSeeking)
    fun say(text: String) {
        scope.launch { vm.messages.emit(text) }
    }

    fun seekTo(target: Long) {
        steps.clear()
        stepRunning.set(false)
        pendingSeekTarget = target
        pendingSeekAtMs = android.os.SystemClock.elapsedRealtime()
        position = target
        savedPosition = target
        player.seekTo(target)
        lastSeekTarget = target
    }
    // An explicit seek outside the running loop: Review ends there (its speed goes back), and the
    // A-B loop pauses with its ends kept.
    fun noteUserSeek(target: Long) {
        review?.let { r ->
            if (leavesLoop(target, r.range)) {
                review = null
                savedSpeed = r.speed
                player.setPlaybackSpeed(r.speed)
                say("Review ended at ${formatPlaybackTime(target)}")
            }
        }
        if (review == null && abActive && leavesLoop(target, abLoop(aMs, bMs))) {
            abActive = false
            say("A-B loop paused. Its ends are kept.")
        }
    }
    var liveSeekSettleJob by remember(player) { mutableStateOf<Job?>(null) }
    fun beginLiveSeek(startMs: Long) {
        liveSeekSettleJob?.cancel()
        liveSeek.begin(startMs)
    }
    fun previewSeek(target: Long): Boolean {
        if (!liveSeek.shouldPreview(target)) return false
        steps.clear()
        stepRunning.set(false)
        pendingSeekTarget = null
        position = target
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        player.seekTo(target)
        lastSeekTarget = target
        // Settle to the exact frame if the finger pauses during scrubbing (not only on finger-up).
        liveSeekSettleJob?.cancel()
        liveSeekSettleJob = scope.launch {
            delay(Tokens.EDITOR_EXACT_SETTLE_MS)
            if (liveSeek.active && lastSeekTarget == target) {
                player.setSeekParameters(SeekParameters.EXACT)
                player.seekTo(target)
            }
        }
        return true
    }
    fun commitLiveSeek(target: Long) {
        liveSeekSettleJob?.cancel()
        liveSeekSettleJob = null
        val finalTarget = liveSeek.finish(target)
        player.setSeekParameters(SeekParameters.EXACT)
        noteUserSeek(finalTarget)
        seekTo(finalTarget)
    }
    fun cancelLiveSeek(): Long? {
        liveSeekSettleJob?.cancel()
        liveSeekSettleJob = null
        val restore = liveSeek.cancel()
        player.setSeekParameters(SeekParameters.EXACT)
        if (restore != null) seekTo(restore)
        return restore
    }
    fun skipBy(deltaMs: Long) {
        val effectiveDuration = duration.takeIf { it > 0L } ?: player.duration.coerceAtLeast(0L)
        val base = pendingSeekTarget ?: position.takeIf { it > 0L } ?: player.currentPosition.coerceAtLeast(0L)
        val target = skipTarget(base, effectiveDuration, deltaMs)
        noteUserSeek(target)
        seekTo(target)
    }
    // True while a frame-step button is held; the controls stay up for the whole press.
    var stepHolding by remember(player) { mutableStateOf(false) }
    var holdJob by remember(player) { mutableStateOf<Job?>(null) }
    var volumeBeforeHold by remember(player) { mutableFloatStateOf(1f) }
    var textureView by remember(player) { mutableStateOf<TextureView?>(null) }
    var videoAspect by remember(player) { mutableFloatStateOf(DEFAULT_ASPECT) }
    // False until the player reports the real picture size; until then the default shape is only
    // a placeholder and must not be used to limit a restored zoom position.
    var aspectKnown by remember(player) { mutableStateOf(false) }
    var viewport by remember(player) { mutableStateOf(IntSize.Zero) }
    // The Turn control: quarter turns clockwise of the picture (0 to 3, i.e. 0 to 270 degrees).
    // Kept while this video is open, so a restored screen keeps the same turn.
    var quarterTurns by rememberSaveable(source.key) { mutableIntStateOf(resume?.quarterTurns ?: 0) }
    // "Forget this video" or a cleared history: nothing more is kept for it while it stays open.
    var forgetThis by remember(source.key) { mutableStateOf(false) }
    // A checkpoint for playback memory: the place (Review's starting point while Review runs), the
    // speed chosen and the turn. A finished video is forgotten, so it opens at the start.
    fun rememberPlace() {
        // The editor plays its timeline here; its places are not this video's.
        if (editing != null) return
        val key = memoryKey ?: return
        if (!memoryOn || forgetThis) return
        val r = review
        val total = if (duration > 0L) duration else player.duration.coerceAtLeast(0L)
        val at = when {
            ended -> total
            r != null -> r.positionMs
            else -> pendingSeekTarget ?: player.currentPosition.coerceAtLeast(0L)
        }
        VideoMemory.save(context, key, at, total, r?.speed ?: savedSpeed, quarterTurns, System.currentTimeMillis())
    }
    // The shape the picture has on screen: the video's own shape, flipped after a quarter turn.
    val shownAspect = turnedAspect(videoAspect, quarterTurns)
    // Zoom stays exactly where the user leaves it (through hiding controls, seeking, pausing and
    // rotation) until they pinch again or tap Fit.
    var savedZoom by rememberSaveable(source.key) { mutableFloatStateOf(1f) }
    var savedPanX by rememberSaveable(source.key) { mutableFloatStateOf(0f) }
    var savedPanY by rememberSaveable(source.key) { mutableFloatStateOf(0f) }
    val zoom = remember(source.key) {
        ImageTransformState().apply {
            scale = savedZoom
            offset = Offset(savedPanX, savedPanY)
        }
    }
    fun rememberZoom() {
        savedZoom = zoom.scale
        savedPanX = zoom.offset.x
        savedPanY = zoom.offset.y
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // While the editor is open, a playback error never closes it or drops an edit
                // (owner report, 23 December 2026 PKT: a vault edit was lost this way). The
                // preview tries again twice; after that it says so and the edits stay.
                if (editing != null) {
                    if (editorPreviewRetries < EDITOR_PREVIEW_RETRIES) {
                        editorPreviewRetries++
                        say("The preview stopped for a moment. Your edits are kept; trying again.")
                        player.prepare()
                    } else {
                        say("The preview can't play this part right now. Your edits are kept and saved.")
                    }
                    return
                }
                currentOnProblem(videoProblemFor(error, source.local))
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                savedPlay = playWhenReady
                wantPlay = playWhenReady
                if (!playWhenReady) rememberPlace()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                ended = playbackState == Player.STATE_ENDED
                if (ended) rememberPlace()
            }


            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                // The screen stays on only while the video is actually playing.
                textureView?.keepScreenOn = isPlaying
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                quality = qualityLabel(videoSize.width, videoSize.height, player.videoFormat?.frameRate ?: -1f)
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    aspectKnown = true
                }
            }
        }
        // Each frame the player is about to show reports its own presentation time (on the
        // playback thread). While a step runs, that time goes to the main thread, where the
        // step controller decides whether it is the step's frame. The player's reported position
        // is not used: it already moves to a newer seek target before an older frame appears.
        val mainThread = android.os.Handler(android.os.Looper.getMainLooper())
        val frames = VideoFrameMetadataListener { presentationTimeUs, _, _, _ ->
            if (stepRunning.get()) {
                val frameMs = presentationTimeUs / 1000
                mainThread.post {
                    steps.rendered(frameMs)
                    stepRunning.set(steps.inFlightGeneration != null)
                }
            }
        }
        player.addListener(listener)
        player.setVideoFrameMetadataListener(frames)
        onDispose {
            rememberPlace()
            player.clearVideoFrameMetadataListener(frames)
            player.removeListener(listener)
            player.release()
        }
    }
    // The running loop: a player message at its end jumps back to its start on every pass.
    DisposableEffect(player, activeLoop) {
        val loop = activeLoop
        val message = loop?.let {
            player.createMessage { _, _ -> if (!currentIsSeeking && currentLoop == it) seekTo(it.startMs) }
                .setLooper(android.os.Looper.getMainLooper())
                .setPosition(it.endMs)
                .setDeleteAfterDelivery(false)
                .send()
        }
        onDispose { message?.cancel() }
    }
    // Position for the scrubber: state feedback only, paused while user is seeking so the
    // slider never fights finger drags or snaps back right after a seek or +/-10s tap.
    LaunchedEffect(player) {
        var lastCheckpoint = android.os.SystemClock.elapsedRealtime()
        while (true) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (player.isPlaying && now - lastCheckpoint >= Tokens.Motion.VIDEO_MEMORY_CHECKPOINT) {
                lastCheckpoint = now
                rememberPlace()
            }
            // While the editor plays its own timeline, the source's place stays where the editor
            // opened, so a rotation that closes the editor reopens the video there (Codex P2).
            if (!isSeeking && editing == null) {
                val reported = player.currentPosition.coerceAtLeast(0L)
                val pending = pendingSeekTarget
                val elapsed = android.os.SystemClock.elapsedRealtime() - pendingSeekAtMs
                if (pending == null || abs(reported - pending) < SEEK_SETTLE_TOLERANCE_MS || elapsed > SEEK_SETTLE_TIMEOUT_MS) {
                    pendingSeekTarget = null
                    position = reported
                    savedPosition = reported
                    // Backstop for the loop's player message (a seek past its end, for example).
                    val loop = currentLoop
                    if (loop != null && reported >= loop.endMs + LOOP_BACKSTOP_MS) seekTo(loop.startMs)
                }
            }
            if (player.duration > 0) duration = player.duration
            buffered = player.bufferedPosition.coerceAtLeast(0L)
            delay(Tokens.Motion.VIDEO_POSITION_REFRESH.toLong())
        }
    }
    // A step seek that never draws a frame must not block the next step. Keyed by generation:
    // a newer step restarts the timer, and an old timer can only act on its own request.
    LaunchedEffect(stepGeneration) {
        val generation = stepGeneration
        if (steps.inFlightGeneration != generation) return@LaunchedEffect
        delay(Tokens.Motion.VIDEO_STEP_TIMEOUT.toLong())
        steps.timedOut(generation)
        stepRunning.set(steps.inFlightGeneration != null)
    }
    // Controls step aside after a few seconds without a touch, paused or playing. A touch restarts
    // the wait (through [interaction]); an open More menu or a scrub keeps them up.
    // Quick (false) or Pro (true); Pro stays until collapsed. A new video opens in Quick.
    var controlsExpanded by remember(player) { mutableStateOf(false) }
    var proTab by rememberSaveable { mutableStateOf(ProTab.PLAYBACK) }
    var repeatOn by remember(player) { mutableStateOf(false) }
    LaunchedEffect(controlsVisible, interaction, isSeeking, menuOpen, stepHolding, controlsExpanded) {
        if (controlsVisible && !isSeeking && !menuOpen && !stepHolding && !controlsExpanded) {
            delay(Tokens.Motion.VIDEO_CONTROLS_HIDE.toLong())
            controlsVisible = false
        }
    }
    // A rotation or resize changes the fitted picture and the screen, so a restored pan offset is
    // limited again at once; the zoom level itself is kept.
    LaunchedEffect(viewport, shownAspect, aspectKnown, fillMode) {
        if (aspectKnown && viewport.width > 0 && viewport.height > 0) {
            val baseSize = if (fillMode) filledVideoSize(viewport, shownAspect) else fittedVideoSize(viewport, shownAspect)
            zoom.applyVideoGesture(Offset.Zero, 1f, baseSize, viewport)
            rememberZoom()
        }
    }
    // No background playback: leaving the screen pauses, and the user resumes with play. A
    // rotation also stops the activity briefly; that keeps playing where it was.
    // Background audio (stage 6, off by default) keeps the sound going instead; never through a
    // lock or for the vault.
    val backgroundAudio by vm.videoBackgroundAudio.collectAsStateWithLifecycle()
    val mayLeave = mayLeaveThePlayer(touchLocked, privacyLocked, source.restricted)
    val keepPlayingOnLeave by rememberUpdatedState(keepsPlayingWhenLeaving(backgroundAudio, touchLocked, privacyLocked, source.restricted))
    // Picture-in-picture: the small window shows the picture only, never the controls.
    var inPip by remember(activity) { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    DisposableEffect(activity) {
        val provider = activity as? androidx.core.app.OnPictureInPictureModeChangedProvider
        val listener = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { info ->
            inPip = info.isInPictureInPictureMode
        }
        provider?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { provider?.removeOnPictureInPictureModeChangedListener(listener) }
    }
    VideoMediaSession(player, enabled = wantsMediaSession(backgroundAudio, inPip, mayLeave))
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (activity?.isChangingConfigurations != true && !keepPlayingOnLeave) player.pause()
        rememberPlace()
    }
    // The resume note steps aside after a moment.
    LaunchedEffect(resumedAt) {
        if (resumedAt == null) return@LaunchedEffect
        delay(Tokens.Motion.VIDEO_RESUME_NOTE.toLong())
        resumedAt = null
    }
    // Touch lock's Unlock button is full strength for a moment after any touch, then faint again.
    LaunchedEffect(unlockHintAt) {
        if (unlockHintAt == 0L) return@LaunchedEffect
        delay(Tokens.Motion.VIDEO_UNLOCK_HINT.toLong())
        unlockHint = false
    }
    // While the privacy lock is on, the window is kept out of screenshots and the Recents preview.
    // A window that was already protected (the vault) stays as it was.
    DisposableEffect(activity, privacyLocked) {
        val window = activity?.window
        val secure = WindowManager.LayoutParams.FLAG_SECURE
        val added = privacyLocked && window != null && (window.attributes.flags and secure) == 0
        if (added) window?.addFlags(secure)
        onDispose { if (added) window?.clearFlags(secure) }
    }
    // Rotate asks for one orientation while the video is open. Leaving the player hands the
    // orientation back to the phone; the recreation that a rotation itself causes does not.
    DisposableEffect(activity) {
        val window = activity?.window
        val previousCutoutMode = window?.attributes?.layoutInDisplayCutoutMode
        if (window != null) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        onDispose {
            if (window != null && previousCutoutMode != null) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = previousCutoutMode
                }
            }
            if (activity?.isChangingConfigurations != true) {
                activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    // Compare (stage 8) is open while B's address is set; see the compare section below.
    var compareUri by remember(player) { mutableStateOf<android.net.Uri?>(null) }
    val comparing = compareUri != null
    val locked = touchLocked || privacyLocked || inPip || comparing
    LaunchedEffect(controlsVisible, locked, editing == null) { currentOnChrome(controlsVisible && !locked && editing == null) }
    // Full screen for every video (owner request, PR A): the system bars stay hidden while the
    // video is open, whether the controls show or not. A swipe from an edge shows them briefly.
    // The corners button turns it off for this video, which also puts the picture in a frame.
    VideoSystemBars(activity, fullScreen)
    val currentOnFullScreen by rememberUpdatedState(onFullScreenChange)
    LaunchedEffect(fullScreen) { currentOnFullScreen(fullScreen) }
    // The top-bar chrome is shown again when the player is left.
    DisposableEffect(Unit) {
        onDispose {
            currentOnChrome(true)
            currentOnFullScreen(true)
        }
    }

    fun touched() {
        controlsVisible = true
        interaction++
    }

    fun nowMs(): Long = pendingSeekTarget ?: player.currentPosition.coerceAtLeast(0L)

    fun startReview() {
        val at = nowMs()
        val range = reviewRange(at, skipSeconds)
        if (range == null) {
            say("Review looks back from where the video is. Play a little first.")
            return
        }
        review = ReviewSnapshot(at, savedSpeed, player.playWhenReady, range)
        // The speed shown and kept is Review's own half speed; the snapshot holds the one to go back to.
        savedSpeed = REVIEW_SPEED
        player.setPlaybackSpeed(REVIEW_SPEED)
        seekTo(range.startMs)
        player.play()
    }

    // Exit review: back exactly where, how fast and whether it was playing.
    fun exitReview() {
        val r = review ?: return
        review = null
        savedSpeed = r.speed
        player.setPlaybackSpeed(r.speed)
        seekTo(r.positionMs)
        if (r.playing) player.play() else player.pause()
    }

    // Stay here: end Review where it is now, at the speed from before.
    fun stayHere() {
        val r = review ?: return
        review = null
        savedSpeed = r.speed
        player.setPlaybackSpeed(r.speed)
    }

    fun setA() {
        val at = nowMs()
        aMs = at
        if ((bMs ?: Long.MIN_VALUE) <= at) bMs = null
        abActive = false
        say("A set at ${formatPlaybackTime(at)}. Move on and set B.")
    }

    fun setB() {
        val at = nowMs()
        val a = aMs
        if (a == null || at <= a) {
            say("B has to be after A.")
            return
        }
        bMs = at
        abActive = true
        abLoop(a, at)?.let { say(abLabel(it)) }
    }

    fun bookmarkHere() {
        val key = memoryKey ?: return
        val at = nowMs()
        val next = VideoBookmarks.added(bookmarks.toList(), at)
        if (next.size == bookmarks.size) {
            say("This moment is already bookmarked.")
            return
        }
        bookmarks.clear()
        bookmarks.addAll(next)
        VideoBookmarks.save(context, key, next)
        say("Bookmarked ${formatPlaybackTime(at)}")
    }

    fun lockTouch() {
        touchLocked = true
        controlsExpanded = false
        menuOpen = false
        unlockHint = true
        unlockHintAt = android.os.SystemClock.elapsedRealtime()
        say("Touch lock is on. The video keeps playing.")
    }

    // The privacy lock pauses at once and covers everything; it needs the phone's own check to
    // come off, so a phone with none cannot turn it on.
    fun lockPrivacy() {
        if (!PlayerUnlock.ready(context)) {
            say(PRIVACY_LOCK_NEEDS_SCREEN_LOCK)
            return
        }
        player.pause()
        controlsExpanded = false
        menuOpen = false
        bookmarksOpen = false
        privacyProblem = null
        privacyLocked = true
        rememberPlace()
    }

    // Clips (stage 7): a part of a video on this phone saved as a new video; see VideoClip.kt.
    val clipper = remember(context) { ClipExporter(context.applicationContext) }
    DisposableEffect(clipper) { onDispose { clipper.cancel() } }
    var clipOpen by remember(player) { mutableStateOf(false) }
    var clipExporting by remember(player) { mutableStateOf(false) }
    var clipProgress by remember(player) { mutableStateOf<Int?>(null) }
    LaunchedEffect(clipExporting) {
        while (clipExporting) {
            clipProgress = clipper.progress()
            delay(Tokens.Motion.VIDEO_POSITION_REFRESH.toLong())
        }
    }
    val clipUri = remember(source.uri) { android.net.Uri.parse(source.uri) }
    val vaultMode = source.restricted && saveEditedVideo != null
    val canClip = source.local && !source.restricted && (clipUri.scheme == "content" || clipUri.scheme == "file")

    fun sourceBytes(): Long = source.sizeBytes ?: runCatching {
        if (clipUri.scheme == "file") {
            java.io.File(clipUri.path.orEmpty()).length()
        } else {
            context.contentResolver.query(clipUri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
            } ?: 0L
        }
    }.getOrDefault(0L)

    fun saveClip(range: ClipRange) {
        val free = runCatching { android.os.StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L)
        if (!clipFits(free, sourceBytes(), duration, range)) {
            say("There is not enough free space on the phone for this clip.")
            return
        }
        val name = com.drivelift.app.data.clipFileName(source.name, range.startMs, range.endMs)
        clipExporting = true
        clipProgress = null
        clipper.start(clipUri, range, name) { result ->
            clipExporting = false
            clipOpen = false
            menuOpen = false
            when (result) {
                is ClipResult.Saved -> say("Clip saved to Movies/${com.drivelift.app.data.CLIP_FOLDER} as ${result.name}." + (result.note?.let { " $it" } ?: ""))
                is ClipResult.Failed -> say("The clip was not saved: ${result.reason}.")
                ClipResult.Cancelled -> Unit
            }
        }
    }

    // The editor (owner request, 20 December 2026): drafts, and what to restore when it closes.
    val drafts = remember(context, source.editorDrafts) {
        source.editorDrafts ?: com.drivelift.app.feature.editor.EditorDraftStore(context.applicationContext)
    }
    // Vault videos keep encrypted drafts inside the vault (owner report, 23 December 2026 PKT).
    val vaultDrafts = vaultMode && source.editorDrafts != null
    val draftId = remember(source.uri) { com.drivelift.app.feature.editor.EditorDraftStore.projectIdFor(source.uri) }
    var draftAvailable by remember(source.key) { mutableStateOf(false) }
    var editorReturnMs by remember(player) { mutableLongStateOf(0L) }
    var editorRepeat by remember(player) { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var editorSpeed by remember(player) { mutableFloatStateOf(1f) }
    val draftAccountHash by vm.connectedAccountHash.collectAsStateWithLifecycle()
    val driveDraftId = remember(driveEdit?.file, draftAccountHash) {
        driveEdit?.let { driveEditDraftId(draftAccountHash, it.file) }
    }
    // Drive download-then-edit state (reuses AppViewModel.downloadDriveFileToCache and LightFillCard).
    var savedDownloadPath by rememberSaveable(source.key) { mutableStateOf<String?>(null) }
    var downloadedFile by remember(source.key) {
        mutableStateOf<java.io.File?>(savedDownloadPath?.let { java.io.File(it) }?.takeIf { it.exists() })
    }
    var askMobileDownload by remember(source.key) { mutableStateOf(false) }
    var downloadActive by remember(source.key) { mutableStateOf(false) }
    var downloadBytes by remember(source.key) { mutableLongStateOf(0L) }
    var downloadTotal by remember(source.key) { mutableLongStateOf(0L) }
    var downloadError by remember(source.key) { mutableStateOf<String?>(null) }
    var downloadJob by remember(source.key) { mutableStateOf<Job?>(null) }
    var downloadAttemptId by remember(source.key) { mutableIntStateOf(0) }
    var pendingDriveResume by remember(source.key) { mutableStateOf(false) }
    DisposableEffect(source.key) {
        onDispose {
            ++downloadAttemptId
            downloadJob?.cancel()
            if (activity?.isChangingConfigurations != true && vm.activeEditorFor(source.key) == null) {
                cleanupDriveEditFile(downloadedFile)
                sweepDriveEditCache(context.cacheDir, keep = null)
                savedDownloadPath = null
            }
        }
    }
    LaunchedEffect(source.key, editing == null, driveDraftId) {
        if (editing != null) return@LaunchedEffect
        if (canClip) {
            draftAvailable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.has(draftId) }
        } else if (driveDraftId != null) {
            draftAvailable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.has(driveDraftId) }
        } else if (vaultDrafts) {
            draftAvailable = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.has(draftId) }
        }
    }

    fun sourceModifiedMs(): Long = runCatching {
        if (clipUri.scheme == "file") {
            java.io.File(clipUri.path.orEmpty()).lastModified()
        } else {
            context.contentResolver.query(clipUri, arrayOf(android.provider.MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) * 1000L else 0L
            } ?: 0L
        }
    }.getOrDefault(0L)

    fun openEditorWithLocalFile(localFile: java.io.File, resume: Boolean) {
        scope.launch {
            val fileUri = android.net.Uri.fromFile(localFile).toString()
            val stableDraftId = driveDraftId ?: com.drivelift.app.feature.editor.EditorDraftStore.projectIdFor(fileUri)
            val total = duration.takeIf { it > 0L }
                ?: player.duration.takeIf { it > 0L }
                ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        android.media.MediaMetadataRetriever().use { r ->
                            r.setDataSource(localFile.absolutePath)
                            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                        }
                    }.getOrNull()
                }
            if (total == null || total <= 0L) {
                say("The video's length is not known yet. Try again in a moment.")
                return@launch
            }
            val fps = player.videoFormat?.frameRate?.takeIf { it > 0f } ?: DEFAULT_FRAME_RATE
            val media = com.drivelift.app.feature.editor.EditorMedia(
                id = "m1",
                uri = fileUri,
                name = source.name,
                durationUs = total * 1000L,
                sizeBytes = localFile.length(),
                modifiedMs = localFile.lastModified(),
                frameUs = (1_000_000.0 / fps).toLong(),
            )
            val draft = if (resume) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.load(stableDraftId) }
            } else {
                null
            }
            val usable = draft?.let { d ->
                rebindDriveDraft(
                    draft = d,
                    expectedDraftId = stableDraftId,
                    media = media,
                    driveSizeBytes = driveEdit?.file?.size ?: media.sizeBytes,
                )
            }
            if (resume && usable == null) say("The draft no longer matches this video, so the editor starts fresh.")
            val range = (review?.range ?: abLoop(aMs, bMs))?.let { com.drivelift.app.feature.editor.TimeRange(it.startMs * 1000L, it.endMs * 1000L) }
            val project = usable ?: com.drivelift.app.feature.editor.EditorProject.startingWith(stableDraftId, source.name, media)
            review?.let { r ->
                review = null
                savedSpeed = r.speed
            }
            abActive = false
            editorReturnMs = nowMs()
            editorRepeat = player.repeatMode
            editorSpeed = savedSpeed
            player.pause()
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.setPlaybackSpeed(1f)
            controlsExpanded = false
            menuOpen = false
            editorNavState = com.drivelift.app.feature.editor.EditorUiNavState()
            val opened = com.drivelift.app.feature.editor.EditorSession.open(project, if (usable == null) range else null)
            editing = opened
            vm.updateActiveEditor(source.key, opened, editorNavState)
        }
    }

    fun startDriveEditDownload(config: DriveEditConfig, resume: Boolean) {
        val previousJob = downloadJob
        previousJob?.cancel()
        val attempt = ++downloadAttemptId
        val target = driveEditAttemptFile(context.cacheDir, config.file, attempt)
        player.pause()
        controlsExpanded = false
        menuOpen = false
        askMobileDownload = false
        downloadActive = true
        downloadBytes = 0L
        downloadTotal = config.file.size
        downloadError = null
        downloadJob = scope.launch {
            try {
                // Wait for any cancelled prior download to finish its cleanup before sweeping.
                previousJob?.join()
                if (downloadAttemptId != attempt) {
                    cleanupDriveEditFile(target)
                    return@launch
                }
                val cached = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    sweepDriveEditCache(context.cacheDir, keep = target)
                    vm.downloadDriveFileToCache(config.file, targetFile = target) { done, all ->
                        if (downloadAttemptId == attempt) {
                            downloadBytes = done
                            if (all > 0L) downloadTotal = all
                        }
                    }
                }
                if (downloadAttemptId != attempt) {
                    cleanupDriveEditFile(target)
                    return@launch
                }
                downloadedFile = cached
                savedDownloadPath = cached.absolutePath
                downloadActive = false
                openEditorWithLocalFile(cached, resume = resume)
            } catch (e: CancellationException) {
                cleanupDriveEditFile(target)
                if (downloadAttemptId == attempt) downloadActive = false
                throw e
            } catch (_: AuthRequiredException) {
                cleanupDriveEditFile(target)
                if (downloadAttemptId == attempt) {
                    downloadError = "Google Drive authorization expired. Reconnect and try again."
                }
            } catch (e: Exception) {
                cleanupDriveEditFile(target)
                if (downloadAttemptId == attempt) {
                    downloadError = describeError(e)
                }
            }
        }
    }

    fun requestDriveEdit(config: DriveEditConfig, resume: Boolean) {
        pendingDriveResume = resume
        val existing = downloadedFile
        if (existing != null && existing.exists() && (config.file.size <= 0L || existing.length() == config.file.size)) {
            openEditorWithLocalFile(existing, resume = resume)
            return
        }
        val free = runCatching { android.os.StatFs(context.cacheDir.path).availableBytes }.getOrDefault(0L)
        if (!driveEditSpaceFits(free, config.file.size)) {
            val needed = driveEditRequiredBytes(config.file.size)
            say("Not enough free space to download this video for editing. Needs about ${formatBytes(context, needed)}, ${formatBytes(context, free)} available.")
            return
        }
        if (shouldConfirmMobileDownload(config.file.size, isOnMobileData(context))) {
            askMobileDownload = true
            return
        }
        startDriveEditDownload(config, resume = resume)
    }

    fun openEditor(resume: Boolean) {
        val config = driveEdit
        if (!canClip && !vaultMode && config != null) {
            requestDriveEdit(config, resume = resume)
            return
        }
        if (!canClip && !vaultMode) {
            say("The editor works on videos on this phone. Download this one first.")
            return
        }
        val total = duration.takeIf { it > 0L } ?: player.duration.takeIf { it > 0L }
        if (total == null) {
            say("The video's length is not known yet. Try again in a moment.")
            return
        }
        val fps = player.videoFormat?.frameRate?.takeIf { it > 0f } ?: DEFAULT_FRAME_RATE
        val media = com.drivelift.app.feature.editor.EditorMedia(
            id = "m1",
            uri = source.uri,
            name = source.name,
            durationUs = total * 1000L,
            sizeBytes = sourceBytes(),
            modifiedMs = if (vaultMode) 0L else sourceModifiedMs(),
            frameUs = (1_000_000.0 / fps).toLong(),
        )
        // Vault drafts are read and written only through the vault's encrypted store.
        val effectiveResume = resume && (!vaultMode || vaultDrafts)
        val projectId = if (vaultMode && !vaultDrafts) "vault-session" else draftId
        val draft = if (effectiveResume) drafts.load(draftId) else null
        val usable = draft?.takeIf { d -> d.mediaById("m1")?.sameRevisionAs(media) == true }
        if (effectiveResume && usable == null) say("The draft no longer matches this video, so the editor starts fresh.")
        // A Review or A-B range becomes the marked range; the whole video stays on the timeline.
        val range = (review?.range ?: abLoop(aMs, bMs))?.let { com.drivelift.app.feature.editor.TimeRange(it.startMs * 1000L, it.endMs * 1000L) }
        val project = usable ?: com.drivelift.app.feature.editor.EditorProject.startingWith(projectId, source.name, media)
        // Review and the A-B loop stop, so their jumps never move the editor's playback.
        review?.let { r ->
            review = null
            savedSpeed = r.speed
        }
        abActive = false
        editorReturnMs = nowMs()
        editorRepeat = player.repeatMode
        editorSpeed = savedSpeed
        player.pause()
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.setPlaybackSpeed(1f)
        controlsExpanded = false
        menuOpen = false
        editorNavState = com.drivelift.app.feature.editor.EditorUiNavState()
        val opened = com.drivelift.app.feature.editor.EditorSession.open(project, if (usable == null) range else null)
        editing = opened
        vm.updateActiveEditor(source.key, opened, editorNavState)
    }

    fun exitEditor() {
        editing = null
        editorNavState = com.drivelift.app.feature.editor.EditorUiNavState()
        vm.clearActiveEditor(source.key)
        // Stop/reset before clearing editor effects so Media3 1.8 tears down the effects sink
        // synchronously before re-preparing normal playback (VideoEditorHost dispose skips stop()).
        player.stop()
        player.setVideoEffects(emptyList())
        player.setMediaItem(
            MediaItem.Builder()
                .setUri(source.uri)
                .setMediaMetadata(
                    androidx.media3.common.MediaMetadata.Builder()
                        .setTitle(if (source.restricted) null else source.name)
                        .build(),
                )
                .build(),
            editorReturnMs,
        )
        player.prepare()
        player.repeatMode = editorRepeat
        player.setPlaybackSpeed(editorSpeed)
        textureView?.let { player.setVideoTextureView(it) }
        if (!vaultMode || vaultDrafts) draftAvailable = true
        touched()
    }

    // Compare (stage 8): this video (A) beside one picked from the phone (B); see VideoCompare.kt.
    var compareSwapped by remember(player) { mutableStateOf(false) }
    var compareOffset by remember(player) { mutableLongStateOf(0L) }
    var compareSoundB by remember(player) { mutableStateOf(false) }
    var compareStill by remember(player) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var compareStillMode by remember(player) { mutableStateOf(false) }
    var compareAspect by remember(player) { mutableFloatStateOf(DEFAULT_ASPECT) }
    val companion = remember(compareUri) { compareUri?.let { companionPlayer(context, it) } }
    fun refreshStill(target: Long?) {
        val uri = compareUri ?: return
        if (!compareStillMode) return
        scope.launch { compareStill = target?.let { decodeSourceFrame(context, uri, it) } }
    }
    // B follows A: at A's time plus the offset, or paused where that is outside B.
    fun syncCompanion(aMs: Long, exact: Boolean = true) {
        val target = companionTarget(aMs, compareOffset, companion?.duration?.takeIf { it > 0L } ?: 0L)
        companion?.let { c ->
            c.setSeekParameters(if (exact) SeekParameters.EXACT else SeekParameters.CLOSEST_SYNC)
            if (target != null) c.seekTo(target) else c.pause()
        }
        refreshStill(target)
    }
    DisposableEffect(companion) {
        val c = companion ?: return@DisposableEffect onDispose {}
        c.volume = 0f
        val listener = object : Player.Listener {
            // The phone could not run a second player: B shows the still frame at A's time instead.
            override fun onPlayerError(error: PlaybackException) {
                compareStillMode = true
                refreshStill(companionTarget(player.currentPosition, compareOffset, 0L))
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) compareAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }
        }
        c.addListener(listener)
        // B starts lined up with A's place, not at its own beginning.
        syncCompanion(player.currentPosition)
        onDispose {
            c.removeListener(listener)
            c.release()
        }
    }
    // While both play, B is pulled back in line when it drifts.
    LaunchedEffect(companion) {
        val c = companion ?: return@LaunchedEffect
        while (true) {
            delay(Tokens.Motion.VIDEO_COMPARE_SYNC.toLong())
            if (player.isPlaying && !isSeeking) {
                val target = companionTarget(player.currentPosition, compareOffset, c.duration.takeIf { it > 0L } ?: 0L)
                if (target == null) c.pause() else if (drifted(c.currentPosition, target)) c.seekTo(target)
            }
        }
    }
    val pickCompare = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.GetContent(),
    ) { uri ->
        if (source.restricted) return@rememberLauncherForActivityResult
        if (uri != null) {
            player.pause()
            controlsExpanded = false
            menuOpen = false
            compareOffset = 0L
            compareSoundB = false
            compareStill = null
            compareStillMode = false
            compareUri = uri
        }
    }

    fun exitCompare() {
        compareUri = null
        compareStill = null
        compareStillMode = false
        player.volume = 1f
        textureView?.let { player.setVideoTextureView(it) }
        touched()
    }

    fun enterPictureInPicture() {
        if (source.restricted) {
            say("Vault videos stay in DriveLift.")
            return
        }
        val host = activity
        if (host == null || !pictureInPictureSupported(context)) {
            say("This phone does not offer picture-in-picture.")
            return
        }
        if (!mayLeave) {
            say(if (source.restricted) "Vault videos stay in DriveLift." else "Turn the lock off first.")
            return
        }
        controlsExpanded = false
        menuOpen = false
        val size = player.videoSize
        val turned = isSideways(quarterTurns)
        val params = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(if (turned) pipAspect(size.height, size.width) else pipAspect(size.width, size.height))
            .build()
        if (runCatching { host.enterPictureInPictureMode(params) }.getOrDefault(false) != true) {
            say("Picture-in-picture could not open now.")
        }
    }

    fun unlockPrivacy() {
        val opened = PlayerUnlock.prompt(
            context,
            onUnlocked = {
                privacyLocked = false
                privacyProblem = null
                touched()
            },
            onNotUnlocked = { privacyProblem = it },
        )
        if (!opened) privacyProblem = "The check could not open here. Close the video and open it again."
    }

    // Gesture readouts in the middle of the picture; they fade a moment after the last change.
    var gestureBadge by remember(player) { mutableStateOf<String?>(null) }
    var gestureBadgeAt by remember(player) { mutableLongStateOf(0L) }
    var swipeTarget by remember(player) { mutableLongStateOf(0L) }
    LaunchedEffect(gestureBadgeAt) {
        if (gestureBadgeAt == 0L) return@LaunchedEffect
        delay(Tokens.Motion.VIDEO_GESTURE_BADGE.toLong())
        gestureBadge = null
    }
    // Sideways swipes seek (owner's gesture table) unless More > Sideways swipe was changed.
    val swipeSeek by vm.videoSwipeSeek.collectAsStateWithLifecycle()

    // Double taps on one side add up: the total shows until the run ends.
    var streakTotal by remember(player) { mutableLongStateOf(0L) }
    var streakAt by remember(player) { mutableLongStateOf(0L) }
    fun skipStreak(deltaMs: Long) {
        val now = android.os.SystemClock.elapsedRealtime()
        val continuing = now - streakAt < Tokens.Motion.VIDEO_SKIP_STREAK && (streakTotal < 0) == (deltaMs < 0) && streakTotal != 0L
        streakTotal = if (continuing) streakTotal + deltaMs else deltaMs
        streakAt = now
        skipBy(deltaMs)
        gestureBadge = skipTotalLabel(streakTotal)
        gestureBadgeAt = now
    }

    // The middle double tap: 2x on the tapped point, and again back to exactly the earlier view.
    // A pinch, Fit / Fill or another video forgets what it would go back to.
    var quickZoomRestore by remember(source.key) { mutableStateOf<Pair<Float, Offset>?>(null) }
    fun toggleQuickZoom(tap: Offset) {
        val pic = if (fillMode) filledVideoSize(viewport, shownAspect) else fittedVideoSize(viewport, shownAspect)
        val restore = quickZoomRestore
        if (restore != null) {
            zoom.scale = restore.first
            zoom.offset = restore.second
            quickZoomRestore = null
        } else {
            quickZoomRestore = zoom.scale to zoom.offset
            if (zoom.scale > ZOOMED_THRESHOLD) {
                // Already zoomed by hand: the first tap goes back to the whole picture.
                zoom.scale = 1f
                zoom.offset = Offset.Zero
            } else {
                zoom.scale = QUICK_ZOOM
                zoom.offset = quickZoomOffset(tap, viewport, QUICK_ZOOM)
            }
        }
        // Kept inside the picture's edges, as for a pinch.
        zoom.applyVideoGesture(Offset.Zero, 1f, pic, viewport)
        rememberZoom()
    }

    // Brightness for this screen only, given back when the player closes. Volume is the media
    // stream, set through the volume panel's own control.
    val audioVolumes = remember(context) {
        com.drivelift.app.feature.volumebubble.AudioVolumes(context.getSystemService(android.media.AudioManager::class.java))
    }
    val windowBrightnessBefore = remember(activity) { activity?.window?.attributes?.screenBrightness ?: -1f }
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let { w -> w.attributes = w.attributes.apply { screenBrightness = windowBrightnessBefore } }
        }
    }
    fun brightnessPercent(): Float {
        val now = activity?.window?.attributes?.screenBrightness ?: -1f
        if (now >= 0f) return now * 100f
        val system = runCatching {
            android.provider.Settings.System.getInt(context.contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(128)
        return system / 255f * 100f
    }
    fun setBrightnessPercent(percent: Float) {
        activity?.window?.let { w ->
            w.attributes = w.attributes.apply { screenBrightness = (percent / 100f).coerceIn(0.01f, 1f) }
        }
    }
    fun volumePercent(): Float {
        val max = audioVolumes.max(com.drivelift.app.feature.volumebubble.PanelStream.MEDIA).coerceAtLeast(1)
        return audioVolumes.level(com.drivelift.app.feature.volumebubble.PanelStream.MEDIA) * 100f / max
    }
    fun setVolumePercent(percent: Float): Int {
        val max = audioVolumes.max(com.drivelift.app.feature.volumebubble.PanelStream.MEDIA).coerceAtLeast(1)
        val step = volumeStep(percent, max)
        audioVolumes.set(com.drivelift.app.feature.volumebubble.PanelStream.MEDIA, step)
        return step * 100 / max
    }

    // One tap on a frame-step button: pause first, then move about one frame. Rapid taps count
    // from the newest step target.
    fun stepFrame(forward: Boolean) {
        player.pause()
        val queued = steps.latest
        val now = player.currentPosition
        val target = frameStepTarget(
            queued ?: now, duration, player.videoFormat?.frameRate ?: -1f, forward,
            afterSeek = queued != null || lastSeekTarget == now,
        )
        // A step out of a running loop is an explicit seek: Review ends and A-B pauses there.
        noteUserSeek(target)
        steps.tap(target)
        pendingSeekTarget = target
        pendingSeekAtMs = android.os.SystemClock.elapsedRealtime()
        position = target
        savedPosition = target
        touched()
    }

    // Holding forward plays at HOLD_SPEED (muted, as slow audio is only noise) and letting go
    // pauses on that frame. Holding back repeats single-frame steps: real reverse playback is
    // not possible on most phones, so it is choppy.
    fun startStepHold(forward: Boolean) {
        holdJob?.cancel()
        holdJob = null
        if (forward) {
            if (player.playbackState == Player.STATE_ENDED) return
            val waiting = steps.pendingTarget
            if (waiting != null) seekTo(waiting) else { steps.clear(); stepRunning.set(false) }
            volumeBeforeHold = player.volume
            player.volume = 0f
            player.setPlaybackSpeed(HOLD_SPEED)
            player.play()
        } else {
            holdJob = scope.launch {
                while (true) {
                    stepFrame(false)
                    if (position <= 0L) break
                    delay(holdStepIntervalMs(player.videoFormat?.frameRate ?: -1f))
                }
            }
        }
        stepHolding = true
        touched()
    }

    fun endStepHold(forward: Boolean) {
        holdJob?.cancel()
        holdJob = null
        if (forward && stepHolding) {
            player.pause()
            player.setPlaybackSpeed(savedSpeed)
            player.volume = volumeBeforeHold
            val reported = player.currentPosition.coerceAtLeast(0L)
            position = reported
            savedPosition = reported
        }
        stepHolding = false
        touched()
    }

    fun captureFrame() {
        val view = textureView
        val size = player.videoSize
        if (view == null || size.width <= 0 || size.height <= 0) {
            scope.launch { vm.messages.emit("The video is not showing a picture yet. Try again in a moment.") }
            return
        }
        capturing = true
        val at = player.currentPosition
        // The frame on screen, at the video's size; zoom and screen size do not affect it.
        val shown = view.getBitmap(size.width, size.height)
        val fileUri = android.net.Uri.parse(source.uri)
        val canDecode = source.local && !source.restricted && (fileUri.scheme == "content" || fileUri.scheme == "file")
        scope.launch {
            // For a file on this phone, the source frame itself from the decoder, at the file's
            // own resolution (the screen copy is the fallback); never for the vault.
            val bitmap = (if (canDecode) decodeSourceFrame(context, fileUri, at) else null) ?: shown
            if (bitmap != null) {
                (saveFrame ?: vm::saveVideoFrame)(bitmap, source.name, at)
            } else {
                vm.messages.emit("Couldn't capture this frame.")
            }
            capturing = false
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(if (fullScreen) GlassPalette.OledBlack else MaterialTheme.colorScheme.background)
            .testTag("video-stage-root"),
    ) {
        val basePictureSize = if (fillMode) filledVideoSize(viewport, shownAspect) else fittedVideoSize(viewport, shownAspect)
        Box(
            Modifier
                .fillMaxSize()
                .videoStageFrame(fullScreen)
                .background(GlassPalette.OledBlack)
                .clipToBounds()
                .onSizeChanged { viewport = it }
                .testTag("video-stage"),
            contentAlignment = Alignment.Center,
        ) {
            // Full screen, fitted or filled to the video's shape; the top bar overlays it while the
            // controls are shown. A TextureView, unlike a SurfaceView, can be scaled for zoom.
            // The texture is laid out in the video's own shape and then turned as a whole, so the
            // picture is never stretched. Its box is the target size with the sides swapped after a
            // quarter turn, which turns back to exactly the target size on screen.
            val density = LocalDensity.current
            val box = unturnedSize(basePictureSize, quarterTurns)
            val surfaceModifier = Modifier
                .requiredSize(with(density) { box.width.toDp() }, with(density) { box.height.toDp() })
                .testTag("viewer-video")
                .graphicsLayer(
                    rotationZ = quarterTurnDegrees(quarterTurns).toFloat(),
                    scaleX = zoom.scale,
                    scaleY = zoom.scale,
                    translationX = zoom.offset.x,
                    translationY = zoom.offset.y,
                )
            val surfaceOverride = LocalVideoSurfaceOverride.current
            if (surfaceOverride != null) {
                surfaceOverride(surfaceModifier)
            } else {
                AndroidView(
                    factory = { viewContext ->
                        TextureView(viewContext).also { view ->
                            player.setVideoTextureView(view)
                            view.keepScreenOn = player.isPlaying
                            textureView = view
                        }
                    },
                    modifier = surfaceModifier,
                )
            }
        }
        // Taps, double taps, swipes and pinch on the picture; see VideoGestures.kt for the table.
        val guardPx = with(LocalDensity.current) { Tokens.VideoEdgeGuard.toPx() }
        // The touch handlers outlive a composition: read the picture's shape and the zoom toggle
        // as they are now, so a portrait video's real shape is used once the player reports it.
        val currentShownAspect by rememberUpdatedState(shownAspect)
        val currentToggleQuickZoom by rememberUpdatedState<(Offset) -> Unit>({ toggleQuickZoom(it) })
        Box(
            Modifier
                .fillMaxSize()
                .testTag("video-touch")
                .pointerInput(player, fillMode, swipeSeek) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var pastSlop = false
                        var totalPan = Offset.Zero
                        var totalZoom = 1f
                        val slop = viewConfiguration.touchSlop
                        // What a one-finger drag on an unzoomed picture became, once past the slop.
                        var mode: SwipeMode? = null
                        var seekingGesture = false
                        val startX = down.position.x
                        val guarded = inEdgeGuard(startX, size.width.toFloat(), guardPx)
                        val startPosition = pendingSeekTarget ?: position
                        val startLevel = if (startX < size.width / 2f) brightnessPercent() else volumePercent()
                        // The first finger's last change: a real lift arrives unconsumed, a lift Android
                        // made up to cancel the touch arrives consumed.
                        var lastChange: androidx.compose.ui.input.pointer.PointerInputChange? = null
                        try {
                            do {
                                val event = awaitPointerEvent()
                                event.changes.firstOrNull { it.id == down.id }?.let { lastChange = it }
                                val fingers = event.changes.count { it.pressed }
                                val zoomedNow = zoom.scale > ZOOMED_THRESHOLD
                                if (fingers >= 2 && mode != null) {
                                    // A second finger cancels a swipe that has not been lifted yet.
                                    if (seekingGesture) {
                                        cancelLiveSeek()
                                        isSeeking = false
                                        seekingGesture = false
                                    }
                                    mode = SwipeMode.CANCELLED
                                    gestureBadge = null
                                }
                                val pinchOrPan = fingers >= 2 || (zoomedNow && mode == null)
                                if (pinchOrPan && !event.changes.any { it.isConsumed }) {
                                    val gestureZoom = event.calculateZoom()
                                    val pan = event.calculatePan()
                                    if (!pastSlop) {
                                        totalZoom *= gestureZoom
                                        totalPan += pan
                                        pastSlop = abs(totalZoom - 1f) > 0.02f || totalPan.getDistance() > slop
                                    } else if (gestureZoom != 1f || pan != Offset.Zero) {
                                        val pic = if (fillMode) filledVideoSize(viewport, currentShownAspect) else fittedVideoSize(viewport, currentShownAspect)
                                        zoom.applyVideoGesture(pan, gestureZoom, pic, viewport)
                                        rememberZoom()
                                        // A hand-made zoom replaces what the middle double tap would restore.
                                        quickZoomRestore = null
                                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                                    }
                                } else if (fingers == 1 && !zoomedNow && !guarded && mode != SwipeMode.CANCELLED) {
                                    val change = event.changes.first { it.id == down.id || it.pressed }
                                    val moved = change.position - down.position
                                    if (mode == null && moved.getDistance() > slop) {
                                        mode = when {
                                            abs(moved.x) > abs(moved.y) -> if (swipeSeek && duration > 0L) SwipeMode.SEEK else SwipeMode.PAGER
                                            startX < size.width / 2f -> SwipeMode.BRIGHTNESS
                                            else -> SwipeMode.VOLUME
                                        }
                                        if (mode == SwipeMode.SEEK) {
                                            seekingGesture = true
                                            isSeeking = true
                                            beginLiveSeek(startPosition)
                                        }
                                    }
                                    when (mode) {
                                        SwipeMode.SEEK -> {
                                            swipeTarget = swipeSeekTarget(startPosition, moved.x, size.width.toFloat(), duration)
                                            previewSeek(swipeTarget)
                                            gestureBadge = swipeSeekLabel(swipeTarget, startPosition)
                                            change.consume()
                                        }
                                        SwipeMode.BRIGHTNESS -> {
                                            val pct = levelAfterSwipe(startLevel, moved.y, size.height.toFloat())
                                            setBrightnessPercent(pct)
                                            gestureBadge = levelLabel("Brightness", pct.toInt())
                                            change.consume()
                                        }
                                        SwipeMode.VOLUME -> {
                                            val pct = levelAfterSwipe(startLevel, moved.y, size.height.toFloat())
                                            gestureBadge = levelLabel("Volume", setVolumePercent(pct))
                                            change.consume()
                                        }
                                        // Left to the viewer, which turns the page to the next or previous file.
                                        else -> Unit
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            val released = lastChange?.let { !it.pressed && !it.isConsumed } == true
                            if (mode == SwipeMode.SEEK && released) {
                                commitLiveSeek(swipeTarget)
                                isSeeking = false
                                seekingGesture = false
                                touched()
                            }
                        } finally {
                            if (seekingGesture) {
                                cancelLiveSeek()
                                isSeeking = false
                                seekingGesture = false
                            }
                            if (mode != null && mode != SwipeMode.PAGER) gestureBadgeAt = android.os.SystemClock.elapsedRealtime()
                        }
                    }
                }
                .pointerInput(player, skipSeconds) {
                    detectTapGestures(
                        onTap = {
                            // Pro steps down to Quick; Quick hides (Cinema); Cinema shows Quick.
                            when {
                                controlsVisible && controlsExpanded -> {
                                    controlsExpanded = false
                                    touched()
                                }
                                controlsVisible -> controlsVisible = false
                                else -> touched()
                            }
                        },
                        onDoubleTap = { offset ->
                            when (tapZone(offset.x, size.width.toFloat())) {
                                TapZone.CENTER -> currentToggleQuickZoom(offset)
                                TapZone.LEFT -> skipStreak(-skipMs(skipSeconds))
                                TapZone.RIGHT -> skipStreak(skipMs(skipSeconds))
                            }
                        },
                    )
                },
        )
        gestureBadge?.let { text ->
            VideoGestureBadge(text, Modifier.align(Alignment.Center).zIndex(3f))
        }
        if (clipOpen) {
            ClipDialog(
                sourceName = source.name,
                suggested = remember(clipOpen) { suggestedClip(aMs, bMs, review?.range, nowMs(), duration) },
                durationMs = duration,
                progress = clipProgress,
                exporting = clipExporting,
                onSave = { saveClip(it) },
                onCancel = {
                    if (clipExporting) {
                        clipper.cancel()
                        clipExporting = false
                        say("Clip stopped. Nothing was saved.")
                    }
                    clipOpen = false
                    menuOpen = false
                    touched()
                },
            )
        }
        if (bookmarksOpen) {
            BookmarksDialog(
                marks = bookmarks.toList(),
                onGo = { ms ->
                    bookmarksOpen = false
                    menuOpen = false
                    noteUserSeek(ms)
                    seekTo(ms)
                    touched()
                },
                onRemove = { ms ->
                    bookmarks.remove(ms)
                    memoryKey?.let { VideoBookmarks.save(context, it, bookmarks.toList()) }
                },
                onUndo = { ms ->
                    val next = VideoBookmarks.added(bookmarks.toList(), ms)
                    bookmarks.clear()
                    bookmarks.addAll(next)
                    memoryKey?.let { VideoBookmarks.save(context, it, next) }
                },
                onDismiss = {
                    bookmarksOpen = false
                    menuOpen = false
                    touched()
                },
            )
        }
        val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        // Back closes Pro first, then the viewer as before.
        androidx.activity.compose.BackHandler(enabled = controlsVisible && controlsExpanded && !locked) {
            controlsExpanded = false
            touched()
        }
        // Touch lock holds Back too; the Unlock button comes up full strength instead.
        androidx.activity.compose.BackHandler(enabled = touchLocked && !privacyLocked) {
            unlockHint = true
            unlockHintAt = android.os.SystemClock.elapsedRealtime()
        }
        resumedAt?.let { at ->
            if (!locked) {
                ResumeChip(
                    positionMs = at,
                    onRestart = {
                        resumedAt = null
                        noteUserSeek(0L)
                        seekTo(0L)
                        touched()
                    },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(3f)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                        .padding(top = Tokens.Edge * 3),
                )
            }
        }
        // The panel docks at the bottom, or floats where its grip left it (stage 5).
        val pins by vm.videoPins.collectAsStateWithLifecycle()
        val floating by vm.videoFloating.collectAsStateWithLifecycle()
        var floatSpot by remember(landscape) { mutableStateOf(vm.videoFloatSpot(landscape)) }
        var floatDrag by remember(landscape) { mutableStateOf<Offset?>(null) }
        var stripSize by remember { mutableStateOf(IntSize.Zero) }
        if (controlsVisible && !locked) BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .zIndex(2f)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(Tokens.Edge),
        ) {
            val freeW = (constraints.maxWidth - stripSize.width).coerceAtLeast(0).toFloat()
            val freeH = (constraints.maxHeight - stripSize.height).coerceAtLeast(0).toFloat()
            fun clampFloat(o: Offset) = Offset(o.x.coerceIn(0f, freeW), o.y.coerceIn(0f, freeH))
            val floatAt = clampFloat(floatDrag ?: Offset(floatSpot.x * freeW, floatSpot.y * freeH))
            VideoControls(
                state = VideoUiState(
                    playing = wantPlay && !ended,
                    position = position,
                    duration = duration,
                    speed = savedSpeed,
                    quality = quality,
                    capturing = capturing,
                    zoomed = zoom.scale > ZOOMED_THRESHOLD,
                    fillMode = fillMode,
                    buffered = buffered,
                ),
                onPlayPause = {
                    // Decided by intent, not by isPlaying: a buffering stream can still be paused.
                    if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
                        player.pause()
                    } else {
                        // After the end, Play starts the video again from the beginning. A step
                        // still waiting is applied first, so playback starts where the user stepped.
                        val waiting = steps.pendingTarget
                        if (player.playbackState == Player.STATE_ENDED) seekTo(0)
                        else if (waiting != null) seekTo(waiting)
                        else {
                            steps.clear()
                            stepRunning.set(false)
                        }
                        player.play()
                    }
                    touched()
                },
                onSeek = { target ->
                    commitLiveSeek(target)
                    touched()
                },
                onSkip = { deltaMs ->
                    skipBy(deltaMs)
                    touched()
                },
                onSpeed = { picked ->
                    savedSpeed = picked
                    player.setPlaybackSpeed(picked)
                    touched()
                },
                onRotate = {
                    activity?.requestedOrientation = rotatedOrientation(landscape)
                    touched()
                },
                turns = quarterTurns,
                onTurn = {
                    quarterTurns = nextQuarterTurn(quarterTurns)
                    touched()
                },
                onCapture = {
                    captureFrame()
                    touched()
                },
                onStepFrame = { forward -> stepFrame(forward) },
                onStepHold = { forward, held -> if (held) startStepHold(forward) else endStepHold(forward) },
                skipSeconds = skipSeconds,
                onSkipSecondsChange = { vm.setSkipSeconds(it) },
                onScrubbingChange = { active ->
                    if (active) beginLiveSeek(pendingSeekTarget ?: position)
                    else if (liveSeek.active) cancelLiveSeek()
                    isSeeking = active
                    touched()
                },
                onPreview = { target -> previewSeek(target) },
                onSeekCancel = { cancelLiveSeek() },
                fullScreen = fullScreen,
                onToggleFullScreen = {
                    fullScreen = !fullScreen
                    touched()
                },
                infoLine = infoLine,
                menuItems = menuItems + VideoMenuItem(
                    if (swipeSeek) "Sideways swipe: seek" else "Sideways swipe: next file",
                    "video-menu-swipe",
                    androidx.compose.material.icons.Icons.Outlined.SwipeLeft,
                ) {
                    vm.setVideoSwipeSeek(!swipeSeek)
                    touched()
                },
                // Fit / Fill is the first item of the More menu (owner request, PR A). It also
                // resets a zoomed picture.
                onToggleFitFill = {
                    vm.setVideoFill(!fillMode)
                    zoom.reset()
                    quickZoomRestore = null
                    rememberZoom()
                    touched()
                },
                onMenuOpenChange = { open ->
                    menuOpen = open
                    touched()
                },
                expanded = controlsExpanded,
                onExpandedChange = { open ->
                    controlsExpanded = open
                    touched()
                },
                proTab = proTab,
                onProTab = { t ->
                    proTab = t
                    touched()
                },
                marks = bookmarks.toList(),
                loop = activeLoop,
                proActions = listOfNotNull(
                    // Precision: Review, the A-B loop and bookmarks (stage 4).
                    if (review == null) {
                        ProAction(ProTab.PRECISION, "Review last ${clampSkipSeconds(skipSeconds)} s", "video-pro-review", androidx.compose.material.icons.Icons.Outlined.Replay, enabled = duration > 0) {
                            startReview()
                            touched()
                        }
                    } else {
                        ProAction(ProTab.PRECISION, "Exit review", "video-pro-review-exit", androidx.compose.material.icons.Icons.Outlined.Replay, selected = true) {
                            exitReview()
                            touched()
                        }
                    },
                    if (review != null) {
                        ProAction(ProTab.PRECISION, "Stay here", "video-pro-review-stay") {
                            stayHere()
                            touched()
                        }
                    } else {
                        null
                    },
                    ProAction(ProTab.PRECISION, aMs?.let { "A at ${formatPlaybackTime(it)}" } ?: "Set A", "video-pro-set-a", enabled = duration > 0) {
                        setA()
                        touched()
                    },
                    ProAction(ProTab.PRECISION, bMs?.let { "B at ${formatPlaybackTime(it)}" } ?: "Set B", "video-pro-set-b", enabled = aMs != null) {
                        setB()
                        touched()
                    },
                    if (abLoop(aMs, bMs) != null) {
                        ProAction(ProTab.PRECISION, if (abActive) "Loop A-B is on" else "Loop A-B", "video-pro-ab-loop", androidx.compose.material.icons.Icons.Outlined.Repeat, selected = abActive) {
                            abActive = !abActive
                            if (abActive) aMs?.let { seekTo(it) }
                            touched()
                        }
                    } else {
                        null
                    },
                    if (aMs != null || bMs != null) {
                        ProAction(ProTab.PRECISION, "Clear A-B", "video-pro-ab-clear") {
                            aMs = null
                            bMs = null
                            abActive = false
                            touched()
                        }
                    } else {
                        null
                    },
                    // Vault videos keep no bookmarks (nothing about them outside the vault).
                    if (memoryKey != null) {
                        ProAction(ProTab.PRECISION, "Bookmark this moment", "video-pro-bookmark", androidx.compose.material.icons.Icons.Outlined.BookmarkAdd) {
                            bookmarkHere()
                            touched()
                        }
                    } else {
                        null
                    },
                    if (memoryKey != null) {
                        ProAction(ProTab.PRECISION, "Bookmarks (${bookmarks.size})", "video-pro-bookmarks", androidx.compose.material.icons.Icons.Outlined.Bookmarks) {
                            bookmarksOpen = true
                            menuOpen = true
                            touched()
                        }
                    } else {
                        null
                    },
                    // Playback memory and a fresh start (stage 5).
                    ProAction(ProTab.PLAYBACK, "Restart from the start", "video-pro-restart", androidx.compose.material.icons.Icons.Outlined.RestartAlt, enabled = duration > 0) {
                        resumedAt = null
                        noteUserSeek(0L)
                        seekTo(0L)
                        touched()
                    },
                    if (memoryKey != null) {
                        ProAction(
                            ProTab.PLAYBACK,
                            if (memoryOn) "Playback memory: on" else "Playback memory: off",
                            "video-pro-memory",
                            androidx.compose.material.icons.Icons.Outlined.History,
                            selected = memoryOn,
                        ) {
                            memoryOn = !memoryOn
                            VideoMemory.setEnabled(context, memoryOn)
                            say(if (memoryOn) "Videos will open where you left them." else "Playback memory is off. Kept places were cleared.")
                            touched()
                        }
                    } else {
                        null
                    },
                    if (memoryKey != null && memoryOn) {
                        ProAction(ProTab.PLAYBACK, "Forget this video", "video-pro-forget") {
                            forgetThis = true
                            VideoMemory.forget(context, memoryKey)
                            say("This video will open at the start next time.")
                            touched()
                        }
                    } else {
                        null
                    },
                    if (memoryKey != null && memoryOn) {
                        ProAction(ProTab.PLAYBACK, "Clear playback history", "video-pro-clear-history") {
                            forgetThis = true
                            VideoMemory.clear(context)
                            say("Playback history cleared. Every video opens at the start.")
                            touched()
                        }
                    } else {
                        null
                    },
                    // Background audio (stage 6): off by default; never for the vault.
                    if (!source.restricted) {
                        ProAction(
                            ProTab.PLAYBACK,
                            if (backgroundAudio) "Background audio: on" else "Background audio: off",
                            "video-pro-background",
                            androidx.compose.material.icons.Icons.Outlined.Headphones,
                            selected = backgroundAudio,
                        ) {
                            vm.setVideoBackgroundAudio(!backgroundAudio)
                            say(
                                if (!backgroundAudio) "The sound keeps playing when you leave DriveLift. Pause or stop it from the notification."
                                else "Leaving DriveLift pauses the video again.",
                            )
                            touched()
                        }
                    } else {
                        null
                    },
                    // Whole-video repeat (the brief's Repeat, apart from Rotate and Turn).
                    ProAction(ProTab.PLAYBACK, "Repeat video", "video-pro-repeat", androidx.compose.material.icons.Icons.Outlined.Repeat, selected = repeatOn) {
                        repeatOn = !repeatOn
                        player.repeatMode = if (repeatOn) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                        touched()
                    },
                    // Editing (stage 7): a clip of a video on this phone; the vault keeps none.
                    if (!source.restricted) {
                        ProAction(ProTab.EDITING, "Save a clip", "video-pro-clip", androidx.compose.material.icons.Icons.Outlined.ContentCut, enabled = duration > 0) {
                            if (canClip) {
                                clipOpen = true
                                menuOpen = true
                            } else {
                                say("Clips can be saved from videos on this phone. Download this one first.")
                            }
                            touched()
                        }
                    } else {
                        null
                    },
                    // The editor (owner request, 20 December 2026): trim, copy and paste on a timeline.
                    if (!source.restricted || vaultMode) {
                        ProAction(ProTab.EDITING, "Edit timeline", "video-pro-edit", androidx.compose.material.icons.Icons.Outlined.Movie, enabled = duration > 0 || driveEdit != null) {
                            openEditor(resume = false)
                        }
                    } else {
                        null
                    },
                    if ((!source.restricted || vaultDrafts) && draftAvailable) {
                        ProAction(ProTab.EDITING, "Resume draft", "video-pro-edit-resume", androidx.compose.material.icons.Icons.Outlined.History, enabled = duration > 0) {
                            openEditor(resume = true)
                        }
                    } else {
                        null
                    },
                    if (!source.restricted) {
                        ProAction(ProTab.EDITING, "Compare with another video", "video-pro-compare", androidx.compose.material.icons.Icons.Outlined.Compare, enabled = duration > 0) {
                            runCatching { pickCompare.launch("video/*") }.onFailure { say("No video picker is available on this phone.") }
                        }
                    } else {
                        null
                    },
                    if (!source.restricted && pictureInPictureSupported(context)) {
                        ProAction(ProTab.DISPLAY, "Picture-in-picture", "video-pro-pip", androidx.compose.material.icons.Icons.Outlined.PictureInPictureAlt) {
                            enterPictureInPicture()
                        }
                    } else {
                        null
                    },
                    if (zoom.scale > ZOOMED_THRESHOLD) {
                        ProAction(ProTab.DISPLAY, "Reset zoom", "video-pro-reset-zoom", androidx.compose.material.icons.Icons.Outlined.ZoomOutMap) {
                            zoom.reset()
                            quickZoomRestore = null
                            rememberZoom()
                            touched()
                        }
                    } else {
                        null
                    },
                    ProAction(
                        ProTab.UTILITIES,
                        if (swipeSeek) "Sideways swipe: seek" else "Sideways swipe: next file",
                        "video-pro-swipe",
                        androidx.compose.material.icons.Icons.Outlined.SwipeLeft,
                    ) {
                        vm.setVideoSwipeSeek(!swipeSeek)
                        touched()
                    },
                    // The two locks (stage 5).
                    ProAction(ProTab.UTILITIES, "Touch lock", "video-pro-touch-lock", androidx.compose.material.icons.Icons.Outlined.TouchApp) {
                        lockTouch()
                    },
                    ProAction(ProTab.UTILITIES, "Privacy lock", "video-pro-privacy-lock", androidx.compose.material.icons.Icons.Outlined.Lock) {
                        lockPrivacy()
                    },
                ),
                // Isolated above the tap-to-hide layer; clear of the navigation bar while shown.
                modifier = (
                    if (floating) {
                        Modifier.align(Alignment.TopStart).offset { IntOffset(floatAt.x.roundToInt(), floatAt.y.roundToInt()) }
                    } else {
                        Modifier.align(Alignment.BottomCenter)
                    }
                    ).onSizeChanged { stripSize = it },
                pins = pins,
                onPinsChange = { vm.setVideoPins(it) },
                floating = floating,
                onFloatingChange = { on ->
                    vm.setVideoFloating(on)
                    controlsExpanded = false
                    touched()
                },
                onGripDrag = { delta ->
                    floatDrag = clampFloat((floatDrag ?: floatAt) + delta)
                    touched()
                },
                onGripRelease = {
                    floatDrag?.let { at ->
                        val settled = settleFloat(floatSpotFrom(at.x, at.y, freeW, freeH))
                        floatSpot = settled
                        vm.setVideoFloatSpot(landscape, settled)
                    }
                    floatDrag = null
                    touched()
                },
                onResetLayout = {
                    vm.setVideoPins(DEFAULT_PINS)
                    vm.setVideoFloating(false)
                    vm.setVideoFloatSpot(false, DEFAULT_FLOAT_SPOT)
                    vm.setVideoFloatSpot(true, DEFAULT_FLOAT_SPOT)
                    floatSpot = DEFAULT_FLOAT_SPOT
                    say("Shortcuts and the panel are back as they first were.")
                    touched()
                },
            )
        }
        if (comparing) {
            androidx.activity.compose.BackHandler { exitCompare() }
            VideoCompareView(
                landscape = landscape,
                swapped = compareSwapped,
                aAspect = shownAspect,
                bAspect = compareAspect,
                aQuarterTurns = quarterTurns,
                onATexture = { view -> player.setVideoTextureView(view) },
                onBTexture = { view -> companion?.setVideoTextureView(view) },
                bStill = compareStill,
                bNote = if (compareStillMode) "This phone could not play both at once, so B shows the still frame at the same time." else null,
                playing = wantPlay && !ended,
                offsetMs = compareOffset,
                soundOnB = compareSoundB,
                seekBar = {
                    VideoSeekBar(
                        position = position,
                        duration = duration,
                        bufferedShare = null,
                        onScrubbingChange = { active ->
                            if (active) beginLiveSeek(pendingSeekTarget ?: position)
                            else if (liveSeek.active) {
                                val restored = cancelLiveSeek()
                                if (restored != null) syncCompanion(restored, exact = true)
                                else companion?.setSeekParameters(SeekParameters.EXACT)
                            }
                            isSeeking = active
                        },
                        onPreview = { t ->
                            if (previewSeek(t)) syncCompanion(t, exact = false)
                        },
                        onSeekCancel = {
                            val restored = cancelLiveSeek()
                            if (restored != null) syncCompanion(restored, exact = true)
                            else companion?.setSeekParameters(SeekParameters.EXACT)
                        },
                        onSeek = { t ->
                            commitLiveSeek(t)
                            syncCompanion(t, exact = true)
                        },
                    )
                },
                onPlayPause = {
                    if (player.playWhenReady) {
                        player.pause()
                        companion?.pause()
                        refreshStill(companionTarget(player.currentPosition, compareOffset, 0L))
                    } else {
                        if (player.playbackState == Player.STATE_ENDED) seekTo(0L)
                        syncCompanion(nowMs())
                        player.play()
                        companion?.play()
                    }
                },
                onStep = { forward ->
                    stepFrame(forward)
                    companion?.pause()
                    syncCompanion(nowMs())
                },
                onNudge = { delta ->
                    compareOffset = nudgedOffset(compareOffset, delta)
                    syncCompanion(nowMs())
                },
                onSound = {
                    compareSoundB = !compareSoundB
                    player.volume = if (compareSoundB) 0f else 1f
                    companion?.volume = if (compareSoundB) 1f else 0f
                },
                onSwap = { compareSwapped = !compareSwapped },
                onExit = { exitCompare() },
                modifier = Modifier.zIndex(4.5f),
            )
        }
        editing?.let { session ->
            VideoEditorHost(
                player = player,
                initial = session,
                initialNavState = editorNavState,
                onSessionSnapshot = { nextSession, nextNav ->
                    editorNavState = nextNav
                    vm.updateActiveEditor(source.key, nextSession, nextNav)
                },
                sourceBytes = downloadedFile?.length() ?: sourceBytes(),
                landscape = landscape,
                exporter = clipper,
                drafts = if (vaultMode && !vaultDrafts) null else drafts,
                say = { say(it) },
                onExit = { exitEditor() },
                modifier = Modifier.zIndex(4.6f),
                vaultMode = vaultMode,
                dataSourceFactory = if (vaultMode) source.dataSourceFactory else null,
                openMediaDataSource = if (vaultMode) source.openMediaDataSource else null,
                exportTempRoot = if (vaultMode) java.io.File(context.noBackupFilesDir, VAULT_EDIT_TEMP_DIR) else null,
                publishExport = if (vaultMode) saveEditedVideo else null,
                onCompare = if (!source.restricted) {
                    {
                        exitEditor()
                        runCatching { pickCompare.launch("video/*") }.onFailure { say("No video picker is available on this phone.") }
                    }
                } else {
                    null
                },
                driveSourceFolder = driveEdit?.sourceFolder,
                vm = vm,
                onMoveExportedToDrive = if (!vaultMode) {
                    { uri, name, sizeBytes, dest ->
                        val row = driveExportTransferRow(uri, name, sizeBytes, dest)
                        vm.startFileTransfer(listOf(row), unreachable = 0)
                        exitEditor()
                        driveEdit?.onCloseViewer()
                    }
                } else {
                    null
                },
            )
        }
        if (askMobileDownload && driveEdit != null) {
            DriveEditMobileDataDialog(
                fileName = driveEdit.file.name,
                fileSizeBytes = driveEdit.file.size,
                onConfirm = { startDriveEditDownload(driveEdit, resume = pendingDriveResume) },
                onCancel = { askMobileDownload = false },
            )
        }
        if (downloadActive && driveEdit != null) {
            DriveEditDownloadDialog(
                fileName = driveEdit.file.name,
                downloadedBytes = downloadBytes,
                totalBytes = downloadTotal,
                error = downloadError,
                onRetry = { requestDriveEdit(driveEdit, resume = pendingDriveResume) },
                onCancel = {
                    ++downloadAttemptId
                    downloadJob?.cancel()
                    downloadActive = false
                    downloadError = null
                },
            )
        }
        if (touchLocked && !privacyLocked) {
            TouchLockLayer(
                hintShown = unlockHint,
                onTouched = {
                    unlockHint = true
                    unlockHintAt = android.os.SystemClock.elapsedRealtime()
                },
                onUnlock = {
                    touchLocked = false
                    touched()
                },
                modifier = Modifier.zIndex(4f),
            )
        }
        if (privacyLocked) {
            PrivacyLockCover(problem = privacyProblem, onUnlock = { unlockPrivacy() }, modifier = Modifier.zIndex(5f))
        }
    }
}


/** The next quarter turn after [turns]: 0 to 1 to 2 to 3 and back to 0. Each tap adds 90 degrees clockwise. */
internal fun nextQuarterTurn(turns: Int): Int = (turns.mod(4) + 1) % 4

/** The turn in degrees: 0, 90, 180 or 270. */
internal fun quarterTurnDegrees(turns: Int): Int = turns.mod(4) * 90

/** True after a quarter or three quarter turn, when the picture's width and height swap on screen. */
internal fun isSideways(turns: Int): Boolean = turns.mod(4) % 2 == 1

/** The video's aspect (width over height) as it appears on screen after [turns]. */
internal fun turnedAspect(aspect: Float, turns: Int): Float = if (isSideways(turns)) 1f / aspect else aspect

/** The size of the unturned picture whose turned shape fills [visible]: the sides swap after a quarter turn. */
internal fun unturnedSize(visible: androidx.compose.ui.geometry.Size, turns: Int): androidx.compose.ui.geometry.Size =
    if (isSideways(turns)) androidx.compose.ui.geometry.Size(visible.height, visible.width) else visible

/** Spoken label for the Turn control: the action and the turn it is at now. */
internal fun turnDescription(turns: Int): String =
    "Turn the video clockwise, now ${quarterTurnDegrees(turns)} degrees"

/** The size the video occupies when fitted inside [viewport] with its own shape. */
internal fun fittedVideoSize(viewport: IntSize, aspect: Float): androidx.compose.ui.geometry.Size {
    if (viewport.width <= 0 || viewport.height <= 0 || aspect <= 0f) return androidx.compose.ui.geometry.Size.Zero
    val viewportAspect = viewport.width.toFloat() / viewport.height
    return if (viewportAspect > aspect) {
        androidx.compose.ui.geometry.Size(viewport.height * aspect, viewport.height.toFloat())
    } else {
        androidx.compose.ui.geometry.Size(viewport.width.toFloat(), viewport.width / aspect)
    }
}

/** The size the video occupies when scaled to fill [viewport] edge-to-edge while preserving aspect. */
internal fun filledVideoSize(viewport: IntSize, aspect: Float): androidx.compose.ui.geometry.Size {
    if (viewport.width <= 0 || viewport.height <= 0 || aspect <= 0f) return androidx.compose.ui.geometry.Size.Zero
    val viewportAspect = viewport.width.toFloat() / viewport.height
    return if (viewportAspect > aspect) {
        androidx.compose.ui.geometry.Size(viewport.width.toFloat(), viewport.width / aspect)
    } else {
        androidx.compose.ui.geometry.Size(viewport.height * aspect, viewport.height.toFloat())
    }
}

/**
 * Pinch and drag for the video picture. Panning is limited by the zoomed picture itself, so its
 * edges stop at the screen edges and it can never be dragged out of view; along an axis where the
 * zoomed picture is still smaller than the screen it stays centred.
 */
internal fun ImageTransformState.applyVideoGesture(
    pan: Offset,
    zoom: Float,
    picture: androidx.compose.ui.geometry.Size,
    viewport: IntSize,
) {
    val nextScale = (scale * zoom).coerceIn(1f, MAX_VIDEO_ZOOM)
    val maxX = ((picture.width * nextScale - viewport.width) / 2f).coerceAtLeast(0f)
    val maxY = ((picture.height * nextScale - viewport.height) / 2f).coerceAtLeast(0f)
    scale = nextScale
    offset = if (nextScale <= 1.01f) {
        Offset.Zero
    } else {
        Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
    }
}

/** What a one-finger drag on the unzoomed picture became, once it moved past the touch slop. */
private enum class SwipeMode { SEEK, BRIGHTNESS, VOLUME, PAGER, CANCELLED }

/** How far past a loop's end the position poll may find playback before it jumps back itself. */
private const val LOOP_BACKSTOP_MS = 300L

/**
 * The frame at [atMs] of the file at [uri], decoded from the file itself at its own resolution
 * (the closest frame, with the file's rotation), off the main thread. Null when Android cannot.
 */
internal suspend fun decodeSourceFrame(
    context: android.content.Context,
    uri: android.net.Uri,
    atMs: Long,
    openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
): android.graphics.Bitmap? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val dataSource = openMediaDataSource?.invoke()
            try {
                android.media.MediaMetadataRetriever().use { r ->
                    if (dataSource != null) r.setDataSource(dataSource) else r.setDataSource(context, uri)
                    r.getFrameAtTime(atMs * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST)
                }
            } finally {
                dataSource?.close()
            }
        }.getOrNull()
    }

internal const val VAULT_EDIT_TEMP_DIR = "vault-edit-temp"

private const val MAX_VIDEO_ZOOM = 4f
private const val DEFAULT_ASPECT = 16f / 9f

/** Review plays at half speed (player brief stage 4). */
private const val REVIEW_SPEED = 0.5f

/**
 * The second player for compare (stage 8), for a video picked from this phone. Muted until Sound
 * moves to it; released when compare ends. The one other place a player is made, beside
 * [VideoPlayer]'s own, so compare never brings in another kind of player.
 */
@OptIn(UnstableApi::class)
internal fun companionPlayer(context: android.content.Context, uri: android.net.Uri): ExoPlayer =
    ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(context)))
        .build()
        .apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            playWhenReady = false
        }
private const val ZOOMED_THRESHOLD = 1.05f
private const val SEEK_SETTLE_TOLERANCE_MS = 1_500L
private const val SEEK_SETTLE_TIMEOUT_MS = 1_000L

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
