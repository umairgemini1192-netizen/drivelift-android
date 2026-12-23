package com.drivelift.app.ui

import android.view.TextureView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.drivelift.app.feature.editor.ClipCrop
import com.drivelift.app.feature.editor.EditorDetents
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.BookmarkRemove
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LayersClear
import androidx.compose.material.icons.outlined.LinearScale
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Opacity
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PersonSearch
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SlowMotionVideo
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material.icons.outlined.FastRewind
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import com.drivelift.app.feature.editor.TimelineRulerModel
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.drivelift.app.feature.editor.ClipColor
import com.drivelift.app.feature.editor.ClipTransform
import com.drivelift.app.feature.editor.EditorBarCategory
import com.drivelift.app.feature.editor.EditorClip
import com.drivelift.app.feature.editor.EditorDraftStore
import com.drivelift.app.feature.editor.EditorDraftSummary
import com.drivelift.app.feature.editor.EditorExportSpec
import com.drivelift.app.feature.editor.ExportOptions
import com.drivelift.app.feature.editor.ExportResolution
import com.drivelift.app.feature.editor.EditorHandle
import com.drivelift.app.feature.editor.EditorLookRender
import com.drivelift.app.feature.editor.EditorLooks
import com.drivelift.app.feature.editor.EditorSession
import com.drivelift.app.feature.editor.EditorTime
import com.drivelift.app.feature.editor.EditorTitle
import com.drivelift.app.feature.editor.EditorTool
import com.drivelift.app.feature.editor.EditorUiNavState
import com.drivelift.app.feature.editor.KeyframeEase
import com.drivelift.app.feature.editor.KeyframeProperty
import com.drivelift.app.feature.editor.TrackKind
import com.drivelift.app.feature.editor.TrimMode
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * The video editor's screen (owner request, 20 December 2026: "an intuitive trimmer for precise,
 * second-by-second cuts and the ability to copy and paste clips directly on the timeline, like in
 * CapCut", and "there should be a clip exporter as well").
 *
 * It opens only from Pro > Editing > Edit timeline, over the player, and plays through the
 * player's own media player (the shared one; see DriveVideo.kt). Picture on top, then the
 * transport, the timeline with its fixed I playhead, the range line and the actions. Everything
 * the gestures do is also a button, so nothing needs a precise drag.
 */
internal sealed interface EditorAction {
    data object Back : EditorAction
    data object Undo : EditorAction
    data object Redo : EditorAction
    data object Export : EditorAction
    data object PlayPause : EditorAction
    data class Frame(val forward: Boolean) : EditorAction
    data class Seek(val us: Long) : EditorAction
    data object BeginScrub : EditorAction
    data class EndScrub(val us: Long) : EditorAction
    /** A scrub by a distance, applied to the playhead as it is when it arrives. */
    data class SeekBy(val deltaUs: Long) : EditorAction
    /** A tap on the timeline; [trackId] is the row tapped (null for the main strip). */
    data class SelectAt(val us: Long, val trackId: String? = null) : EditorAction
    /** A long press: adds the clip (and its group) to the selection, or takes it out. */
    data class SelectAdd(val us: Long, val trackId: String? = null) : EditorAction
    data class Tool(val tool: EditorTool) : EditorAction
    data class Handle(val handle: EditorHandle) : EditorAction
    data class Step(val seconds: Int = 0, val frames: Int = 0) : EditorAction
    data class MarkHere(val handle: EditorHandle) : EditorAction
    data object StartHere : EditorAction
    data object EndHere : EditorAction
    data object ClearRange : EditorAction
    /** A handle dragged: sequence time for the mark, source time for a trim; [snapUs] is the snap reach. */
    data class DragHandle(val handle: EditorHandle, val us: Long, val snapUs: Long = 0L) : EditorAction
    /** Direct clip edge drag on the main timeline without entering a separate Trim mode. */
    data class DragClipTrim(val clipId: String, val handle: EditorHandle, val sourceUs: Long) : EditorAction
    /** Handle drag routed through Trim, Roll, Slip, or Slide based on the active trim mode. */
    data class DragFineEdit(val clipId: String, val handle: EditorHandle, val deltaTimelineUs: Long) : EditorAction
    data object ReleaseHandle : EditorAction
    data object Compare : EditorAction
    data object TypeTime : EditorAction
    data object Copy : EditorAction
    data object PasteInsert : EditorAction
    data object PasteOverwrite : EditorAction
    data object Cut : EditorAction
    data object Split : EditorAction
    data object Duplicate : EditorAction
    data object Delete : EditorAction
    data class Mode(val mode: com.drivelift.app.feature.editor.TrimMode) : EditorAction
    data object Lift : EditorAction
    data object Group : EditorAction
    data object Ungroup : EditorAction
    data object AddMarker : EditorAction
    data object RemoveMarker : EditorAction
    data class JumpMarker(val forward: Boolean) : EditorAction
    data object ToggleLock : EditorAction
    data object ToggleSnap : EditorAction
    data class Nudge(val kind: com.drivelift.app.feature.editor.PictureNudge, val steps: Int) : EditorAction
    data object AddKeyframe : EditorAction
    data object RemoveKeyframe : EditorAction
    data class TogglePropertyKeyframe(val property: KeyframeProperty) : EditorAction
    data class JumpKeyframe(val property: KeyframeProperty?, val forward: Boolean) : EditorAction
    data class SelectKeyframe(val clipId: String, val property: KeyframeProperty, val sourceUs: Long) : EditorAction
    data class DeleteSelectedKeyframe(val property: KeyframeProperty?) : EditorAction
    data class SetKeyframeEase(val property: KeyframeProperty, val ease: KeyframeEase) : EditorAction
    data class PreviewPropertyValue(val property: KeyframeProperty, val value: Float, val valueY: Float = 0f) : EditorAction
    data class PreviewMoveKeyframe(val clipId: String, val property: KeyframeProperty, val fromSourceUs: Long, val toSourceUs: Long) : EditorAction
    data object ResetPicture : EditorAction
    data object ResetPictureKeepKeyframes : EditorAction
    data object AddLayer : EditorAction
    data object RemoveLayer : EditorAction
    data object PastePicture : EditorAction
    data class SetSpeed(val hundredths: Int) : EditorAction
    data class NudgeSpeed(val deltaHundredths: Int) : EditorAction
    data class SetRamp(val ramp: com.drivelift.app.feature.editor.SpeedRamp) : EditorAction
    data object SmoothSlowMotion : EditorAction
    data class NudgeColor(val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f) : EditorAction
    data class SetColor(val color: ClipColor) : EditorAction
    data object ResetColor : EditorAction
    data object ApplyColorToAll : EditorAction
    data object ApplySpeedToAll : EditorAction
    data class SetCrop(val crop: ClipCrop) : EditorAction
    data object OpenCrop : EditorAction
    data class SetTransform(val transform: ClipTransform) : EditorAction
    data class PreviewSpeed(val hundredths: Int) : EditorAction
    data class PreviewColor(val color: ClipColor) : EditorAction
    data class PreviewTransform(val transform: ClipTransform) : EditorAction
    data class PreviewDissolve(val durationUs: Long) : EditorAction
    data class CommitPreview(val label: String) : EditorAction
    data object CancelPreview : EditorAction
    data object OpenDrafts : EditorAction
    data class OpenTitle(val title: EditorTitle?) : EditorAction
    data class SaveTitle(val id: String?, val text: String, val secondText: String, val y: Float, val size: Float) : EditorAction
    data class RemoveTitle(val id: String) : EditorAction
    data class SelectTitle(val id: String?) : EditorAction
    data class SetDissolve(val durationUs: Long) : EditorAction
    data object RemoveDissolve : EditorAction
}

/** Applies a session action that needs no player; the host handles the rest. */
internal fun EditorSession.on(
    action: EditorAction,
    frameTimes: LongArray? = null,
    frameIndex: Map<String, LongArray> = emptyMap(),
): EditorSession = when (action) {
    is EditorAction.Seek -> seek(action.us)
    EditorAction.BeginScrub -> this
    is EditorAction.EndScrub -> seek(action.us)
    is EditorAction.SeekBy -> seek(project.playheadUs + action.deltaUs)
    is EditorAction.SelectAt -> seek(action.us).selectAt(action.us, trackId = action.trackId)
    is EditorAction.SelectAdd -> selectAt(action.us, add = true, trackId = action.trackId)
    is EditorAction.Tool -> chooseTool(if (tool == action.tool) EditorTool.NONE else action.tool)
    is EditorAction.Handle -> chooseHandle(action.handle)
    is EditorAction.Step -> (if (!hasActiveRange && tool != EditorTool.TRIM) chooseTool(EditorTool.TRIM) else this).step(action.seconds, action.frames, frameTimes, frameIndex)
    is EditorAction.MarkHere -> markAtPlayhead(action.handle)
    EditorAction.StartHere -> setRangeStartHere()
    EditorAction.EndHere -> setRangeEndHere()
    EditorAction.ClearRange -> clearMark()
    is EditorAction.DragHandle -> if (tool == EditorTool.TRIM) dragTrim(action.handle, action.us) else dragMarkEdge(action.handle, action.us, action.snapUs)
    is EditorAction.DragClipTrim -> dragClipTrim(action.clipId, action.handle, action.sourceUs)
    is EditorAction.DragFineEdit -> dragFineEdit(action.clipId, action.handle, action.deltaTimelineUs)
    EditorAction.ReleaseHandle -> releaseTrim()
    EditorAction.Copy -> copyNow()
    EditorAction.PasteInsert -> pasteInsert()
    EditorAction.PasteOverwrite -> pasteOverwrite()
    EditorAction.Cut -> cut()
    EditorAction.Split -> split()
    EditorAction.Duplicate -> duplicate()
    EditorAction.Delete -> delete()
    // Codex P2: picking Trim, Roll, Slip or Slide always leaves the range, so the steps and typed
    // times then change the clip, not the range set with Start here and End here.
    is EditorAction.Mode -> (if (tool != EditorTool.TRIM) chooseTool(EditorTool.TRIM) else this).chooseTrimMode(action.mode)
    EditorAction.Lift -> lift()
    EditorAction.Group -> group()
    EditorAction.Ungroup -> ungroup()
    EditorAction.AddMarker -> addMarker()
    EditorAction.RemoveMarker -> removeMarkerHere()
    is EditorAction.JumpMarker -> jumpMarker(action.forward)
    EditorAction.ToggleLock -> toggleLock()
    EditorAction.ToggleSnap -> toggleSnapping()
    is EditorAction.Nudge -> nudge(action.kind, action.steps)
    EditorAction.AddKeyframe -> addKeyframeHere()
    EditorAction.RemoveKeyframe -> removeKeyframeHere()
    is EditorAction.TogglePropertyKeyframe -> togglePropertyKeyframe(action.property)
    is EditorAction.JumpKeyframe -> jumpKeyframe(action.property, action.forward)
    is EditorAction.SelectKeyframe -> selectKeyframe(action.clipId, action.property, action.sourceUs)
    is EditorAction.DeleteSelectedKeyframe -> deleteSelectedKeyframe(action.property)
    is EditorAction.SetKeyframeEase -> setKeyframeEase(action.property, action.ease)
    is EditorAction.PreviewPropertyValue -> previewPropertyValue(action.property, action.value, action.valueY)
    is EditorAction.PreviewMoveKeyframe -> previewMoveKeyframe(action.clipId, action.property, action.fromSourceUs, action.toSourceUs)
    EditorAction.ResetPicture -> resetPicture()
    EditorAction.ResetPictureKeepKeyframes -> resetPictureKeepKeyframes()
    EditorAction.AddLayer -> addLayer()
    EditorAction.RemoveLayer -> removeEmptyLayer()
    EditorAction.PastePicture -> pastePicture()
    is EditorAction.SetSpeed -> setClipSpeed(action.hundredths)
    is EditorAction.NudgeSpeed -> nudgeClipSpeed(action.deltaHundredths)
    is EditorAction.SetRamp -> setClipRamp(action.ramp)
    EditorAction.SmoothSlowMotion -> setSmoothSlowMotion()
    is EditorAction.NudgeColor -> nudgeColor(action.brightness, action.contrast, action.saturation)
    is EditorAction.SetColor -> setClipColor(action.color)
    EditorAction.ResetColor -> resetColor()
    EditorAction.ApplyColorToAll -> applyColorToAll()
    EditorAction.ApplySpeedToAll -> applySpeedToAll()
    is EditorAction.SetCrop -> setClipCrop(action.crop)
    EditorAction.OpenCrop -> this
    is EditorAction.SetTransform -> setClipTransform(action.transform)
    is EditorAction.PreviewSpeed -> previewSpeed(action.hundredths)
    is EditorAction.PreviewColor -> previewColor(action.color)
    is EditorAction.PreviewTransform -> previewTransform(action.transform)
    is EditorAction.PreviewDissolve -> previewDissolve(action.durationUs)
    is EditorAction.CommitPreview -> commitPreview(action.label)
    EditorAction.CancelPreview -> cancelPreview()
    is EditorAction.SaveTitle -> saveTitle(action.id, action.text, action.secondText, action.y, action.size)
    is EditorAction.RemoveTitle -> removeTitle(action.id)
    is EditorAction.SelectTitle -> selectTitle(action.id)
    is EditorAction.SetDissolve -> setDissolve(action.durationUs)
    EditorAction.RemoveDissolve -> removeDissolve()
    EditorAction.Undo -> undo()
    EditorAction.Redo -> redo()
    else -> this
}

/** Frames along a source, for the timeline's clips: (source time, picture), in time order. */
internal typealias EditorThumbs = Map<String, List<Pair<Long, ImageBitmap>>>

internal data class EditorAiUiState(
    val busyTool: String? = null,
    val progress: Float = 0f,
    val captionLanguage: com.drivelift.app.feature.editor.CaptionLanguage = com.drivelift.app.feature.editor.CaptionLanguage.ENGLISH,
    val englishSupport: com.drivelift.app.feature.editor.CaptionSupport? = null,
    val urduSupport: com.drivelift.app.feature.editor.CaptionSupport? = null,
    val statusMessage: String? = null,
)

internal sealed interface EditorAiAction {
    data class SelectCaptionLanguage(val language: com.drivelift.app.feature.editor.CaptionLanguage) : EditorAiAction
    data object GenerateCaptions : EditorAiAction
    data object AutoReframe : EditorAiAction
    data object CutSilences : EditorAiAction
    data object Cancel : EditorAiAction
}

internal data class EditorPersonUiState(
    val busy: Boolean = false,
    val progress: Float = 0f,
    val statusMessage: String? = null,
)

internal sealed interface EditorPersonAction {
    data object Analyze : EditorPersonAction
    data object Cancel : EditorPersonAction
    data class UpdateSettings(val settings: com.drivelift.app.feature.editor.PersonFilterSettings) : EditorPersonAction
    data object RemoveEmpty : EditorPersonAction
    data object Clear : EditorPersonAction
}

@Composable
internal fun VideoEditorWorkspace(
    session: EditorSession,
    title: String,
    saved: Boolean,
    saveFailed: Boolean = false,
    playing: Boolean,
    landscape: Boolean,
    thumbs: EditorThumbs,
    monitor: @Composable (Modifier) -> Unit,
    onAction: (EditorAction) -> Unit,
    modifier: Modifier = Modifier,
    vaultMode: Boolean = false,
    /** True when this vault video's edits are kept as an encrypted draft inside the vault. */
    vaultDrafts: Boolean = false,
    canCompare: Boolean = !vaultMode,
    navState: EditorUiNavState? = null,
    onNavStateChange: ((EditorUiNavState) -> Unit)? = null,
    draftsList: List<EditorDraftSummary> = emptyList(),
    onOpenDraft: ((String) -> Unit)? = null,
    onDeleteDraft: ((String) -> Unit)? = null,
    aiState: EditorAiUiState = EditorAiUiState(),
    onAiAction: (EditorAiAction) -> Unit = {},
    personState: EditorPersonUiState = EditorPersonUiState(),
    onPersonAction: (EditorPersonAction) -> Unit = {},
    stepSeconds: Int = 5,
    onStepSecondsChange: ((Int) -> Unit)? = null,
) {
    val project = session.project
    var localNav by remember { mutableStateOf(EditorUiNavState()) }
    val activeNav = navState ?: localNav
    val setNav: (EditorUiNavState) -> Unit = { next ->
        localNav = next
        onNavStateChange?.invoke(next)
    }
    var draftsSheetOpen by remember { mutableStateOf(false) }

    val handleAction: (EditorAction) -> Unit = { action ->
        when (action) {
            EditorAction.OpenDrafts -> {
                if (onOpenDraft != null && !vaultMode) draftsSheetOpen = true
                onAction(action)
            }
            is EditorAction.SelectAt -> {
                onAction(action)
                val targetTrack = action.trackId?.let { project.track(it) } ?: project.mainTrack
                val hitClip = targetTrack.clips.any { it.contains(action.us) }
                if (hitClip && activeNav.level == 1) {
                    setNav(activeNav.onClipSelected(true))
                }
            }
            else -> onAction(action)
        }
    }

    Column(
        modifier
            .fillMaxSize()
            .background(GlassPalette.OledBlack)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("video-editor"),
    ) {
        EditorHeader(
            title = title,
            saved = saved,
            saveFailed = saveFailed,
            vaultMode = vaultMode && !vaultDrafts,
            canOpenDrafts = !vaultMode && onOpenDraft != null,
            landscape = landscape,
            onAction = handleAction,
        )
        if (landscape) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.weight(0.45f).fillMaxHeight()) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tokens.Small),
                        contentAlignment = Alignment.Center,
                    ) { monitor(Modifier.fillMaxSize()) }
                    EditorStatusStrip(session, project.playheadUs, project.durationUs, handleAction, stepSeconds, onStepSecondsChange)
                }
                Column(Modifier.weight(0.55f).fillMaxHeight()) {
                    EditorTransportBar(session, playing, handleAction)
                    EditorTimeline(session, thumbs, handleAction, Modifier.fillMaxWidth().weight(1f))
                    if (activeNav.level == 3 && activeNav.category != null && activeNav.subToolId != null) {
                        EditorLevelThreePanel(
                            session = session,
                            category = activeNav.category,
                            subToolId = activeNav.subToolId,
                            onAction = handleAction,
                            onCancel = {
                                handleAction(EditorAction.CancelPreview)
                                setNav(activeNav.back())
                            },
                            onConfirm = { label ->
                                handleAction(EditorAction.CommitPreview(label))
                                setNav(activeNav.back())
                            },
                            aiState = aiState,
                            onAiAction = onAiAction,
                            personState = personState,
                            onPersonAction = onPersonAction,
                        )
                    } else {
                        EditorBottomToolBar(
                            session = session,
                            navState = activeNav,
                            canCompare = canCompare && !vaultMode,
                            onNavChange = setNav,
                            onAction = handleAction,
                        )
                    }
                }
            }
        } else {
            // Preview always stays visible in the top part; nothing covers it.
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tokens.Small),
                contentAlignment = Alignment.Center,
            ) { monitor(Modifier.fillMaxSize()) }
            EditorStatusStrip(session, project.playheadUs, project.durationUs, handleAction, stepSeconds, onStepSecondsChange)
            EditorTransportBar(session, playing, handleAction)
            EditorTimeline(session, thumbs, handleAction, Modifier.fillMaxWidth().height(Tokens.EditorTimelineHeight))
            if (activeNav.level == 3 && activeNav.category != null && activeNav.subToolId != null) {
                EditorLevelThreePanel(
                    session = session,
                    category = activeNav.category,
                    subToolId = activeNav.subToolId,
                    onAction = handleAction,
                    onCancel = {
                        handleAction(EditorAction.CancelPreview)
                        setNav(activeNav.back())
                    },
                    onConfirm = { label ->
                        handleAction(EditorAction.CommitPreview(label))
                        setNav(activeNav.back())
                    },
                    aiState = aiState,
                    onAiAction = onAiAction,
                    personState = personState,
                    onPersonAction = onPersonAction,
                )
            } else {
                EditorBottomToolBar(
                    session = session,
                    navState = activeNav,
                    canCompare = canCompare && !vaultMode,
                    onNavChange = setNav,
                    onAction = handleAction,
                )
            }
        }
    }
    if (draftsSheetOpen && onOpenDraft != null) {
        EditorDraftsSheet(
            drafts = draftsList,
            currentProjectId = project.id,
            onOpen = { id ->
                draftsSheetOpen = false
                onOpenDraft(id)
            },
            onDelete = { id -> onDeleteDraft?.invoke(id) },
            onDismiss = { draftsSheetOpen = false },
        )
    }
}

/** Timecode, active range or live trim readout, and any message under the preview. */
@Composable
private fun EditorStatusStrip(
    session: EditorSession,
    playheadUs: Long,
    durationUs: Long,
    onAction: (EditorAction) -> Unit = {},
    stepSeconds: Int = 5,
    onStepSecondsChange: ((Int) -> Unit)? = null,
) {
    val rangeLine = session.activeRangeLabel() ?: session.activeTrimPreviewLabel()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Small, vertical = Tokens.Hairline),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Hairline),
    ) {
        // Step back and forward by a frame or by the chosen seconds, always in view beside the
        // time (owner request, 23 December 2026 PKT). The seconds are the player's own skip setting.
        Row(
            Modifier.fillMaxWidth().testTag("video-editor-steps"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            EditorStepButton(Icons.Outlined.FastRewind, "Back $stepSeconds seconds", "video-editor-step-back-seconds") {
                onAction(EditorAction.SeekBy(-stepSeconds * EditorTime.SECOND_US))
            }
            EditorStepButton(Icons.Outlined.SkipPrevious, "Back one frame", "video-editor-step-back-frame") {
                onAction(EditorAction.Frame(forward = false))
            }
            Text(
                "${EditorTime.format(playheadUs)} / ${EditorTime.format(durationUs)}",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_DIGITS),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                modifier = Modifier.weight(1f).wrapContentWidth(Alignment.CenterHorizontally).testTag("video-editor-time"),
            )
            EditorStepButton(Icons.Outlined.SkipNext, "Forward one frame", "video-editor-step-forward-frame") {
                onAction(EditorAction.Frame(forward = true))
            }
            EditorStepButton(Icons.Outlined.FastForward, "Forward $stepSeconds seconds", "video-editor-step-forward-seconds") {
                onAction(EditorAction.SeekBy(stepSeconds * EditorTime.SECOND_US))
            }
            if (onStepSecondsChange != null) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    TextButton(
                        onClick = { menu = true },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-step-seconds"),
                    ) { Text("${stepSeconds}s", style = MaterialTheme.typography.labelLarge) }
                    androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        for (choice in EDITOR_STEP_SECONDS) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Step $choice s") },
                                onClick = {
                                    menu = false
                                    onStepSecondsChange(choice)
                                },
                                modifier = Modifier.testTag("video-editor-step-seconds-$choice"),
                            )
                        }
                    }
                }
            }
        }
        rangeLine?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = Tokens.Small).testTag("video-editor-range"),
            )
        }
        session.message?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Tokens.Gutter).testTag("video-editor-message"),
            )
        }
    }
}

/** The step lengths offered beside the editor's time. */
private val EDITOR_STEP_SECONDS = listOf(1, 2, 3, 5, 10, 15, 30, 60)

@Composable
private fun EditorStepButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = Modifier.size(Tokens.TouchTarget).testTag(tag).semantics { contentDescription = label },
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(Tokens.EditorBarIconSize))
    }
}

/** Compact transport and edit bar directly above the timeline (Play, Split, Delete, Undo, Redo). */
@Composable
private fun EditorTransportBar(
    session: EditorSession,
    playing: Boolean,
    onAction: (EditorAction) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.EditorTransportHeight)
            .background(GlassPalette.Well)
            .padding(horizontal = Tokens.Small, vertical = Tokens.Hairline)
            .testTag("video-editor-actions"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        EditorTransportIconButton(
            icon = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
            label = if (playing) "Pause" else "Play",
            tag = "video-editor-play",
            highlighted = playing,
            onClick = { onAction(EditorAction.PlayPause) },
        )
        EditorTransportIconButton(
            icon = Icons.Outlined.CallSplit,
            label = "Split",
            tag = "video-editor-split",
            onClick = { onAction(EditorAction.Split) },
        )
        EditorTransportIconButton(
            icon = Icons.Outlined.Delete,
            label = "Delete",
            tag = "video-editor-delete",
            onClick = { onAction(EditorAction.Delete) },
        )
        EditorTransportIconButton(
            icon = Icons.AutoMirrored.Outlined.Undo,
            label = "Undo",
            tag = "video-editor-undo",
            enabled = session.history.canUndo,
            onClick = { onAction(EditorAction.Undo) },
        )
        EditorTransportIconButton(
            icon = Icons.AutoMirrored.Outlined.Redo,
            label = "Redo",
            tag = "video-editor-redo",
            enabled = session.history.canRedo,
            onClick = { onAction(EditorAction.Redo) },
        )
    }
}

@Composable
private fun EditorTransportIconButton(
    icon: ImageVector,
    label: String,
    tag: String,
    enabled: Boolean = true,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = when {
        !enabled -> MaterialTheme.colorScheme.outline
        highlighted -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = Modifier
            .size(width = Tokens.EditorBarItemMinWidth, height = Tokens.TouchTarget)
            .clip(Tokens.PanelShape)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(Tokens.EditorBarIconSize))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun EditorHeader(
    title: String,
    saved: Boolean,
    saveFailed: Boolean,
    vaultMode: Boolean,
    canOpenDrafts: Boolean,
    landscape: Boolean,
    onAction: (EditorAction) -> Unit,
) {
    val titleBlock: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    vaultMode -> "Vault mode, drafts not saved"
                    saveFailed -> "Draft not saved, trying again"
                    saved -> "Draft saved"
                    else -> "Saving draft"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (!vaultMode && saveFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("video-editor-saved"),
            )
        }
    }
    val draftsButton: @Composable () -> Unit = {
        if (canOpenDrafts) {
            TextButton(
                onClick = { onAction(EditorAction.OpenDrafts) },
                contentPadding = PaddingValues(horizontal = Tokens.Small, vertical = Tokens.Small),
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-drafts"),
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(Tokens.IconSmall))
                Spacer(Modifier.width(Tokens.Tiny))
                Text("Drafts")
            }
        }
    }
    val exportButton: @Composable () -> Unit = {
        FilledTonalButton(
            onClick = { onAction(EditorAction.Export) },
            contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-export"),
        ) { Text("Export") }
    }
    val done: @Composable () -> Unit = {
        TextButton(
            onClick = { onAction(EditorAction.Back) },
            contentPadding = PaddingValues(horizontal = Tokens.Small, vertical = Tokens.Small),
            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-back"),
        ) { Text("Done") }
    }
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = Tokens.Small)) {
        val stackHeader = !landscape && (fontScale >= Tokens.STACK_AT_FONT_SCALE || maxWidth < Tokens.COMPACT_WIDTH_DP.dp)
        if (stackHeader) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                ) {
                    done()
                    titleBlock(Modifier.weight(1f))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small, Alignment.End),
                ) {
                    draftsButton()
                    exportButton()
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                done()
                titleBlock(Modifier.weight(1f))
                draftsButton()
                exportButton()
            }
        }
    }
}

private fun EditorBarCategory.icon(): ImageVector = when (this) {
    EditorBarCategory.ADVANCED -> Icons.Outlined.Tune
    EditorBarCategory.SPEED -> Icons.Outlined.Speed
    EditorBarCategory.COLOR -> Icons.Outlined.Palette
    EditorBarCategory.TEXT -> Icons.Outlined.Title
    EditorBarCategory.TRANSITIONS -> Icons.Outlined.BlurOn
    EditorBarCategory.LAYERS -> Icons.Outlined.Layers
    EditorBarCategory.AI -> Icons.Outlined.AutoAwesome
}

private data class EditorBarItemSpec(
    val label: String,
    val icon: ImageVector,
    val tag: String,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * CapCut-style single horizontally scrolling bar of small icons + short labels.
 * Level 1 lists Advanced, Speed, Color, Text, Transitions, Layers in exact order.
 * Level 2 swaps smoothly (horizontal slide) to that category's sub-tools with a back arrow.
 */
@Composable
private fun EditorBottomToolBar(
    session: EditorSession,
    navState: EditorUiNavState,
    canCompare: Boolean,
    onNavChange: (EditorUiNavState) -> Unit,
    onAction: (EditorAction) -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val transitionKey = if (navState.level == 2) navState.category else null
    AnimatedContent(
        targetState = transitionKey,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else {
                val forward = targetState != null && initialState == null
                val dur = Tokens.Motion.NAVIGATE
                (slideInHorizontally(tween(dur)) { if (forward) it else -it } + fadeIn(tween(dur)))
                    .togetherWith(slideOutHorizontally(tween(dur)) { if (forward) -it else it } + fadeOut(tween(dur)))
            }
        },
        label = "editor_bar_level",
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.EditorBarHeight)
            .background(GlassPalette.Well)
            .testTag("video-editor-bottom-bar"),
    ) { category ->
        val items = remember(category, session, canCompare) {
            if (category == null) {
                EditorBarCategory.entries.map { cat ->
                    EditorBarItemSpec(
                        label = cat.label,
                        icon = cat.icon(),
                        tag = cat.tag,
                        onClick = { onNavChange(navState.enterCategory(cat)) },
                    )
                }
            } else {
                buildLevelTwoItems(category, session, canCompare, onNavChange, onAction)
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Tokens.Tiny, vertical = Tokens.Hairline)
                .testTag(if (category == null) "video-editor-level-1" else "video-editor-level-2-${category.name.lowercase()}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            if (category != null) {
                EditorBarIconItem(
                    label = "Back",
                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                    tag = "video-editor-bar-back",
                    onClick = { onNavChange(navState.back()) },
                )
            }
            for (item in items) {
                EditorBarIconItem(
                    label = item.label,
                    icon = item.icon,
                    tag = item.tag,
                    enabled = item.enabled,
                    selected = item.selected,
                    onClick = item.onClick,
                )
            }
        }
    }
}

@Composable
private fun EditorBarIconItem(
    label: String,
    icon: ImageVector,
    tag: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit,
) {
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.outline
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(
        // The whole 48 dp target is the button: padding sits inside the touch area, not around it.
        modifier = Modifier
            .clip(Tokens.PanelShape)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag)
            .semantics {
                this.selected = selected
                contentDescription = label
            }
            .heightIn(min = Tokens.TouchTarget)
            .widthIn(min = Tokens.TouchTarget)
            .padding(horizontal = Tokens.Snug, vertical = Tokens.Tiny),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Hairline, Alignment.CenterVertically),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(Tokens.EditorBarIconSize))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun buildLevelTwoItems(
    category: EditorBarCategory,
    session: EditorSession,
    canCompare: Boolean,
    onNavChange: (EditorUiNavState) -> Unit,
    onAction: (EditorAction) -> Unit,
): List<EditorBarItemSpec> {
    val active = session.activeClip
    val hasClipboard = session.clipboard != null
    fun openSub(id: String) = onNavChange(EditorUiNavState(level = 3, category = category, subToolId = id))
    return when (category) {
        EditorBarCategory.ADVANCED -> buildList {
            add(EditorBarItemSpec("Trim", Icons.Outlined.ContentCut, "video-editor-mode-trim", selected = session.trimMode == TrimMode.TRIM && !session.hasActiveRange) { onAction(EditorAction.Mode(TrimMode.TRIM)); openSub("trim") })
            add(EditorBarItemSpec("Roll", Icons.Outlined.LinearScale, "video-editor-mode-roll", selected = session.trimMode == TrimMode.ROLL) { onAction(EditorAction.Mode(TrimMode.ROLL)); openSub("trim") })
            add(EditorBarItemSpec("Slip", Icons.Outlined.OpenWith, "video-editor-mode-slip", selected = session.trimMode == TrimMode.SLIP) { onAction(EditorAction.Mode(TrimMode.SLIP)); openSub("trim") })
            add(EditorBarItemSpec("Slide", Icons.Outlined.ZoomIn, "video-editor-mode-slide", selected = session.trimMode == TrimMode.SLIDE) { onAction(EditorAction.Mode(TrimMode.SLIDE)); openSub("trim") })
            add(EditorBarItemSpec("Start", Icons.Outlined.ChevronLeft, "video-editor-start-here", selected = session.hasActiveRange && session.handle == EditorHandle.IN) { onAction(EditorAction.StartHere) })
            add(EditorBarItemSpec("End", Icons.Outlined.ChevronRight, "video-editor-end-here", selected = session.hasActiveRange && session.handle == EditorHandle.OUT) { onAction(EditorAction.EndHere) })
            if (session.hasActiveRange) {
                add(EditorBarItemSpec("Clear", Icons.Outlined.Close, "video-editor-range-clear") { onAction(EditorAction.ClearRange) })
            }
            add(EditorBarItemSpec("Copy", Icons.Outlined.ContentCopy, "video-editor-copy") { onAction(EditorAction.Copy) })
            add(EditorBarItemSpec("Cut", Icons.Outlined.ContentCut, "video-editor-cut") { onAction(EditorAction.Cut) })
            add(EditorBarItemSpec("Paste", Icons.Outlined.ContentPaste, "video-editor-paste-insert", enabled = hasClipboard) { onAction(EditorAction.PasteInsert) })
            add(EditorBarItemSpec("Replace", Icons.Outlined.FileCopy, "video-editor-paste-overwrite", enabled = hasClipboard) { onAction(EditorAction.PasteOverwrite) })
            add(EditorBarItemSpec("Duplicate", Icons.Outlined.Add, "video-editor-duplicate") { onAction(EditorAction.Duplicate) })
            add(EditorBarItemSpec("Lift", Icons.Outlined.Remove, "video-editor-lift") { onAction(EditorAction.Lift) })
            add(EditorBarItemSpec("Group", Icons.Outlined.Layers, "video-editor-group", enabled = session.project.selectedClipIds.size >= 2) { onAction(EditorAction.Group) })
            add(EditorBarItemSpec("Ungroup", Icons.Outlined.LayersClear, "video-editor-ungroup") { onAction(EditorAction.Ungroup) })
            add(EditorBarItemSpec("Marker", Icons.Outlined.BookmarkAdd, "video-editor-marker-add") { onAction(EditorAction.AddMarker) })
            add(EditorBarItemSpec("Del mark", Icons.Outlined.BookmarkRemove, "video-editor-marker-remove") { onAction(EditorAction.RemoveMarker) })
            add(EditorBarItemSpec("Snap", Icons.Outlined.GridOn, "video-editor-snap", selected = session.snapping) { onAction(EditorAction.ToggleSnap) })
            add(EditorBarItemSpec(if (session.project.mainTrack.locked) "Unlock" else "Lock", if (session.project.mainTrack.locked) Icons.Outlined.Lock else Icons.Outlined.LockOpen, "video-editor-lock", selected = session.project.mainTrack.locked) { onAction(EditorAction.ToggleLock) })
            add(EditorBarItemSpec("−1f", Icons.Outlined.ChevronLeft, "video-editor-frame-back") { onAction(EditorAction.Frame(false)) })
            add(EditorBarItemSpec("+1f", Icons.Outlined.ChevronRight, "video-editor-frame-forward") { onAction(EditorAction.Frame(true)) })
            add(EditorBarItemSpec("Time", Icons.Outlined.Schedule, "video-editor-type-time") { onAction(EditorAction.TypeTime) })
            if (canCompare) {
                add(EditorBarItemSpec("Compare", Icons.Outlined.Compare, "video-editor-compare") { onAction(EditorAction.Compare) })
            }
        }
        EditorBarCategory.SPEED -> buildList {
            add(EditorBarItemSpec("Speed", Icons.Outlined.Speed, "video-editor-sub-speed", enabled = active != null) { openSub("speed") })
            add(EditorBarItemSpec("Ramp", Icons.Outlined.LinearScale, "video-editor-sub-ramp", enabled = active != null) { openSub("ramp") })
            add(EditorBarItemSpec("Smooth", Icons.Outlined.SlowMotionVideo, "video-editor-smooth-slowmo", enabled = active != null) { onAction(EditorAction.SmoothSlowMotion) })
            add(EditorBarItemSpec("Apply to all", Icons.Outlined.DoneAll, "video-editor-speed-apply-all", enabled = active != null && session.project.mainTrack.clips.size > 1) { onAction(EditorAction.ApplySpeedToAll) })
        }
        EditorBarCategory.COLOR -> buildList {
            add(EditorBarItemSpec("Brightness", Icons.Outlined.WbSunny, "video-editor-sub-brightness", enabled = active != null) { openSub("brightness") })
            add(EditorBarItemSpec("Contrast", Icons.Outlined.Contrast, "video-editor-sub-contrast", enabled = active != null) { openSub("contrast") })
            add(EditorBarItemSpec("Saturation", Icons.Outlined.ColorLens, "video-editor-sub-saturation", enabled = active != null) { openSub("saturation") })
            add(EditorBarItemSpec("Reset", Icons.Outlined.Refresh, "video-editor-color-reset", enabled = active != null && !active.color.isNone) { onAction(EditorAction.ResetColor) })
            add(EditorBarItemSpec("Apply to all", Icons.Outlined.DoneAll, "video-editor-color-apply-all", enabled = active != null && session.project.mainTrack.clips.size > 1) { onAction(EditorAction.ApplyColorToAll) })
        }
        EditorBarCategory.TEXT -> buildList {
            add(EditorBarItemSpec("Add title", Icons.Outlined.Add, "video-editor-title-add") { onAction(EditorAction.OpenTitle(null)) })
            if (session.selectedTitle != null) {
                add(EditorBarItemSpec("Edit", Icons.Outlined.Edit, "video-editor-title-edit") { onAction(EditorAction.OpenTitle(session.selectedTitle)) })
                add(EditorBarItemSpec("Remove", Icons.Outlined.Delete, "video-editor-title-remove") { onAction(EditorAction.RemoveTitle(session.selectedTitle!!.id)) })
            }
            for (t in session.project.titles) {
                val label = EditorLookRender.titleLines(t).firstOrNull()?.take(10) ?: t.id
                add(EditorBarItemSpec(label, Icons.Outlined.Title, "video-editor-title-${t.id}", selected = t.id == session.selectedTitleId) { onAction(EditorAction.SelectTitle(t.id)) })
            }
        }
        EditorBarCategory.TRANSITIONS -> buildList {
            add(EditorBarItemSpec("Dissolve", Icons.Outlined.BlurOn, "video-editor-sub-dissolve") { openSub("dissolve") })
            add(EditorBarItemSpec("Remove", Icons.Outlined.Close, "video-editor-dissolve-remove", enabled = session.activeDissolveDurationUs() > 0L) { onAction(EditorAction.RemoveDissolve) })
        }
        EditorBarCategory.LAYERS -> buildList {
            add(EditorBarItemSpec("Add layer", Icons.Outlined.Add, "video-editor-layer-add") { onAction(EditorAction.AddLayer) })
            add(EditorBarItemSpec("Scale", Icons.Outlined.ZoomIn, "video-editor-sub-scale", enabled = active != null) { openSub("scale") })
            add(EditorBarItemSpec("Rotate", Icons.Outlined.RotateRight, "video-editor-sub-rotate", enabled = active != null) { openSub("rotate") })
            add(EditorBarItemSpec("Opacity", Icons.Outlined.Opacity, "video-editor-sub-opacity", enabled = active != null) { openSub("opacity") })
            add(EditorBarItemSpec("Move", Icons.Outlined.OpenWith, "video-editor-sub-move", enabled = active != null) { openSub("move") })
            add(EditorBarItemSpec("Crop", Icons.Outlined.Crop, "video-editor-crop-open", enabled = active != null) { onAction(EditorAction.OpenCrop) })
            add(EditorBarItemSpec("Keyframe", Icons.Outlined.BookmarkAdd, "video-editor-keyframe-add", enabled = active != null) { onAction(EditorAction.AddKeyframe) })
            add(EditorBarItemSpec("Del key", Icons.Outlined.BookmarkRemove, "video-editor-keyframe-remove", enabled = active != null) { onAction(EditorAction.RemoveKeyframe) })
            add(EditorBarItemSpec("Paste PiP", Icons.Outlined.ContentPaste, "video-editor-paste-picture", enabled = hasClipboard) { onAction(EditorAction.PastePicture) })
            add(EditorBarItemSpec("Reset", Icons.Outlined.Refresh, "video-editor-picture-reset", enabled = active != null) { onAction(EditorAction.ResetPicture) })
            add(EditorBarItemSpec("Del empty", Icons.Outlined.LayersClear, "video-editor-layer-remove") { onAction(EditorAction.RemoveLayer) })
            val overlayTracks = session.project.tracks.filter { it.kind == TrackKind.OVERLAY }
            for (track in session.project.tracks.reversed()) {
                val trackLabel = if (track.kind == TrackKind.MAIN) {
                    "Main video"
                } else {
                    "Layer ${overlayTracks.indexOfFirst { it.id == track.id } + 1}"
                }
                val isSelected = session.selectedClip?.let { session.project.trackOf(it.id)?.id == track.id } == true
                add(
                    EditorBarItemSpec(trackLabel, Icons.Outlined.Layers, "video-editor-pick-${track.id}", selected = isSelected) {
                        onAction(EditorAction.SelectAt(session.project.playheadUs, trackId = track.id))
                    },
                )
            }
        }
        EditorBarCategory.AI -> listOf(
            EditorBarItemSpec("AI tools", Icons.Outlined.AutoAwesome, "video-editor-sub-ai") { openSub("ai") },
            EditorBarItemSpec("Person only", Icons.Outlined.PersonSearch, "video-editor-sub-person") { openSub("person") },
        )
    }
}

/**
 * Quarter-screen Level 3 panel for one sub-tool with live slider preview, X cancel, and Tick save.
 * Docked beneath the timeline so the top preview stays completely visible.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorLevelThreePanel(
    session: EditorSession,
    category: EditorBarCategory,
    subToolId: String,
    onAction: (EditorAction) -> Unit,
    onCancel: () -> Unit,
    onConfirm: (String) -> Unit,
    aiState: EditorAiUiState = EditorAiUiState(),
    onAiAction: (EditorAiAction) -> Unit = {},
    personState: EditorPersonUiState = EditorPersonUiState(),
    onPersonAction: (EditorPersonAction) -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val active = session.activeClip
    val transform = active?.let { com.drivelift.app.feature.editor.EditorLayers.transformAt(it, session.project.playheadUs) }
        ?: ClipTransform.NONE
    val color = active?.color ?: ClipColor.NONE
    fun pct(v: Float): String {
        val p = (v * 100f).roundToInt()
        return if (p > 0) "+$p%" else "$p%"
    }
    val title = when (subToolId) {
        "ai" -> "AI tools"
        "person" -> "Person only"
        "speed" -> "Speed"
        "ramp" -> "Speed ramp"
        "brightness" -> "Brightness"
        "contrast" -> "Contrast"
        "saturation" -> "Saturation"
        "scale" -> "Scale"
        "rotate" -> "Rotate"
        "opacity" -> "Opacity"
        "move" -> "Move"
        "dissolve" -> "Dissolve"
        "trim" -> session.trimMode.name.lowercase().replaceFirstChar { it.uppercaseChar() }
        else -> category.label
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = Tokens.EditorPanelMaxHeight)
            .background(GlassPalette.Well)
            .padding(horizontal = Tokens.Edge, vertical = Tokens.Small)
            .verticalScroll(rememberScrollState())
            .testTag("video-editor-level-3"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.IconButton(
                onClick = onCancel,
                modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-panel-cancel"),
            ) {
                Icon(Icons.Outlined.Close, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.material3.IconButton(
                onClick = { onConfirm(title) },
                modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-panel-apply"),
            ) {
                Icon(Icons.Outlined.Check, contentDescription = "Apply", tint = MaterialTheme.colorScheme.primary)
            }
        }
        when (subToolId) {
            "ai" -> EditorAiToolsPanel(session, aiState, onAiAction)
            "person" -> EditorPersonOnlyPanel(session, personState, onPersonAction)
            "speed" -> {
                val cur = active?.speedHundredths ?: 100
                EditorSliderRow(
                    label = "Speed",
                    valueText = EditorLooks.label(cur),
                    value = cur.toFloat(),
                    range = EditorLooks.MIN_SPEED.toFloat()..EditorLooks.MAX_SPEED.toFloat(),
                    tag = "video-editor-speed-slider",
                    enabled = active != null,
                    onValueChange = { v ->
                        val (snapped, entered) = EditorDetents.speed(v.roundToInt().coerceIn(5, 200), cur)
                        if (entered) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onAction(EditorAction.PreviewSpeed(snapped))
                    },
                    onValueChangeFinished = {},
                )
                FlowRow(Modifier.fillMaxWidth().testTag("video-editor-speed"), horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    for (preset in listOf(25, 50, 100, 150, 200)) {
                        EditorChip(EditorLooks.label(preset), "video-editor-speed-$preset", selected = cur == preset) {
                            onAction(EditorAction.PreviewSpeed(preset))
                        }
                    }
                }
            }
            "ramp" -> {
                val ramp = active?.ramp ?: com.drivelift.app.feature.editor.SpeedRamp.NONE
                FlowRow(Modifier.fillMaxWidth().testTag("video-editor-ramp"), horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    for (r in com.drivelift.app.feature.editor.SpeedRamp.entries) {
                        EditorChip(r.label, "video-editor-ramp-${r.name.lowercase()}", selected = ramp == r) {
                            onAction(EditorAction.SetRamp(r))
                        }
                    }
                }
            }
            "brightness" -> EditorSliderRow(
                label = "Brightness",
                valueText = pct(color.brightness),
                value = color.brightness,
                range = -1f..1f,
                tag = "video-editor-color-brightness-slider",
                enabled = active != null,
                onValueChange = { v ->
                    val (snapped, entered) = EditorDetents.color((v * 20f).roundToInt() / 20f, color.brightness)
                    if (entered) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onAction(EditorAction.PreviewColor(color.copy(brightness = snapped)))
                },
                onValueChangeFinished = {},
            )
            "contrast" -> EditorSliderRow(
                label = "Contrast",
                valueText = pct(color.contrast),
                value = color.contrast,
                range = -1f..1f,
                tag = "video-editor-color-contrast-slider",
                enabled = active != null,
                onValueChange = { v ->
                    val (snapped, entered) = EditorDetents.color((v * 20f).roundToInt() / 20f, color.contrast)
                    if (entered) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onAction(EditorAction.PreviewColor(color.copy(contrast = snapped)))
                },
                onValueChangeFinished = {},
            )
            "saturation" -> EditorSliderRow(
                label = "Saturation",
                valueText = pct(color.saturation),
                value = color.saturation,
                range = -1f..1f,
                tag = "video-editor-color-saturation-slider",
                enabled = active != null,
                onValueChange = { v ->
                    val (snapped, entered) = EditorDetents.color((v * 20f).roundToInt() / 20f, color.saturation)
                    if (entered) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onAction(EditorAction.PreviewColor(color.copy(saturation = snapped)))
                },
                onValueChangeFinished = {},
            )
            "scale" -> {
                EditorPropertyKeyframeBar(session, KeyframeProperty.SCALE, onAction)
                val isMain = active?.let { session.project.trackOf(it.id)?.kind == TrackKind.MAIN } ?: true
                val srcAspect = active?.let { session.project.aspectOf(it.id) } ?: 1f
                val outAspect = session.project.outputAspect(srcAspect)
                val minScale = if (isMain && active != null) {
                    com.drivelift.app.feature.editor.EditorLayers.coverFrame(transform.copy(scale = 1f), active.crop, outAspect, srcAspect).scale
                } else {
                    ClipTransform.MIN_SCALE
                }
                val sRange = minScale.coerceAtMost(ClipTransform.MAX_SCALE - 0.1f)..ClipTransform.MAX_SCALE
                EditorSliderRow(
                    label = "Scale",
                    valueText = "${(transform.scale * 100f).roundToInt()}%",
                    value = transform.scale.coerceIn(sRange.start, sRange.endInclusive),
                    range = sRange,
                    tag = "video-editor-picture-scale-slider",
                    enabled = active != null,
                    onValueChange = { v -> onAction(EditorAction.PreviewPropertyValue(KeyframeProperty.SCALE, (v * 100f).roundToInt() / 100f)) },
                    onValueChangeFinished = {},
                )
            }
            "rotate" -> {
                EditorPropertyKeyframeBar(session, KeyframeProperty.ROTATION, onAction)
                EditorRotationWheel(
                    degrees = transform.rotationDeg,
                    minDeg = -180f,
                    maxDeg = 360f,
                    enabled = active != null,
                    onDegreesChange = { deg ->
                        onAction(EditorAction.PreviewPropertyValue(KeyframeProperty.ROTATION, deg))
                    },
                )
                EditorButton("Turn 90°", "video-editor-picture-turn-90", enabled = active != null) {
                    onAction(EditorAction.PreviewPropertyValue(KeyframeProperty.ROTATION, EditorDetents.roundTenth(transform.rotationDeg + 90f)))
                }
            }
            "opacity" -> {
                EditorPropertyKeyframeBar(session, KeyframeProperty.OPACITY, onAction)
                EditorSliderRow(
                    label = "Opacity",
                    valueText = "${(transform.opacity * 100f).roundToInt()}%",
                    value = transform.opacity.coerceIn(0f, 1f),
                    range = 0f..1f,
                    tag = "video-editor-picture-opacity-slider",
                    enabled = active != null,
                    onValueChange = { v -> onAction(EditorAction.PreviewPropertyValue(KeyframeProperty.OPACITY, (v * 20f).roundToInt() / 20f)) },
                    onValueChangeFinished = {},
                )
            }
            "move" -> {
                EditorPropertyKeyframeBar(session, KeyframeProperty.POSITION, onAction)
                val isMain = active?.let { session.project.trackOf(it.id)?.kind == TrackKind.MAIN } ?: true
                val srcAspect = active?.let { session.project.aspectOf(it.id) } ?: 1f
                val outAspect = session.project.outputAspect(srcAspect)
                val bounds = com.drivelift.app.feature.editor.EditorLayers.moveBounds(
                    t = transform,
                    crop = active?.crop ?: ClipCrop.NONE,
                    aspect = outAspect,
                    isMain = isMain,
                    sourceAspect = srcAspect,
                )
                val xRange = if (bounds.maxX - bounds.minX > 0.001f) bounds.minX..bounds.maxX else -ClipTransform.MAX_MOVE..ClipTransform.MAX_MOVE
                val yRange = if (bounds.maxY - bounds.minY > 0.001f) bounds.minY..bounds.maxY else -ClipTransform.MAX_MOVE..ClipTransform.MAX_MOVE
                EditorSliderRow(
                    label = "Move X",
                    valueText = "${(transform.x * 100f).roundToInt()}%",
                    value = transform.x.coerceIn(xRange.start, xRange.endInclusive),
                    range = xRange,
                    tag = "video-editor-picture-x-slider",
                    enabled = active != null,
                    onValueChange = { v -> onAction(EditorAction.PreviewPropertyValue(KeyframeProperty.POSITION, (v * 100f).roundToInt() / 100f, transform.y)) },
                    onValueChangeFinished = {},
                )
                EditorSliderRow(
                    label = "Move Y",
                    valueText = "${(transform.y * 100f).roundToInt()}%",
                    value = transform.y.coerceIn(yRange.start, yRange.endInclusive),
                    range = yRange,
                    tag = "video-editor-picture-y-slider",
                    enabled = active != null,
                    onValueChange = { v -> onAction(EditorAction.PreviewPropertyValue(KeyframeProperty.POSITION, transform.x, (v * 100f).roundToInt() / 100f)) },
                    onValueChangeFinished = {},
                )
            }
            "dissolve" -> {
                val maxUs = session.maxDissolveDurationUs()
                val curUs = session.activeDissolveDurationUs()
                val maxSec = (maxUs / 1_000_000f).coerceAtLeast(0f)
                val canDissolve = maxSec >= 0.2f
                val curSec = (curUs / 1_000_000f).coerceIn(0f, maxSec.coerceAtLeast(2f))
                EditorSliderRow(
                    label = "Dissolve length",
                    valueText = if (curUs <= 0L) "Off" else String.format(java.util.Locale.US, "%.1fs", curSec),
                    value = curSec,
                    range = 0f..maxSec.coerceAtLeast(2f),
                    tag = "video-editor-dissolve-slider",
                    enabled = canDissolve,
                    onValueChange = { v ->
                        val snappedUs = if (v < 0.05f) 0L else ((v * 10f).roundToInt().coerceAtLeast(1) * 100_000L).coerceAtMost(maxUs)
                        onAction(EditorAction.PreviewDissolve(snappedUs))
                    },
                    onValueChangeFinished = {},
                )
                if (!canDissolve) {
                    Text(
                        "Split a clip first to add a dissolve.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            "trim" -> {
                Text(
                    session.trimMode.hint(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("video-editor-trim-hint"),
                )
                session.fineTrimSummary()?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    if (session.trimMode == TrimMode.TRIM || session.trimMode == TrimMode.ROLL) {
                        EditorChip("Start", "video-editor-handle-in", selected = session.handle == EditorHandle.IN) { onAction(EditorAction.Handle(EditorHandle.IN)) }
                        EditorChip("End", "video-editor-handle-out", selected = session.handle == EditorHandle.OUT) { onAction(EditorAction.Handle(EditorHandle.OUT)) }
                    }
                    EditorButton("−1s", "video-editor-minus-second") { onAction(EditorAction.Step(seconds = -1)) }
                    EditorButton("+1s", "video-editor-plus-second") { onAction(EditorAction.Step(seconds = 1)) }
                    EditorButton("−1f", "video-editor-minus-frame") { onAction(EditorAction.Step(frames = -1)) }
                    EditorButton("+1f", "video-editor-plus-frame") { onAction(EditorAction.Step(frames = 1)) }
                }
            }
        }
    }
}

/** Modal sheet listing saved editor drafts so Umair can reopen or delete any edit later. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorDraftsSheet(
    drafts: List<EditorDraftSummary>,
    currentProjectId: String,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Tokens.Edge)
                .padding(bottom = Tokens.Edge)
                .navigationBarsPadding()
                .testTag("video-editor-drafts-sheet"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Drafts",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget),
                ) { Text("Close") }
            }
            if (drafts.isEmpty()) {
                Text(
                    "No saved drafts yet. Edits save automatically outside Vault mode.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = Tokens.Medium),
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    drafts.forEach { draft ->
                        val isCurrent = draft.id == currentProjectId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = Tokens.TouchTarget)
                                .clip(Tokens.PanelShape)
                                .background(if (isCurrent) MaterialTheme.colorScheme.primaryContainer else GlassPalette.Well, Tokens.PanelShape)
                                .clickable { onOpen(draft.id) }
                                .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
                                .testTag("video-editor-draft-${draft.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    draft.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${draft.clipCount} ${if (draft.clipCount == 1) "clip" else "clips"} · ${EditorTime.formatDuration(draft.durationUs)}" +
                                        (if (isCurrent) " · Open" else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            androidx.compose.material3.IconButton(
                                onClick = { onDelete(draft.id) },
                                modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-draft-delete-${draft.id}"),
                            ) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = "Delete draft ${draft.name}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** On-device "keep only parts with a person" panel (PR 8): grey preview first, 1-tap single Undo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorPersonOnlyPanel(
    session: EditorSession,
    personState: EditorPersonUiState,
    onPersonAction: (EditorPersonAction) -> Unit,
) {
    val ranges = session.personEmptyRanges
    val totalEmptyUs = ranges.sumOf { it.durationUs }
    val settings = session.personSettings
    val minGapSec = settings.minGapUs / 1_000_000f
    val paddingSec = settings.paddingUs / 1_000_000f
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-person"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Text(
            "Runs on this phone only. Nothing leaves your phone or is saved about people.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("video-editor-person-privacy"),
        )
        personState.statusMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = GlassPalette.PrimaryCyan,
                modifier = Modifier.testTag("video-editor-person-status"),
            )
        }
        if (personState.busy) {
            val pct = (personState.progress * 100f).roundToInt().coerceIn(0, 100)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Text(
                    "Scanning frames: $pct%",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_DIGITS),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                EditorButton("Cancel", "video-editor-person-cancel") { onPersonAction(EditorPersonAction.Cancel) }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                EditorButton(
                    "Find parts without a person",
                    "video-editor-person-scan",
                    enabled = session.project.mainTrack.clips.isNotEmpty(),
                ) { onPersonAction(EditorPersonAction.Analyze) }
                if (session.personSamples.isNotEmpty()) {
                    EditorButton("Clear", "video-editor-person-clear") { onPersonAction(EditorPersonAction.Clear) }
                }
            }
        }
        if (session.personSamples.isNotEmpty()) {
            Text(
                if (ranges.isEmpty()) {
                    "Every part has a person visible."
                } else {
                    "${ranges.size} part(s) without a person · ${EditorTime.formatDuration(totalEmptyUs)} greyed on timeline"
                },
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_DIGITS),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("video-editor-person-summary"),
            )
        }
        EditorSliderRow(
            label = "Minimum gap to cut",
            valueText = String.format(java.util.Locale.US, "%.1fs", minGapSec),
            value = minGapSec,
            range = (com.drivelift.app.feature.editor.PersonFilterSettings.MIN_GAP_US / 1_000_000f)..
                (com.drivelift.app.feature.editor.PersonFilterSettings.MAX_GAP_US / 1_000_000f),
            tag = "video-editor-person-min-gap",
            enabled = !personState.busy,
            onValueChange = { sec ->
                val us = ((sec * 10f).roundToInt() * 100_000L).coerceIn(
                    com.drivelift.app.feature.editor.PersonFilterSettings.MIN_GAP_US,
                    com.drivelift.app.feature.editor.PersonFilterSettings.MAX_GAP_US,
                )
                onPersonAction(EditorPersonAction.UpdateSettings(settings.copy(minGapUs = us)))
            },
            onValueChangeFinished = {},
        )
        EditorSliderRow(
            label = "Padding around person",
            valueText = String.format(java.util.Locale.US, "%.1fs", paddingSec),
            value = paddingSec,
            range = (com.drivelift.app.feature.editor.PersonFilterSettings.MIN_PADDING_US / 1_000_000f)..
                (com.drivelift.app.feature.editor.PersonFilterSettings.MAX_PADDING_US / 1_000_000f),
            tag = "video-editor-person-padding",
            enabled = !personState.busy,
            onValueChange = { sec ->
                val us = ((sec * 10f).roundToInt() * 100_000L).coerceIn(
                    com.drivelift.app.feature.editor.PersonFilterSettings.MIN_PADDING_US,
                    com.drivelift.app.feature.editor.PersonFilterSettings.MAX_PADDING_US,
                )
                onPersonAction(EditorPersonAction.UpdateSettings(settings.copy(paddingUs = us)))
            },
            onValueChangeFinished = {},
        )
        if (ranges.isNotEmpty()) {
            EditorButton(
                "Remove parts without a person",
                "video-editor-person-remove",
                enabled = !personState.busy,
            ) { onPersonAction(EditorPersonAction.RemoveEmpty) }
        }
    }
}

private fun captionSupportText(support: com.drivelift.app.feature.editor.CaptionSupport?): String = when (support) {
    com.drivelift.app.feature.editor.CaptionSupport.AVAILABLE -> "Ready offline"
    com.drivelift.app.feature.editor.CaptionSupport.DOWNLOADABLE_OFFLINE -> "Offline pack needed"
    com.drivelift.app.feature.editor.CaptionSupport.REQUIRES_ANDROID_13 -> "Android 13+ required"
    com.drivelift.app.feature.editor.CaptionSupport.UNSUPPORTED -> "Unavailable offline"
    null -> "Checking..."
}

/** On-device AI tools panel (PR 7): zero uploads, zero paid services, single-Undo results. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorAiToolsPanel(
    session: EditorSession,
    aiState: EditorAiUiState,
    onAiAction: (EditorAiAction) -> Unit,
) {
    val busy = aiState.busyTool != null
    val hasClip = session.activeClip != null
    val activeSupport = if (aiState.captionLanguage == com.drivelift.app.feature.editor.CaptionLanguage.ENGLISH) {
        aiState.englishSupport
    } else {
        aiState.urduSupport
    }
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-ai"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Text(
            "Runs on this phone only. Nothing leaves your device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("video-editor-ai-privacy"),
        )
        aiState.statusMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelMedium,
                color = GlassPalette.PrimaryCyan,
                modifier = Modifier.testTag("video-editor-ai-status"),
            )
        }
        if (busy) {
            val pct = (aiState.progress * 100f).roundToInt().coerceIn(0, 100)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Text(
                    "${aiState.busyTool}: $pct%",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_DIGITS),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                EditorButton("Cancel", "video-editor-ai-cancel") { onAiAction(EditorAiAction.Cancel) }
            }
        }
        // 1. Auto captions (on-device SpeechRecognizer, English default, Urdu pack check)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(Tokens.PanelShape)
                .background(GlassPalette.Well, Tokens.PanelShape)
                .padding(Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            Text("Auto captions", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "Timed, editable subtitles. ${aiState.captionLanguage.label}: ${captionSupportText(activeSupport)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                for (lang in com.drivelift.app.feature.editor.CaptionLanguage.entries) {
                    EditorChip(
                        lang.label,
                        "video-editor-ai-caption-lang-${lang.name.lowercase()}",
                        selected = aiState.captionLanguage == lang,
                    ) {
                        onAiAction(EditorAiAction.SelectCaptionLanguage(lang))
                    }
                }
                EditorButton("Generate captions", "video-editor-ai-captions", enabled = !busy && session.project.mainTrack.clips.isNotEmpty()) {
                    onAiAction(EditorAiAction.GenerateCaptions)
                }
            }
        }
        // 2. Auto reframe (9:16 face-following via bundled ML Kit Face Detection)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(Tokens.PanelShape)
                .background(GlassPalette.Well, Tokens.PanelShape)
                .padding(Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            Text("Auto reframe (9:16)", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "Follows the main face in a wide clip as editable keyframes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            EditorButton("Reframe 9:16", "video-editor-ai-reframe", enabled = !busy && hasClip) {
                onAiAction(EditorAiAction.AutoReframe)
            }
        }
        // 3. Cut silences (audio level only, no model)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(Tokens.PanelShape)
                .background(GlassPalette.Well, Tokens.PanelShape)
                .padding(Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            Text("Cut silences", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "Removes pauses using audio levels only (no model needed).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            EditorButton("Cut silences", "video-editor-ai-cut-silences", enabled = !busy && session.project.mainTrack.clips.isNotEmpty()) {
                onAiAction(EditorAiAction.CutSilences)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorPropertyKeyframeBar(
    session: EditorSession,
    property: KeyframeProperty,
    onAction: (EditorAction) -> Unit,
) {
    val clip = session.activeClip
    val playhead = session.project.playheadUs
    val keys = clip?.allPropertyKeys().orEmpty().filter { it.property == property }
    val srcAt = clip?.sourceAt(playhead.coerceIn(clip.startUs, clip.endUs))
    val keyAtPlayhead = srcAt?.let { at -> keys.firstOrNull { kotlin.math.abs(it.sourceUs - at) <= 1_000L } }
    val selected = session.selectedKeyframe?.takeIf { clip != null && it.clipId == clip.id && it.property == property }
        ?.let { sel -> keys.firstOrNull { kotlin.math.abs(it.sourceUs - sel.sourceUs) <= 1_000L } }
    val activeKey = selected ?: keyAtPlayhead
    val hasPrev = clip != null && com.drivelift.app.feature.editor.EditorLayers.jumpPropertyKeyframe(clip, property, playhead, forward = false) != null
    val hasNext = clip != null && com.drivelift.app.feature.editor.EditorLayers.jumpPropertyKeyframe(clip, property, playhead, forward = true) != null
    val cyan = GlassPalette.PrimaryCyan
    val ink = MaterialTheme.colorScheme.onSurface
    val disabled = MaterialTheme.colorScheme.outline

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("video-editor-kf-bar-${property.name.lowercase()}"),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        androidx.compose.material3.IconButton(
            onClick = { onAction(EditorAction.JumpKeyframe(property, forward = false)) },
            enabled = hasPrev,
            modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-kf-prev"),
        ) {
            Icon(
                Icons.Outlined.ChevronLeft,
                contentDescription = "Previous ${property.label.lowercase()} keyframe",
                tint = if (hasPrev) ink else disabled,
            )
        }
        androidx.compose.material3.IconButton(
            onClick = { onAction(EditorAction.TogglePropertyKeyframe(property)) },
            enabled = clip != null,
            modifier = Modifier
                .size(Tokens.TouchTarget)
                .testTag("video-editor-kf-diamond-${property.name.lowercase()}")
                .semantics {
                    contentDescription = if (keyAtPlayhead != null) {
                        "Remove ${property.label.lowercase()} keyframe"
                    } else {
                        "Add ${property.label.lowercase()} keyframe"
                    }
                },
        ) {
            Canvas(Modifier.size(Tokens.IconSmall)) {
                val r = size.minDimension / 2f
                val cx = size.width / 2f
                val cy = size.height / 2f
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx + r, cy)
                    lineTo(cx, cy + r)
                    lineTo(cx - r, cy)
                    close()
                }
                if (keyAtPlayhead != null) {
                    drawPath(path, color = cyan)
                } else {
                    drawPath(path, color = if (clip != null) ink else disabled, style = Stroke(Tokens.Stroke.toPx()))
                }
            }
        }
        androidx.compose.material3.IconButton(
            onClick = { onAction(EditorAction.JumpKeyframe(property, forward = true)) },
            enabled = hasNext,
            modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-kf-next"),
        ) {
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = "Next ${property.label.lowercase()} keyframe",
                tint = if (hasNext) ink else disabled,
            )
        }
        androidx.compose.material3.IconButton(
            onClick = { onAction(EditorAction.DeleteSelectedKeyframe(property)) },
            enabled = activeKey != null,
            modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-kf-delete"),
        ) {
            Icon(
                Icons.Outlined.Delete,
                contentDescription = "Delete selected ${property.label.lowercase()} keyframe",
                tint = if (activeKey != null) GlassPalette.DestructiveRed else disabled,
            )
        }
        if (activeKey != null) {
            for (ease in KeyframeEase.entries) {
                EditorChip(
                    label = ease.label,
                    tag = "video-editor-kf-ease-${ease.name.lowercase()}",
                    selected = activeKey.ease == ease,
                ) { onAction(EditorAction.SetKeyframeEase(property, ease)) }
            }
        }
    }
}

@Composable
private fun EditorSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val stack = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
        if (stack) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
            )
            Text(
                valueText,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            )
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
            }
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = range,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
                disabledThumbColor = MaterialTheme.colorScheme.outline,
                disabledActiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
            ),
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}

/**
 * The decoded frame at a trim edge, drawn with the trimmed clip's picture settings at that time
 * (scale, move, turn, opacity). On the main strip it sits on black, as the monitor does.
 */
@Composable
private fun rememberLinearColoredFrame(frame: ImageBitmap, color: ClipColor): ImageBitmap =
    remember(frame, color) {
        if (color.isNone) frame else EditorLookRender.applyLinearColor(frame.asAndroidBitmap(), color).asImageBitmap()
    }

/** Side-by-side In and Out (or cut-neighbour) preview frames shown while dragging Trim, Roll, Slip, or Slide. */
@Composable
internal fun EditorDualEdgeFrames(
    leftLabel: String,
    leftTimeUs: Long,
    leftFrame: ImageBitmap?,
    rightLabel: String,
    rightTimeUs: Long,
    rightFrame: ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxSize()
            .background(GlassPalette.OledBlack)
            .testTag("video-editor-edge-frame"),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag("video-editor-edge-frame-in"),
            contentAlignment = Alignment.Center,
        ) {
            if (leftFrame != null) {
                androidx.compose.foundation.Image(
                    leftFrame,
                    contentDescription = "$leftLabel preview frame",
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                "$leftLabel  ${EditorTime.format(leftTimeUs)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR_DIGITS),
                color = GlassPalette.HudGaugeTextPrimary,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = Tokens.Small)
                    .background(GlassPalette.OledBlack.copy(alpha = 0.78f), Tokens.PillShape)
                    .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
            )
        }
        Box(
            modifier = Modifier
                .width(Tokens.Hairline)
                .fillMaxHeight()
                .background(GlassPalette.PrimaryCyan),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag("video-editor-edge-frame-out"),
            contentAlignment = Alignment.Center,
        ) {
            if (rightFrame != null) {
                androidx.compose.foundation.Image(
                    rightFrame,
                    contentDescription = "$rightLabel preview frame",
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Text(
                "$rightLabel  ${EditorTime.format(rightTimeUs)}",
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = TABULAR_DIGITS),
                color = GlassPalette.HudGaugeTextPrimary,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = Tokens.Small)
                    .background(GlassPalette.OledBlack.copy(alpha = 0.78f), Tokens.PillShape)
                    .padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
            )
        }
    }
}

@Composable
private fun EditorButton(label: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = GlassPalette.Well,
            contentColor = MaterialTheme.colorScheme.onSurface,
            disabledContainerColor = GlassPalette.HudTileDisabled,
            disabledContentColor = MaterialTheme.colorScheme.outline,
        ),
        border = BorderStroke(
            Tokens.Hairline,
            if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outlineVariant,
        ),
        contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag(tag),
    ) {
        Text(label)
    }
}

@Composable
private fun EditorChip(label: String, tag: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        FilledTonalButton(
            onClick = onClick,
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            ),
            border = BorderStroke(Tokens.Hairline, MaterialTheme.colorScheme.primary),
            contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag(tag).semantics { contentDescription = "$label, on" },
        ) {
            Text(label)
        }
    } else {
        EditorButton(label, tag, enabled = true, onClick = onClick)
    }
}

// --- Timeline -------------------------------------------------------------------------------------


/** Where on the timeline [timeUs] is drawn, with the playhead fixed at [centerX]. */
internal fun timelineX(timeUs: Long, playheadUs: Long, centerX: Float, pxPerSecond: Float): Float =
    centerX + (timeUs - playheadUs) / 1_000_000f * pxPerSecond

/** The sequence time under [x]. */
internal fun timelineTime(x: Float, playheadUs: Long, centerX: Float, pxPerSecond: Float): Long =
    playheadUs + ((x - centerX) / pxPerSecond * 1_000_000f).toLong()

/** The picture layer under [y] (rows from [layersTop], [rowPx] each, top layer first), or null for the main strip. */
internal fun timelineRowAt(y: Float, layersTop: Float, rowPx: Float, layerIdsTopFirst: List<String>): String? {
    if (y < layersTop || rowPx <= 0f) return null
    val row = ((y - layersTop) / rowPx).toInt()
    return layerIdsTopFirst.getOrNull(row)
}

/** Seconds between ruler marks: one-second ticks when they have room, else fewer; majors every five. */
internal fun rulerStepSeconds(pxPerSecond: Float, minGapPx: Float): Int = when {
    pxPerSecond >= minGapPx -> 1
    pxPerSecond * 5 >= minGapPx -> 5
    pxPerSecond * 15 >= minGapPx -> 15
    else -> 60
}

@Composable
internal fun EditorTimeline(
    session: EditorSession,
    thumbs: EditorThumbs,
    onAction: (EditorAction) -> Unit,
    modifier: Modifier = Modifier,
    initialPxPerSecond: Float = Tokens.EDITOR_PX_PER_SECOND,
) {
    val project = session.project
    var pxPerSecond by remember(initialPxPerSecond) { mutableStateOf(initialPxPerSecond) }
    var snappedGuideUs by remember { mutableStateOf<Long?>(null) }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val minGap = with(density) { Tokens.SeekTickMinGap.toPx() * 2 }
    val handleWidth = with(density) { Tokens.TouchTarget.toPx() }
    val snapPx = with(density) { Tokens.EditorSnapReach.toPx() }
    val cyan = GlassPalette.PrimaryCyan
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val emptyOutline = MaterialTheme.colorScheme.outlineVariant
    val emptyRanges = session.personEmptyRanges
    val rulerLabelStyle = MaterialTheme.typography.labelSmall.copy(
        fontFeatureSettings = TABULAR_DIGITS,
        color = muted,
    )
    val badgeStyle = MaterialTheme.typography.labelSmall.copy(
        fontFeatureSettings = TABULAR_DIGITS,
        color = ink,
    )
    val fps = remember(project.media) {
        val frameUs = project.media.firstOrNull()?.frameUs?.takeIf { it > 0L } ?: 33_333L
        (1_000_000f / frameUs.toFloat()).coerceIn(12f, 120f)
    }
    val snapTargets = remember(project.mainTrack.clips, project.markers, project.playheadUs, project.durationUs) {
        buildList {
            add(0L)
            add(project.durationUs)
            add(project.playheadUs)
            for (c in project.mainTrack.clips) {
                add(c.startUs)
                add(c.endUs)
            }
            for (m in project.markers) add(m.timeUs)
        }
    }
    val scrubSnapTargets = remember(project.mainTrack.clips, project.markers, project.durationUs) {
        buildList {
            add(0L)
            add(project.durationUs)
            for (c in project.mainTrack.clips) {
                add(c.startUs)
                add(c.endUs)
            }
            for (m in project.markers) add(m.timeUs)
        }
    }
    val scrubController = remember { com.drivelift.app.feature.editor.TimelineScrubController() }
    val currentPlayhead by rememberUpdatedState(project.playheadUs)
    val currentDurationUs by rememberUpdatedState(project.durationUs)
    val currentPxPerSecond by rememberUpdatedState(pxPerSecond)
    val currentSnapping by rememberUpdatedState(session.snapping)
    val currentSnapTargets by rememberUpdatedState(snapTargets)
    val currentScrubSnapTargets by rememberUpdatedState(scrubSnapTargets)
    val currentTitles by rememberUpdatedState(project.titles)
    val currentProject by rememberUpdatedState(project)
    val currentSelectedKeyframe by rememberUpdatedState(session.selectedKeyframe)
    val layerIds = project.tracks.filter { it.kind == com.drivelift.app.feature.editor.TrackKind.OVERLAY }.map { it.id }.reversed()
    val currentLayers by rememberUpdatedState(layerIds)
    val currentOnAction by rememberUpdatedState(onAction)
    val describe = "Timeline, ${project.mainTrack.clips.size} clips, ${project.markers.size} markers, " +
        "playhead at ${EditorTime.format(project.playheadUs)} of ${EditorTime.format(project.durationUs)}" +
        (if (project.mainTrack.locked) ", locked" else "") +
        (if (emptyRanges.isNotEmpty()) ", ${emptyRanges.size} parts without a person highlighted" else "")
    BoxWithConstraints(
        modifier
            // Pinch anywhere on the timeline zooms it, over clips and handles too, and two fingers
            // never move the playhead (owner report, 23 December 2026 PKT: zoom was hard to do).
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    do {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val down = event.changes.filter { it.pressed }
                        if (down.size >= 2) {
                            val zoom = event.calculateZoom()
                            if (zoom.isFinite() && zoom > 0f && zoom != 1f) {
                                pxPerSecond = (pxPerSecond * zoom).coerceIn(Tokens.EDITOR_MIN_PX_PER_SECOND, Tokens.EDITOR_MAX_PX_PER_SECOND)
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .testTag("video-editor-timeline").semantics {
            contentDescription = describe
            customActions = listOf(
                CustomAccessibilityAction("Split at the playhead") { currentOnAction(EditorAction.Split); true },
                CustomAccessibilityAction("Select the clip at the playhead") { currentOnAction(EditorAction.SelectAt(currentPlayhead)); true },
                CustomAccessibilityAction("Add a marker") { currentOnAction(EditorAction.AddMarker); true },
                CustomAccessibilityAction("Next marker") { currentOnAction(EditorAction.JumpMarker(true)); true },
                CustomAccessibilityAction("Previous marker") { currentOnAction(EditorAction.JumpMarker(false)); true },
            ) + layerIds.map { id ->
                CustomAccessibilityAction("Select the clip at the playhead on layer $id") {
                    currentOnAction(EditorAction.SelectAt(currentPlayhead, trackId = id)); true
                }
            }
        },
    ) {
        val width = with(density) { maxWidth.toPx() }
        val center = width / 2f
        val currentCenter by rememberUpdatedState(center)
        val playhead = project.playheadUs
        val fontScale = density.fontScale
        val keyHitRadius = with(density) { (Tokens.TouchTarget / 2f).toPx() }
        val diamondRadius = with(density) { (Tokens.EditorMarkerDot * 2f).toPx() }
        fun hitKeyframeAt(at: Offset, heightPx: Float): com.drivelift.app.feature.editor.SelectedKeyframe? {
            val proj = currentProject
            val layers = currentLayers
            val layersTopPx = with(density) { Tokens.EditorTrackTop.toPx() }
            val rowPx = with(density) { Tokens.EditorLayerRow.toPx() }
            val subH = with(density) { Tokens.EditorSubStripHeight.toPx() }
            val subGap = with(density) { Tokens.EditorSubStripGap.toPx() }
            val trackTopPx = layersTopPx + layers.size * rowPx
            val trackBottomPx = (heightPx - subH * 2f - subGap * 3f).coerceAtLeast(trackTopPx + subH)
            val mainKeyY = trackBottomPx - with(density) { Tokens.Small.toPx() }
            var best: Pair<Float, com.drivelift.app.feature.editor.SelectedKeyframe>? = null
            layers.forEachIndexed { row, id ->
                val track = proj.track(id) ?: return@forEachIndexed
                val cy = layersTopPx + row * rowPx + rowPx / 2f
                for (clip in track.clips) {
                    for (key in clip.allPropertyKeys().distinctBy { it.sourceUs }) {
                        val kx = timelineX(clip.sequenceAt(key.sourceUs), currentPlayhead, currentCenter, currentPxPerSecond)
                        val dist = kotlin.math.hypot(at.x - kx, at.y - cy)
                        if (dist <= keyHitRadius && (best == null || dist < best!!.first)) {
                            best = dist to com.drivelift.app.feature.editor.SelectedKeyframe(clip.id, key.property, key.sourceUs)
                        }
                    }
                }
            }
            for (clip in proj.mainTrack.clips) {
                for (key in clip.allPropertyKeys().distinctBy { it.sourceUs }) {
                    val kx = timelineX(clip.sequenceAt(key.sourceUs), currentPlayhead, currentCenter, currentPxPerSecond)
                    val dist = kotlin.math.hypot(at.x - kx, at.y - mainKeyY)
                    if (dist <= keyHitRadius && (best == null || dist < best!!.first)) {
                        best = dist to com.drivelift.app.feature.editor.SelectedKeyframe(clip.id, key.property, key.sourceUs)
                    }
                }
            }
            return best?.second
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(Unit) {
                    var draggingKey: com.drivelift.app.feature.editor.SelectedKeyframe? = null
                    var dragKeyStartSeq = 0L
                    var dragKeyDxPx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            val hit = hitKeyframeAt(startOffset, size.height.toFloat())
                            if (hit != null) {
                                val clip = currentProject.clip(hit.clipId)
                                if (clip != null) {
                                    draggingKey = hit
                                    dragKeyStartSeq = clip.sequenceAt(hit.sourceUs)
                                    dragKeyDxPx = 0f
                                    currentOnAction(EditorAction.SelectKeyframe(hit.clipId, hit.property, hit.sourceUs))
                                    return@detectHorizontalDragGestures
                                }
                            }
                            draggingKey = null
                            scrubController.start(currentPlayhead)
                            snappedGuideUs = null
                            currentOnAction(EditorAction.BeginScrub)
                        },
                        onDragEnd = {
                            if (draggingKey != null) {
                                draggingKey = null
                                currentOnAction(EditorAction.CommitPreview("Move keyframe"))
                            } else {
                                snappedGuideUs = null
                                currentOnAction(EditorAction.EndScrub(scrubController.end()))
                            }
                        },
                        onDragCancel = {
                            if (draggingKey != null) {
                                draggingKey = null
                                currentOnAction(EditorAction.CancelPreview)
                            } else {
                                snappedGuideUs = null
                                currentOnAction(EditorAction.EndScrub(scrubController.end()))
                            }
                        },
                    ) { change, dragAmount ->
                        change.consume()
                        val dk = draggingKey
                        if (dk != null) {
                            dragKeyDxPx += dragAmount
                            val clip = currentProject.clip(dk.clipId) ?: return@detectHorizontalDragGestures
                            val deltaUs = (dragKeyDxPx / currentPxPerSecond * 1_000_000f).toLong()
                            val newSeq = (dragKeyStartSeq + deltaUs).coerceIn(clip.startUs, clip.endUs)
                            val newSrc = clip.sourceAt(newSeq)
                            currentOnAction(EditorAction.PreviewMoveKeyframe(dk.clipId, dk.property, dk.sourceUs, newSrc))
                        } else if (dragAmount != 0f) {
                            val (targetUs, snapUs) = scrubController.dragBy(
                                dxPx = dragAmount,
                                pxPerSecond = currentPxPerSecond,
                                durationUs = currentDurationUs,
                                snapping = currentSnapping,
                                snapTargetsUs = currentScrubSnapTargets,
                                snapThresholdPx = snapPx,
                            )
                            if (snapUs != null && snapUs != snappedGuideUs) {
                                snappedGuideUs = snapUs
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else if (snapUs == null) {
                                snappedGuideUs = null
                            }
                            currentOnAction(EditorAction.Seek(targetUs))
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onLongPress = { at ->
                            val row = timelineRowAt(at.y, Tokens.EditorTrackTop.toPx(), Tokens.EditorLayerRow.toPx(), currentLayers)
                            currentOnAction(EditorAction.SelectAdd(timelineTime(at.x, currentPlayhead, currentCenter, currentPxPerSecond), row))
                        },
                    ) { at ->
                        hitKeyframeAt(at, size.height.toFloat())?.let { hit ->
                            currentOnAction(EditorAction.SelectKeyframe(hit.clipId, hit.property, hit.sourceUs))
                            return@detectTapGestures
                        }
                        val textStripTop = size.height - Tokens.EditorSubStripHeight.toPx() - Tokens.EditorSubStripGap.toPx()
                        if (at.y >= textStripTop) {
                            val tappedUs = timelineTime(at.x, currentPlayhead, currentCenter, currentPxPerSecond)
                            val titleHit = currentTitles.firstOrNull { tappedUs in it.startUs..it.endUs }
                            if (titleHit != null) {
                                currentOnAction(EditorAction.SelectTitle(titleHit.id))
                                return@detectTapGestures
                            }
                        }
                        val row = timelineRowAt(at.y, Tokens.EditorTrackTop.toPx(), Tokens.EditorLayerRow.toPx(), currentLayers)
                        currentOnAction(EditorAction.SelectAt(timelineTime(at.x, currentPlayhead, currentCenter, currentPxPerSecond), row))
                    }
                },
        ) {
            val rulerBottom = Tokens.EditorRulerBottom.toPx()
            val layersTop = Tokens.EditorTrackTop.toPx()
            val rowPx = Tokens.EditorLayerRow.toPx()
            val subH = Tokens.EditorSubStripHeight.toPx()
            val subGap = Tokens.EditorSubStripGap.toPx()
            val textTop = size.height - subH - subGap
            val audioTop = textTop - subH - subGap
            val trackTop = layersTop + layerIds.size * rowPx
            val trackBottom = (audioTop - subGap).coerceAtLeast(trackTop + Tokens.EditorSubStripHeight.toPx())
            // Overlay picture layers above main strip.
            layerIds.forEachIndexed { row, id ->
                val top = layersTop + row * rowPx
                val track = project.track(id) ?: return@forEachIndexed
                for (clip in track.clips) {
                    val left = timelineX(clip.startUs, playhead, center, pxPerSecond)
                    val right = timelineX(clip.endUs, playhead, center, pxPerSecond)
                    if (right < 0f || left > size.width) continue
                    val inset = Tokens.EditorLayerGap.toPx()
                    drawRoundRect(GlassPalette.Well, Offset(left, top + inset), Size(right - left, rowPx - 2 * inset), CornerRadius(Tokens.EditorClipCorner.toPx()))
                    drawLine(ink, Offset(left, top + inset), Offset(left, top + rowPx - inset), strokeWidth = Tokens.EditorCutLine.toPx())
                    if (clip.id in project.selectedClipIds) {
                        drawRoundRect(cyan, Offset(left, top + inset), Size(right - left, rowPx - 2 * inset), CornerRadius(Tokens.EditorClipCorner.toPx()), style = Stroke(Tokens.SelectionStroke.toPx()))
                    }
                    for (key in clip.allPropertyKeys().distinctBy { it.sourceUs }) {
                        val seq = clip.sequenceAt(key.sourceUs)
                        val kx = timelineX(seq, playhead, center, pxPerSecond)
                        val ky = top + rowPx / 2f
                        val isSel = currentSelectedKeyframe?.let { it.clipId == clip.id && kotlin.math.abs(it.sourceUs - key.sourceUs) <= 1_000L } == true
                        val r = if (isSel) diamondRadius * 1.15f else diamondRadius * 0.8f
                        val d = androidx.compose.ui.graphics.Path().apply {
                            moveTo(kx, ky - r)
                            lineTo(kx + r, ky)
                            lineTo(kx, ky + r)
                            lineTo(kx - r, ky)
                            close()
                        }
                        drawPath(d, color = if (isSel) GlassPalette.HudAmber else cyan)
                        if (isSel) drawPath(d, color = ink, style = Stroke(Tokens.Hairline.toPx()))
                    }
                }
            }
            // Dynamic ruler: seconds zoomed out, frames (10f, 20f) zoomed in, never overlapping.
            val visStart = timelineTime(0f, playhead, center, pxPerSecond)
            val visEnd = timelineTime(size.width, playhead, center, pxPerSecond)
            val ticks = TimelineRulerModel.ticks(visStart, visEnd, pxPerSecond, fontScale, fps, minLabelSpacingPx = Tokens.TouchTarget.toPx())
            // The model spaces labels by their anchors; their drawn width (which grows with the
            // font size) decides here, so a label is skipped whenever it would touch the last one.
            var lastLabelRight = Float.NEGATIVE_INFINITY
            val labelGap = Tokens.Small.toPx()
            for (tick in ticks) {
                val x = timelineX(tick.timeUs, playhead, center, pxPerSecond)
                if (x < 0f || x > size.width) continue
                val tickH = (if (tick.major) Tokens.EditorTickMajor else Tokens.EditorTick).toPx()
                drawLine(if (tick.major) ink else muted, Offset(x, rulerBottom - tickH), Offset(x, rulerBottom), strokeWidth = Tokens.SeekTickWidth.toPx())
                tick.label?.let { txt ->
                    val measured = textMeasurer.measure(txt, style = rulerLabelStyle, maxLines = 1)
                    val labelX = (x - measured.size.width / 2f).coerceIn(0f, (size.width - measured.size.width).coerceAtLeast(0f))
                    if (labelX >= lastLabelRight + labelGap) {
                        drawText(measured, topLeft = Offset(labelX, (rulerBottom - tickH - measured.size.height).coerceAtLeast(0f)))
                        lastLabelRight = labelX + measured.size.width
                    }
                }
            }
            // Main video strip with frames, cut lines, length badge, and speed badge.
            val shown = project.mainTrack.clips
            for (clip in shown) {
                val left = timelineX(clip.startUs, playhead, center, pxPerSecond)
                val right = timelineX(clip.endUs, playhead, center, pxPerSecond)
                if (right < 0f || left > size.width) continue
                val clipW = (right - left).coerceAtLeast(1f)
                val selected = clip.id in project.selectedClipIds
                drawRoundRect(GlassPalette.Well, Offset(left, trackTop), Size(clipW, trackBottom - trackTop), CornerRadius(Tokens.EditorClipCorner.toPx()))
                drawClipFrames(clip, thumbs[clip.mediaId].orEmpty(), left, right, trackTop, trackBottom, playhead, center, pxPerSecond)
                drawLine(ink, Offset(left, trackTop), Offset(left, trackBottom), strokeWidth = Tokens.EditorCutLine.toPx())
                if (selected) {
                    drawRoundRect(cyan, Offset(left, trackTop), Size(clipW, trackBottom - trackTop), CornerRadius(Tokens.EditorClipCorner.toPx()), style = Stroke(Tokens.SelectionStroke.toPx()))
                }
                for (key in clip.allPropertyKeys().distinctBy { it.sourceUs }) {
                    val seq = clip.sequenceAt(key.sourceUs)
                    val kx = timelineX(seq, playhead, center, pxPerSecond)
                    val ky = trackBottom - Tokens.Small.toPx()
                    val isSel = currentSelectedKeyframe?.let { it.clipId == clip.id && kotlin.math.abs(it.sourceUs - key.sourceUs) <= 1_000L } == true
                    val r = if (isSel) diamondRadius * 1.25f else diamondRadius
                    val d = androidx.compose.ui.graphics.Path().apply {
                        moveTo(kx, ky - r)
                        lineTo(kx + r, ky)
                        lineTo(kx, ky + r)
                        lineTo(kx - r, ky)
                        close()
                    }
                    drawPath(d, color = if (isSel) GlassPalette.HudAmber else cyan)
                    if (isSel) drawPath(d, color = ink, style = Stroke(Tokens.Hairline.toPx()))
                }
                // Compact clip length & speed badges (e.g. "0.2s", "0.1x"), clipped to clip bounds.
                val lenBadge = TimelineRulerModel.formatClipBadgeLength(clip.durationUs)
                val spdBadge = TimelineRulerModel.formatClipBadgeSpeed(clip.speedHundredths)
                val badgeText = if (spdBadge != null) "$lenBadge  $spdBadge" else lenBadge
                val badgeMeasured = textMeasurer.measure(badgeText, style = badgeStyle, maxLines = 1)
                val padX = Tokens.Tiny.toPx()
                val padY = Tokens.Hairline.toPx()
                val badgeW = badgeMeasured.size.width + padX * 2f
                val badgeH = badgeMeasured.size.height + padY * 2f
                if (clipW >= badgeW + padX) {
                    clipRect(left, trackTop, right, trackBottom) {
                        val bx = left.coerceAtLeast(0f) + padX
                        val by = trackTop + padX
                        drawRoundRect(
                            color = GlassPalette.OledBlack.copy(alpha = 0.72f),
                            topLeft = Offset(bx, by),
                            size = Size(badgeW, badgeH),
                            cornerRadius = CornerRadius(Tokens.EditorBadgeCorner.toPx()),
                        )
                        drawText(badgeMeasured, topLeft = Offset(bx + padX, by + padY))
                    }
                }
            }
            // Grouped clips carry a line along their top; a locked strip is dimmed.
            for (clip in shown.filter { it.groupId != null }) {
                val left = timelineX(clip.startUs, playhead, center, pxPerSecond)
                val right = timelineX(clip.endUs, playhead, center, pxPerSecond)
                if (right < 0f || left > size.width) continue
                drawLine(cyan, Offset(left, trackTop + Tokens.EditorMarkLine.toPx()), Offset(right, trackTop + Tokens.EditorMarkLine.toPx()), strokeWidth = Tokens.EditorMarkLine.toPx())
            }
            if (project.mainTrack.locked) {
                drawRect(GlassPalette.OledBlack.copy(alpha = Tokens.EDITOR_LOCK_ALPHA), Offset(0f, trackTop), Size(size.width, trackBottom - trackTop))
            }
            // PR 8: greyed preview ranges where all 4 rotations found no person.
            for (empty in emptyRanges) {
                val l = timelineX(empty.startUs, playhead, center, pxPerSecond)
                val r = timelineX(empty.endUs, playhead, center, pxPerSecond)
                if (r < 0f || l > size.width) continue
                val drawLeft = l.coerceAtLeast(0f)
                val drawRight = r.coerceAtMost(size.width)
                drawRect(
                    GlassPalette.OledBlack.copy(alpha = Tokens.EDITOR_LOCK_ALPHA),
                    Offset(drawLeft, trackTop),
                    Size((drawRight - drawLeft).coerceAtLeast(0f), trackBottom - trackTop),
                )
                drawRect(
                    emptyOutline,
                    Offset(drawLeft, trackTop),
                    Size((drawRight - drawLeft).coerceAtLeast(0f), trackBottom - trackTop),
                    style = Stroke(Tokens.SelectionStroke.toPx()),
                )
            }
            // Thinner Audio strip below main video strip.
            drawRoundRect(GlassPalette.Well, Offset(0f, audioTop), Size(size.width, subH), CornerRadius(Tokens.EditorBadgeCorner.toPx()))
            for (clip in shown) {
                val l = timelineX(clip.startUs, playhead, center, pxPerSecond).coerceAtLeast(0f)
                val r = timelineX(clip.endUs, playhead, center, pxPerSecond).coerceAtMost(size.width)
                if (r <= l) continue
                drawRoundRect(
                    GlassPalette.PrimaryCyan.copy(alpha = 0.22f),
                    Offset(l, audioTop + Tokens.Hairline.toPx()),
                    Size(r - l, subH - Tokens.Hairline.toPx() * 2f),
                    CornerRadius(Tokens.EditorBadgeCorner.toPx()),
                )
            }
            // Thinner Text strip below audio strip with tappable title capsules.
            drawRoundRect(GlassPalette.Well, Offset(0f, textTop), Size(size.width, subH), CornerRadius(Tokens.EditorBadgeCorner.toPx()))
            for (title in project.titles) {
                val l = timelineX(title.startUs, playhead, center, pxPerSecond)
                val r = timelineX(title.endUs, playhead, center, pxPerSecond)
                if (r < 0f || l > size.width) continue
                val cl = l.coerceAtLeast(0f)
                val cr = r.coerceAtMost(size.width)
                val w = (cr - cl).coerceAtLeast(Tokens.Small.toPx())
                val sel = title.id == session.selectedTitleId
                drawRoundRect(
                    if (sel) GlassPalette.SecondaryViolet else GlassPalette.SecondaryViolet.copy(alpha = 0.45f),
                    Offset(cl, textTop + Tokens.Hairline.toPx()),
                    Size(w, subH - Tokens.Hairline.toPx() * 2f),
                    CornerRadius(Tokens.EditorBadgeCorner.toPx()),
                )
                val tLabel = EditorLookRender.titleLines(title).firstOrNull()?.take(16)
                if (tLabel != null && w > Tokens.TouchTarget.toPx()) {
                    val tMeas = textMeasurer.measure(tLabel, style = badgeStyle, maxLines = 1)
                    clipRect(cl, textTop, cr, textTop + subH) {
                        drawText(tMeas, topLeft = Offset(cl + Tokens.Tiny.toPx(), textTop + (subH - tMeas.size.height) / 2f))
                    }
                }
            }
            // Markers.
            for (marker in project.markers) {
                val x = timelineX(marker.timeUs, playhead, center, pxPerSecond)
                if (x < 0f || x > size.width) continue
                drawLine(cyan, Offset(x, 0f), Offset(x, trackTop), strokeWidth = Tokens.EditorMarkLine.toPx())
                drawCircle(cyan, Tokens.EditorMarkerDot.toPx(), Offset(x, Tokens.EditorMarkerDot.toPx()))
            }
            // Active marked range.
            if (session.hasActiveRange) {
                project.mark?.let { m ->
                    val l = timelineX(m.startUs, playhead, center, pxPerSecond)
                    val r = timelineX(m.endUs, playhead, center, pxPerSecond)
                    drawRect(cyan.copy(alpha = Tokens.EDITOR_MARK_ALPHA), Offset(l, trackTop), Size(r - l, trackBottom - trackTop))
                    drawLine(cyan, Offset(l, trackBottom + Tokens.EditorMarkLineGap.toPx()), Offset(r, trackBottom + Tokens.EditorMarkLineGap.toPx()), strokeWidth = Tokens.EditorMarkLine.toPx())
                }
            }
            for (tr in project.transitions) {
                val leftClip = project.clip(tr.leftClipId) ?: continue
                val x = timelineX(leftClip.endUs, playhead, center, pxPerSecond)
                if (x < 0f || x > size.width) continue
                drawCircle(cyan, Tokens.EditorMarkerDot.toPx() * 1.4f, Offset(x, (trackTop + trackBottom) / 2f))
            }
            // Snap guide line while magnetically snapped.
            snappedGuideUs?.let { guide ->
                val gx = timelineX(guide, playhead, center, pxPerSecond)
                if (gx in 0f..size.width) {
                    drawLine(cyan, Offset(gx, rulerBottom), Offset(gx, size.height), strokeWidth = Tokens.EditorCutLine.toPx())
                }
            }
            // Fixed center playhead.
            val cap = Tokens.SeekCap.toPx() / 2f
            val stem = Tokens.SeekStem.toPx()
            drawLine(ink, Offset(center, rulerBottom), Offset(center, size.height), strokeWidth = stem)
            drawLine(ink, Offset(center - cap, rulerBottom), Offset(center + cap, rulerBottom), strokeWidth = Tokens.SeekCapThickness.toPx())
            drawLine(ink, Offset(center - cap, size.height - 1f), Offset(center + cap, size.height - 1f), strokeWidth = Tokens.SeekCapThickness.toPx())
        }
        // Track icon badges for Audio and Text sub-strips on the left edge.
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = Tokens.Tiny, bottom = Tokens.EditorSubStripGap),
            verticalArrangement = Arrangement.spacedBy(Tokens.EditorSubStripGap),
        ) {
            Box(
                Modifier
                    .size(Tokens.EditorSubStripHeight)
                    .clip(Tokens.PanelShape)
                    .background(GlassPalette.OledBlack.copy(alpha = 0.72f))
                    .testTag("video-editor-audio-strip-icon"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.GraphicEq, contentDescription = "Audio track", tint = GlassPalette.PrimaryCyan, modifier = Modifier.size(Tokens.IconSmall))
            }
            Box(
                Modifier
                    .size(Tokens.EditorSubStripHeight)
                    .clip(Tokens.PanelShape)
                    .background(GlassPalette.OledBlack.copy(alpha = 0.72f))
                    .testTag("video-editor-text-strip-icon"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Title, contentDescription = "Text track", tint = GlassPalette.SecondaryViolet, modifier = Modifier.size(Tokens.IconSmall))
            }
        }
        // Zoom out and in beside Fit (owner request, 23 December 2026 PKT).
        Row(Modifier.align(Alignment.TopEnd).padding(end = Tokens.TouchTarget)) {
            androidx.compose.material3.IconButton(
                onClick = { pxPerSecond = (pxPerSecond / 1.6f).coerceIn(Tokens.EDITOR_MIN_PX_PER_SECOND, Tokens.EDITOR_MAX_PX_PER_SECOND) },
                modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-timeline-zoom-out"),
            ) { Icon(Icons.Outlined.ZoomOut, contentDescription = "Zoom timeline out", tint = ink, modifier = Modifier.size(Tokens.IconSmall)) }
            androidx.compose.material3.IconButton(
                onClick = { pxPerSecond = (pxPerSecond * 1.6f).coerceIn(Tokens.EDITOR_MIN_PX_PER_SECOND, Tokens.EDITOR_MAX_PX_PER_SECOND) },
                modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-timeline-zoom-in"),
            ) { Icon(Icons.Outlined.ZoomIn, contentDescription = "Zoom timeline in", tint = ink, modifier = Modifier.size(Tokens.IconSmall)) }
        }
        // Fit button in top-right corner of the timeline to fit the whole video in view.
        androidx.compose.material3.IconButton(
            onClick = {
                pxPerSecond = TimelineRulerModel.fitPxPerSecond(
                    durationUs = project.durationUs,
                    viewportWidthPx = width,
                    minPx = Tokens.EDITOR_MIN_PX_PER_SECOND,
                    maxPx = Tokens.EDITOR_MAX_PX_PER_SECOND,
                )
            },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(Tokens.TouchTarget)
                .testTag("video-editor-timeline-fit"),
        ) {
            Icon(
                Icons.Outlined.FitScreen,
                contentDescription = "Fit timeline",
                tint = ink,
                modifier = Modifier.size(Tokens.IconSmall),
            )
        }
        // Thumb-sized drag handles with snapping + short haptic tick.
        val rangeMode = session.hasActiveRange
        val trimClip = if (rangeMode) null else session.activeClip
        val currentRangeMode by rememberUpdatedState(rangeMode)
        val currentTrimClip by rememberUpdatedState(trimClip)
        val currentTrimMode by rememberUpdatedState(session.trimMode)
        val handles: List<Pair<EditorHandle, Long>> = if (rangeMode) {
            project.mark?.let { listOf(EditorHandle.IN to it.startUs, EditorHandle.OUT to it.endUs) }.orEmpty()
        } else {
            trimClip?.let { listOf(EditorHandle.IN to it.startUs, EditorHandle.OUT to it.endUs) }.orEmpty()
        }
        // Thin handles at clip height with a full 48 dp touch area that sits outside the clip, so
        // short clips stay visible between them (owner report, 23 December 2026 PKT).
        val subStrip = Tokens.EditorSubStripHeight
        val subGapDp = Tokens.EditorSubStripGap
        val gripTop = Tokens.EditorTrackTop + Tokens.EditorLayerRow * layerIds.size
        val gripBottom = maxOf(maxHeight - subStrip * 2 - subGapDp * 3, gripTop + subStrip)
        for ((handle, atUs) in handles) {
            val x = timelineX(atUs, playhead, center, pxPerSecond)
            val active = handle == session.handle
            val boxLeft = if (handle == EditorHandle.IN) x - handleWidth else x
            EditorHandleGrip(
                handle = handle,
                active = active,
                description = when {
                    rangeMode && handle == EditorHandle.IN -> "Range start handle"
                    rangeMode -> "Range end handle"
                    handle == EditorHandle.IN -> "Clip start handle"
                    else -> "Clip end handle"
                },
                modifier = Modifier
                    .offset { IntOffset(boxLeft.roundToInt(), gripTop.roundToPx()) }
                    .width(Tokens.TouchTarget)
                    .height(gripBottom - gripTop),
                onDrag = { dxPx, startUs ->
                    val scale = currentPxPerSecond
                    val deltaUs = (dxPx / scale * 1_000_000f).toLong()
                    val snapUs = (snapPx / scale * 1_000_000f).toLong()
                    if (currentRangeMode) {
                        val candidate = startUs + deltaUs
                        val snapped = if (currentSnapping) {
                            TimelineRulerModel.findSnapPoint(candidate, currentSnapTargets, snapUs)
                        } else {
                            null
                        }
                        if (snapped != null && snapped != snappedGuideUs) {
                            snappedGuideUs = snapped
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        } else if (snapped == null) {
                            snappedGuideUs = null
                        }
                        onAction(EditorAction.DragHandle(handle, snapped ?: candidate, snapUs))
                    } else {
                        val clip = currentTrimClip ?: return@EditorHandleGrip
                        if (currentTrimMode == TrimMode.TRIM) {
                            val sourceDelta = deltaUs * clip.speedHundredths / 100L
                            onAction(EditorAction.DragClipTrim(clip.id, handle, startUs + sourceDelta))
                        } else {
                            onAction(EditorAction.DragFineEdit(clip.id, handle, deltaUs))
                        }
                    }
                },
                startValue = {
                    if (currentRangeMode) {
                        atUs
                    } else {
                        currentTrimClip?.let { if (handle == EditorHandle.IN) it.sourceInUs else it.sourceOutUs } ?: 0L
                    }
                },
                onRelease = {
                    snappedGuideUs = null
                    onAction(EditorAction.ReleaseHandle)
                },
                onChoose = { onAction(EditorAction.Handle(handle)) },
            )
        }
    }
}

/** Draws [clip]'s frames from [frames] in tiles across its width. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawClipFrames(
    clip: EditorClip,
    frames: List<Pair<Long, ImageBitmap>>,
    left: Float,
    right: Float,
    top: Float,
    bottom: Float,
    playhead: Long,
    center: Float,
    pxPerSecond: Float,
) {
    if (frames.isEmpty()) return
    val tileHeight = bottom - top
    val first = frames.first().second
    val tileWidth = (tileHeight * first.width / first.height.coerceAtLeast(1)).coerceAtLeast(8f)
    clipRect(left.coerceAtLeast(0f), top, right.coerceAtMost(size.width), bottom) {
        var x = left.coerceAtLeast(-tileWidth)
        while (x < right && x < size.width) {
            val atUs = timelineTime(x + tileWidth / 2f, playhead, center, pxPerSecond).coerceIn(clip.startUs, clip.endUs - 1)
            val sourceUs = clip.sourceAt(atUs)
            val frame = frames.minByOrNull { kotlin.math.abs(it.first - sourceUs) }!!.second
            drawImage(
                frame,
                srcOffset = androidx.compose.ui.unit.IntOffset.Zero,
                srcSize = IntSize(frame.width, frame.height),
                dstOffset = IntOffset(x.roundToInt(), top.roundToInt()),
                dstSize = IntSize(tileWidth.roundToInt(), tileHeight.roundToInt()),
            )
            x += tileWidth
        }
    }
}

@Composable
private fun EditorHandleGrip(
    handle: EditorHandle,
    active: Boolean,
    description: String,
    modifier: Modifier,
    startValue: () -> Long,
    onDrag: (Float, Long) -> Unit,
    onRelease: () -> Unit,
    onChoose: () -> Unit,
) {
    val tag = if (handle == EditorHandle.IN) "video-editor-grip-in" else "video-editor-grip-out"
    // The drag outlives recompositions, so it reads the latest callbacks.
    val currentStart by rememberUpdatedState(startValue)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentRelease by rememberUpdatedState(onRelease)
    val currentChoose by rememberUpdatedState(onChoose)
    var start by remember { mutableStateOf(0L) }
    var moved by remember { mutableStateOf(0f) }
    val inactive = MaterialTheme.colorScheme.onSurface
    Box(
        modifier
            .testTag(tag)
            .semantics { contentDescription = description }
            .pointerInput(handle) {
                detectTapGestures { currentChoose() }
            }
            .pointerInput(handle) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        start = currentStart()
                        moved = 0f
                        currentChoose()
                    },
                    onDragEnd = { currentRelease() },
                    onDragCancel = { currentRelease() },
                ) { change, dx ->
                    change.consume()
                    moved += dx
                    currentDrag(moved, start)
                }
            },
        contentAlignment = if (handle == EditorHandle.IN) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        // A thin bar on the clip's edge with a small grip notch; the rest of the box is touch area.
        Canvas(Modifier.width(Tokens.EditorThinGripWidth).fillMaxHeight()) {
            val bg = if (active) GlassPalette.PrimaryCyan else inactive
            drawRoundRect(color = bg, topLeft = Offset.Zero, size = size, cornerRadius = CornerRadius(size.width / 2f))
            val notchH = (size.height * 0.3f).coerceAtMost(Tokens.EditorThumbGripBarInset.toPx() * 4f)
            val notchW = (size.width / 3f).coerceAtLeast(1f)
            drawRoundRect(
                color = GlassPalette.OledBlack,
                topLeft = Offset((size.width - notchW) / 2f, (size.height - notchH) / 2f),
                size = Size(notchW, notchH),
                cornerRadius = CornerRadius(notchW / 2f),
            )
        }
    }
}

// --- Dialogs ----------------------------------------------------------------------------------------

/** Asks before a double-tap reset wipes keyframes on an animated clip. */
@Composable
internal fun EditorDoubleTapResetDialog(
    keyframeCount: Int,
    onKeepKeyframes: () -> Unit,
    onClearKeyframes: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.testTag("video-editor-double-tap-reset-dialog"),
        title = { Text("Reset picture?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                Text(
                    "This clip has $keyframeCount ${if (keyframeCount == 1) "keyframe" else "keyframes"}. " +
                        "Reset only this moment and keep keyframes, or clear all keyframes? Undo restores either choice.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(
                    onClick = onKeepKeyframes,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Tokens.TouchTarget)
                        .testTag("video-editor-reset-keep-keys"),
                ) { Text("Reset here (keep keyframes)") }
                OutlinedButton(
                    onClick = onClearKeyframes,
                    border = BorderStroke(Tokens.Hairline, GlassPalette.DestructiveRed),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = GlassPalette.DestructiveRed),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Tokens.TouchTarget)
                        .testTag("video-editor-reset-clear-keys"),
                ) { Text("Reset and clear keyframes") }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = Tokens.TouchTarget)
                        .testTag("video-editor-reset-cancel"),
                ) { Text("Cancel") }
            }
        },
        confirmButton = {},
    )
}

/** Types an exact time for the active handle: 5, 5.25, 0:05 or 00:12.5. */
@Composable
internal fun EditorTimeDialog(label: String, initial: String, onApply: (Long) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val parsed = EditorTime.parse(text)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(label) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Time") },
                    modifier = Modifier.fillMaxWidth().testTag("video-editor-time-field"),
                )
                Text(
                    if (parsed == null) "Type a time like 5, 5.25, 0:05 or 00:12.5." else EditorTime.format(parsed),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (parsed == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { parsed?.let(onApply) }, enabled = parsed != null, modifier = Modifier.testTag("video-editor-time-apply")) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Stage 5: edits a bilingual title (primary text plus optional Urdu/Arabic second line). */
@Composable
internal fun EditorTitleDialog(
    initial: EditorTitle?,
    onSave: (id: String?, text: String, secondText: String, y: Float, size: Float) -> Unit,
    onCancel: () -> Unit,
) {
    var text by remember(initial) { mutableStateOf(initial?.text.orEmpty()) }
    var second by remember(initial) { mutableStateOf(initial?.secondText.orEmpty()) }
    var y by remember(initial) { mutableStateOf(initial?.y ?: 0.35f) }
    var size by remember(initial) { mutableStateOf(initial?.size ?: 0.06f) }
    val valid = text.isNotBlank() || second.isNotBlank()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (initial == null) "Add title" else "Edit title") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small), modifier = Modifier.testTag("video-editor-title-dialog")) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Main line") },
                    modifier = Modifier.fillMaxWidth().testTag("video-editor-title-main"),
                )
                OutlinedTextField(
                    value = second,
                    onValueChange = { second = it },
                    label = { Text("Second language (Urdu, Arabic, etc.)") },
                    modifier = Modifier.fillMaxWidth().testTag("video-editor-title-second"),
                )
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    EditorChip("Top", "video-editor-title-pos-top", selected = y < -0.1f) { y = -0.35f }
                    EditorChip("Middle", "video-editor-title-pos-mid", selected = y in -0.1f..0.1f) { y = 0f }
                    EditorChip("Bottom", "video-editor-title-pos-bottom", selected = y > 0.1f) { y = 0.35f }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    EditorButton("Smaller text", "video-editor-title-smaller") { size = (size - 0.01f).coerceIn(0.02f, 0.3f) }
                    EditorButton("Bigger text", "video-editor-title-bigger") { size = (size + 0.01f).coerceIn(0.02f, 0.3f) }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(initial?.id, text, second, y, size) },
                enabled = valid,
                modifier = Modifier.testTag("video-editor-title-apply"),
            ) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Export: the whole timeline or just the selection (the clip exporter), then the progress. */
@Composable
internal fun EditorExportDialog(
    wholeUs: Long,
    selectionUs: Long?,
    exporting: Boolean,
    progress: Int?,
    onExport: (selectionOnly: Boolean) -> Unit,
    onCancel: () -> Unit,
    moveToDriveFolder: String? = null,
    savedResult: ClipResult.Saved? = null,
    onMoveToDrive: (() -> Unit)? = null,
    vaultMode: Boolean = false,
) {
    if (savedResult != null && moveToDriveFolder != null && onMoveToDrive != null) {
        val body = "Saved to Movies/${com.drivelift.app.data.CLIP_FOLDER} as ${savedResult.name}." +
            (savedResult.note?.let { " $it" } ?: "") +
            " Move to Drive sends it back to $moveToDriveFolder through Transfers."
        AlertDialog(
            onDismissRequest = onCancel,
            title = { Text("Video saved") },
            text = {
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("video-editor-export-saved-dialog"),
                )
            },
            confirmButton = {
                TextButton(onClick = onMoveToDrive, modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-export-move-to-drive")) {
                    Text("Move to Drive")
                }
            },
            dismissButton = {
                TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-export-done")) {
                    Text("Done")
                }
            },
        )
        return
    }
    var selectionOnly by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!exporting) onCancel() },
        title = { Text("Export") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Tiny), modifier = Modifier.testTag("video-editor-export-dialog")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = !selectionOnly, onClick = { selectionOnly = false }, enabled = !exporting, modifier = Modifier.testTag("video-editor-export-whole"))
                    Text("Whole video, ${EditorTime.formatDuration(wholeUs)}", color = MaterialTheme.colorScheme.onSurface)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = selectionOnly,
                        onClick = { selectionOnly = true },
                        enabled = !exporting && selectionUs != null,
                        modifier = Modifier.testTag("video-editor-export-selection"),
                    )
                    Text(
                        selectionUs?.let { "Selected part only, ${EditorTime.formatDuration(it)}" } ?: "Selected part only (set a range or tap a clip first)",
                        color = if (selectionUs != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    if (vaultMode) {
                        "Saved encrypted in the vault. The original video stays as it is."
                    } else if (moveToDriveFolder != null) {
                        "Saved as a new video in Movies/${com.drivelift.app.data.CLIP_FOLDER}. Afterward you can move it back to $moveToDriveFolder through Transfers."
                    } else {
                        "Saved as a new video in Movies/${com.drivelift.app.data.CLIP_FOLDER}. The original video and this draft stay as they are."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("video-editor-export-note"),
                )
                if (exporting) {
                    val fraction = (progress?.div(100f) ?: 0f).coerceIn(0f, 1f)
                    LightFillCard(
                        fraction = fraction,
                        label = if (progress != null) "$progress%" else "...",
                        status = LightFillStatus.RUNNING,
                        compact = true,
                        active = true,
                        indeterminate = progress == null,
                        modifier = Modifier.testTag("video-editor-export-progress"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onExport(selectionOnly) }, enabled = !exporting, modifier = Modifier.testTag("video-editor-export-save")) { Text("Save video") }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("video-editor-export-cancel")) { Text(if (exporting) "Stop" else "Cancel") }
        },
    )
}

/**
 * CapCut-style Export sheet (PR 6): resolution (720p, 1080p, 4K only for 4K source), frame rate
 * (30, 60 only for 60 fps source), estimated size before export, and Phone / Vault / Drive save
 * destination chosen through the shared [MoveDestinationSheet].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EditorExportSheet(
    wholeUs: Long,
    selectionUs: Long?,
    sourceWidth: Int,
    sourceHeight: Int,
    sourceFps: Float,
    exporting: Boolean,
    progress: Int?,
    destinationLabel: String,
    onPickDestination: () -> Unit,
    onExport: (selectionOnly: Boolean, options: ExportOptions) -> Unit,
    onDismiss: () -> Unit,
    onCancelExport: () -> Unit,
) {
    val resolutions = remember(sourceWidth, sourceHeight) {
        EditorExportSpec.availableResolutions(sourceWidth, sourceHeight)
    }
    val frameRates = remember(sourceFps) {
        EditorExportSpec.availableFrameRates(sourceFps)
    }
    var selectionOnly by remember { mutableStateOf(false) }
    var resolution by remember(resolutions) {
        mutableStateOf(resolutions.firstOrNull { it == ExportResolution.P1080 } ?: resolutions.first())
    }
    var fps by remember(frameRates) { mutableStateOf(frameRates.first()) }
    val targetUs = if (selectionOnly && selectionUs != null) selectionUs else wholeUs
    val estBytes = remember(targetUs, resolution, fps) {
        EditorExportSpec.estimatedSizeBytes(targetUs, resolution, fps)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tokens.Edge)
                .padding(bottom = Tokens.Edge)
                .navigationBarsPadding()
                .testTag("video-editor-export-sheet"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Export video", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Text(
                    EditorExportSpec.formatEstimatedSize(estBytes),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_DIGITS),
                    color = GlassPalette.PrimaryCyan,
                    modifier = Modifier.testTag("video-editor-export-estimate"),
                )
            }
            // Scope toggle (whole video vs selection).
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                EditorChip("Whole (${EditorTime.formatDuration(wholeUs)})", "video-editor-export-whole", selected = !selectionOnly) {
                    selectionOnly = false
                }
                if (selectionUs != null) {
                    EditorChip("Part (${EditorTime.formatDuration(selectionUs)})", "video-editor-export-selection", selected = selectionOnly) {
                        selectionOnly = true
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                Text("Resolution", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Small), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    resolutions.forEach { res ->
                        EditorChip(res.label, "video-editor-export-res-${res.label.lowercase()}", selected = resolution == res) {
                            resolution = res
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                Text("Frame rate", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Small), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                    frameRates.forEach { rate ->
                        EditorChip("$rate fps", "video-editor-export-fps-$rate", selected = fps == rate) {
                            fps = rate
                        }
                    }
                }
            }
            // Shared destination picker row (Phone, Vault, or Drive).
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .clip(Tokens.PanelShape)
                    .background(GlassPalette.Well, Tokens.PanelShape)
                    .border(Tokens.Hairline, MaterialTheme.colorScheme.outlineVariant, Tokens.PanelShape)
                    .clickable(enabled = !exporting, onClick = onPickDestination)
                    .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
                    .testTag("video-editor-export-destination"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Save to", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(destinationLabel, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                Text("Change", style = MaterialTheme.typography.labelLarge, color = GlassPalette.PrimaryCyan)
            }
            if (exporting) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (progress != null) "Exporting in background ($progress%)" else "Starting export...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onCancelExport, modifier = Modifier.heightIn(min = Tokens.TouchTarget)) {
                        Text("Stop")
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).heightIn(min = Tokens.TouchTarget).testTag("video-editor-export-hide"),
                ) { Text(if (exporting) "Hide" else "Cancel") }
                FilledTonalButton(
                    onClick = { onExport(selectionOnly, ExportOptions(resolution, fps)) },
                    enabled = !exporting,
                    modifier = Modifier.weight(1f).heightIn(min = Tokens.TouchTarget).testTag("video-editor-export-start"),
                ) { Text("Export") }
            }
        }
    }
}

/** The picture: the shared player's surface, or the test stand-in. */
@Composable
internal fun EditorMonitor(aspect: Float, onTexture: (TextureView) -> Unit, modifier: Modifier = Modifier) {
    val override = LocalVideoSurfaceOverride.current
    Box(modifier, contentAlignment = Alignment.Center) {
        val frame = Modifier.aspectRatio(aspect.coerceIn(0.3f, 3f)).testTag("video-editor-monitor")
        if (override != null) {
            override(frame)
        } else {
            AndroidView(factory = { TextureView(it).also(onTexture) }, modifier = frame)
        }
    }
}

/**
 * Stage 4: the picture layers over the monitor, each drawn from its nearest timeline frame where
 * its scale, position, turn and opacity put it at the playhead. A guide for placing them: the
 * exported video renders every frame.
 */
@Composable
internal fun EditorLayerPreview(
    project: com.drivelift.app.feature.editor.EditorProject,
    thumbs: EditorThumbs,
    aspect: Float,
    modifier: Modifier = Modifier,
    /** While a layer is trimmed: its clip id and the edge frame drawn in its place (Codex P2). */
    edge: Pair<String, androidx.compose.ui.graphics.ImageBitmap>? = null,
) {
    val layers = com.drivelift.app.feature.editor.EditorLayers.layersAt(project, project.playheadUs)
    if (layers.isEmpty()) return
    BoxWithConstraints(modifier.testTag("video-editor-layers"), contentAlignment = Alignment.Center) {
        val a = aspect.coerceIn(0.3f, 3f)
        val frameW = if (maxWidth / maxHeight > a) maxHeight * a else maxWidth
        val frameH = frameW / a
        val density = LocalDensity.current
        for ((clip, t) in layers) {
            val source = clip.sourceAt(project.playheadUs)
            val frame = edge?.takeIf { it.first == clip.id }?.second
                ?: thumbs[clip.mediaId].orEmpty().minByOrNull { kotlin.math.abs(it.first - source) }?.second
            val place = Modifier
                .width(frameW)
                .height(frameH)
                .graphicsLayer {
                    scaleX = t.scale
                    scaleY = t.scale
                    translationX = t.x * with(density) { frameW.toPx() }
                    translationY = t.y * with(density) { frameH.toPx() }
                    rotationZ = t.rotationDeg
                    alpha = t.opacity
                }
            if (frame != null) {
                androidx.compose.runtime.key(clip.id) {
                    val shown = rememberLinearColoredFrame(frame, clip.color)
                    androidx.compose.foundation.Image(shown, contentDescription = "Picture layer", contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = place)
                }
            } else {
                Box(place.background(GlassPalette.Well))
            }
        }
    }
}

/** A name for an exported video: "drive_edit_20261220_143005.mp4" or "_part_" for a selection. */
internal fun editorExportName(sourceName: String, selection: Boolean, nowMs: Long): String {
    val base = sourceName.substringBeforeLast('.').ifBlank { "video" }.replace(Regex("[^A-Za-z0-9._-]"), "_").take(60)
    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date(nowMs))
    return "${base}_${if (selection) "part" else "edit"}_$stamp.mp4"
}

// --- The working editor over the shared player ------------------------------------------------------

/** The main-strip slot (clip or gap stand-in) and the millisecond inside it for [us]. */
internal fun editorLocate(project: com.drivelift.app.feature.editor.EditorProject, us: Long): Pair<Int, Long> =
    com.drivelift.app.feature.editor.EditorPlayback.locate(com.drivelift.app.feature.editor.EditorPlayback.slots(project), us)

/**
 * The real frame start times of a video's picture track, read from the file's index (no
 * decoding), so frame steps land on actual frames even when the timing is irregular. Null when
 * the file does not say.
 */
internal fun readFrameTimes(
    context: android.content.Context,
    uri: android.net.Uri,
    limit: Int = 300_000,
    openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
): LongArray? = runCatching {
    val extractor = android.media.MediaExtractor()
    val dataSource = openMediaDataSource?.invoke()
    try {
        if (dataSource != null) extractor.setDataSource(dataSource) else extractor.setDataSource(context, uri, null)
        val track = (0 until extractor.trackCount).firstOrNull { i ->
            extractor.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true
        } ?: return@runCatching null
        extractor.selectTrack(track)
        val times = ArrayList<Long>()
        var complete = false
        while (times.size < limit) {
            val t = extractor.sampleTime
            if (t < 0) { complete = true; break }
            times.add(t)
            if (!extractor.advance()) { complete = true; break }
        }
        // An index cut short by the limit would make frame steps past its end jump backwards, so
        // a very long video steps by its nominal frame length instead (Codex P2).
        if (!complete) return@runCatching null
        times.sorted().toLongArray().takeIf { it.isNotEmpty() }
    } finally {
        extractor.release()
        dataSource?.close()
    }
}.getOrNull()

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun VideoEditorHost(
    player: androidx.media3.exoplayer.ExoPlayer,
    initial: EditorSession,
    sourceBytes: Long,
    landscape: Boolean,
    exporter: ClipExporter,
    drafts: com.drivelift.app.feature.editor.EditorDraftStore?,
    say: (String) -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
    initialNavState: EditorUiNavState = EditorUiNavState(),
    onSessionSnapshot: ((EditorSession, EditorUiNavState) -> Unit)? = null,
    driveSourceFolder: com.drivelift.app.transfer.Destination? = null,
    onMoveExportedToDrive: ((android.net.Uri, String, Long, com.drivelift.app.transfer.Destination) -> Unit)? = null,
    vaultMode: Boolean = false,
    dataSourceFactory: androidx.media3.datasource.DataSource.Factory? = null,
    openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
    exportTempRoot: java.io.File? = null,
    publishExport: ((java.io.File, String, () -> Boolean, () -> Boolean) -> ClipPublishOutcome)? = null,
    onCompare: (() -> Unit)? = null,
    vm: AppViewModel? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var session by remember { mutableStateOf(initial) }
    var navState by remember { mutableStateOf(initialNavState) }
    var draftsList by remember { mutableStateOf<List<EditorDraftSummary>>(emptyList()) }
    var saved by remember { mutableStateOf(true) }
    var saveFailed by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var aspect by remember { androidx.compose.runtime.mutableFloatStateOf(16f / 9f) }
    var thumbs by remember { mutableStateOf<EditorThumbs>(emptyMap()) }
    var frameTimes by remember { mutableStateOf<Map<String, LongArray>>(emptyMap()) }
    var typing by remember { mutableStateOf(false) }
    var titleDialogOpen by remember { mutableStateOf(false) }
    var editingTitle by remember { mutableStateOf<EditorTitle?>(null) }
    var exportOpen by remember { mutableStateOf(false) }
    var destinationSheetOpen by remember { mutableStateOf(false) }
    var pickingDriveFolder by remember { mutableStateOf(false) }
    var chosenDestination by remember(vaultMode) {
        mutableStateOf<MoveDestinationTarget>(
            if (vaultMode) MoveDestinationTarget.Vault
            else MoveDestinationTarget.PhoneFolder("Movies/DriveLift", "Movies/DriveLift", "external_primary"),
        )
    }
    var localExporting by remember { mutableStateOf(false) }
    // The success tick when an export is saved (shared motion kit).
    val successTick = LocalSuccessTick.current
    val exportManager = remember(context) {
        runCatching { com.drivelift.app.Graph.get(context).editorExportManager }.getOrNull()
    }
    val emptyExportFlow = remember {
        kotlinx.coroutines.flow.MutableStateFlow<com.drivelift.app.feature.editor.ActiveEditorExport?>(null)
    }
    val activeBgExport by (exportManager?.active ?: emptyExportFlow).collectAsState()
    var localProgress by remember { mutableStateOf<Int?>(null) }
    val exporting = localExporting || (activeBgExport?.state == com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity.TransferState.ACTIVE)
    val progress = if (localExporting) localProgress else activeBgExport?.percent
    var isMounted by remember { mutableStateOf(true) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { isMounted = false }
    }
    var cropOpen by remember { mutableStateOf(false) }
    // The monitor's surface, read once when Crop opens so the crop screen shows the real frame.
    var monitorTexture by remember { mutableStateOf<TextureView?>(null) }
    var cropFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    val stepSeconds by (vm?.skipSeconds ?: remember { kotlinx.coroutines.flow.MutableStateFlow(5) }).collectAsState()
    // Asks before Back drops edits that no draft keeps.
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDoubleTapReset by remember { mutableStateOf(false) }
    var showingOriginal by remember { mutableStateOf(false) }
    var twistingDegrees by remember { mutableStateOf<Float?>(null) }
    var gestureTransformSeq by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(gestureTransformSeq) {
        if (gestureTransformSeq > 0) {
            kotlinx.coroutines.delay(250L)
            if (session.pending != null) session = session.commitPreview("Transform")
        }
    }
    var activeFineEditDrag by remember { mutableStateOf(false) }
    var leftPreviewFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    var rightPreviewFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    // Bounded single-transition cache holding the exact decoded boundary frames for dissolve preview.
    var dissolveFrames by remember { mutableStateOf<Pair<String, Pair<ImageBitmap?, ImageBitmap?>>?>(null) }
    var inGap by remember { mutableStateOf(false) }
    var personState by remember { mutableStateOf(EditorPersonUiState()) }
    var personJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { personJob?.cancel() }
    }
    fun handlePersonAction(action: EditorPersonAction) {
        when (action) {
            EditorPersonAction.Cancel -> {
                personJob?.cancel()
                personJob = null
                personState = personState.copy(busy = false, progress = 0f, statusMessage = "Scan cancelled.")
            }
            EditorPersonAction.Clear -> {
                session = session.clearPersonAnalysis()
                personState = personState.copy(statusMessage = null)
            }
            is EditorPersonAction.UpdateSettings -> {
                session = session.updatePersonSettings(action.settings)
            }
            EditorPersonAction.RemoveEmpty -> {
                val before = session.history.current
                session = session.removePartsWithoutPerson()
                val removed = session.history.current !== before
                personState = personState.copy(statusMessage = if (removed) session.message else session.message ?: "Nothing removed.")
                if (removed) session.message?.let(say)
            }
            EditorPersonAction.Analyze -> {
                personJob?.cancel()
                val snapshot = session.history.current
                personState = personState.copy(busy = true, progress = 0f, statusMessage = null)
                personJob = scope.launch {
                    val samples = com.drivelift.app.feature.editor.EditorPersonDetector.analyzeMainTrack(
                        context = context,
                        project = snapshot,
                        openMediaDataSource = if (vaultMode) openMediaDataSource else null,
                        onProgress = { p -> personState = personState.copy(progress = p) },
                    )
                    personJob = null
                    session = session.setPersonAnalysis(samples)
                    val count = session.personEmptyRanges.size
                    personState = personState.copy(
                        busy = false,
                        progress = 0f,
                        statusMessage = if (count == 0) {
                            "Every part has a person visible."
                        } else {
                            "Found $count part(s) without a person. Check the grey ranges on the timeline."
                        },
                    )
                }
            }
        }
    }
    var aiState by remember { mutableStateOf(EditorAiUiState()) }
    var aiJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    androidx.compose.runtime.LaunchedEffect(context) {
        val en = com.drivelift.app.feature.editor.EditorAutoCaptions.checkOnDeviceLanguageSupport(
            context,
            com.drivelift.app.feature.editor.CaptionLanguage.ENGLISH.localeTag,
        )
        val ur = com.drivelift.app.feature.editor.EditorAutoCaptions.checkOnDeviceLanguageSupport(
            context,
            com.drivelift.app.feature.editor.CaptionLanguage.URDU.localeTag,
        )
        aiState = aiState.copy(englishSupport = en, urduSupport = ur)
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { aiJob?.cancel() }
    }
    fun handleAiAction(action: EditorAiAction) {
        when (action) {
            is EditorAiAction.SelectCaptionLanguage -> {
                aiState = aiState.copy(captionLanguage = action.language, statusMessage = null)
            }
            EditorAiAction.Cancel -> {
                aiJob?.cancel()
                aiJob = null
                aiState = aiState.copy(busyTool = null, progress = 0f, statusMessage = "Cancelled.")
            }
            EditorAiAction.GenerateCaptions -> {
                aiJob?.cancel()
                val snapshot = session.history.current
                val lang = aiState.captionLanguage
                aiState = aiState.copy(busyTool = "Auto captions", progress = 0f, statusMessage = null)
                aiJob = scope.launch {
                    val result = com.drivelift.app.feature.editor.EditorAutoCaptions.transcribeOnDevice(
                        context = context,
                        project = snapshot,
                        localeTag = lang.localeTag,
                        vaultMode = vaultMode,
                        openMediaDataSource = if (vaultMode) openMediaDataSource else null,
                        onProgress = { p -> aiState = aiState.copy(progress = p) },
                    )
                    aiJob = null
                    when (result) {
                        is com.drivelift.app.feature.editor.CaptionResult.Ready -> {
                            val outcome = com.drivelift.app.feature.editor.EditorAutoCaptions.applyCaptions(session.history.current, result.segments)
                            session = session.applyOutcome(outcome)
                            val msg = "Added ${result.segments.size} editable captions (Undo to revert)."
                            aiState = aiState.copy(busyTool = null, progress = 0f, statusMessage = msg)
                            say(msg)
                        }
                        is com.drivelift.app.feature.editor.CaptionResult.Unavailable -> {
                            aiState = aiState.copy(busyTool = null, progress = 0f, statusMessage = result.reason)
                        }
                        is com.drivelift.app.feature.editor.CaptionResult.Failed -> {
                            aiState = aiState.copy(busyTool = null, progress = 0f, statusMessage = result.reason)
                        }
                    }
                }
            }
            EditorAiAction.AutoReframe -> {
                val clip = session.activeClip
                val media = clip?.let { session.history.current.mediaById(it.mediaId) }
                if (clip == null || media == null) {
                    aiState = aiState.copy(statusMessage = "Select a clip first.")
                    return
                }
                aiJob?.cancel()
                aiState = aiState.copy(busyTool = "Auto reframe", progress = 0f, statusMessage = null)
                aiJob = scope.launch {
                    val (dims, samples) = com.drivelift.app.feature.editor.EditorAutoReframe.detectFacesForClip(
                        context = context,
                        uri = media.uri,
                        clip = clip,
                        openMediaDataSource = if (vaultMode) openMediaDataSource else null,
                        onProgress = { p -> aiState = aiState.copy(progress = p) },
                    )
                    val keys = com.drivelift.app.feature.editor.EditorAutoReframe.computeReframeKeyframes(samples, dims.first, dims.second)
                    val outcome = com.drivelift.app.feature.editor.EditorAutoReframe.applyReframe(session.history.current, clip.id, keys)
                    session = session.applyOutcome(outcome)
                    val msg = when (outcome) {
                        is com.drivelift.app.feature.editor.EditOutcome.Applied ->
                            "Reframed to 9:16 with ${keys.size} keyframes (Undo to revert)."
                        is com.drivelift.app.feature.editor.EditOutcome.Refused -> outcome.reason
                        com.drivelift.app.feature.editor.EditOutcome.NoChange -> "No framing change needed."
                    }
                    aiJob = null
                    aiState = aiState.copy(busyTool = null, progress = 0f, statusMessage = msg)
                }
            }
            EditorAiAction.CutSilences -> {
                aiJob?.cancel()
                val snapshot = session.history.current
                aiState = aiState.copy(busyTool = "Cut silences", progress = 0f, statusMessage = null)
                aiJob = scope.launch {
                    val silences = com.drivelift.app.feature.editor.EditorSilenceCutter.analyzeSilences(
                        context = context,
                        project = snapshot,
                        openMediaDataSource = if (vaultMode) openMediaDataSource else null,
                        onProgress = { p -> aiState = aiState.copy(progress = p) },
                    )
                    val outcome = com.drivelift.app.feature.editor.EditorSilenceCutter.removeSilentRanges(session.history.current, silences)
                    session = session.applyOutcome(outcome)
                    val msg = when (outcome) {
                        is com.drivelift.app.feature.editor.EditOutcome.Applied ->
                            "Cut ${silences.size} silent pauses (Undo to revert)."
                        is com.drivelift.app.feature.editor.EditOutcome.Refused -> outcome.reason
                        com.drivelift.app.feature.editor.EditOutcome.NoChange -> "No long silences found."
                    }
                    aiJob = null
                    aiState = aiState.copy(busyTool = null, progress = 0f, statusMessage = msg)
                }
            }
        }
    }
    val committed = session.history.current
    val previewProject = session.project
    val activeMainColor = if (showingOriginal) ClipColor.NONE else {
        previewProject.mainAt(previewProject.playheadUs)?.first?.color ?: ClipColor.NONE
    }
    // Apply main-strip color via Media3 RgbMatrix on all API levels (30+) so preview runs in
    // the exact same linear RGB color space as ClipExporter instead of display-encoded sRGB.
    val colorMatrixRef = remember(player) {
        java.util.concurrent.atomic.AtomicReference(EditorLookRender.openGlRgbMatrix(ClipColor.NONE))
    }
    var colorEffectInstalled by remember(player) { mutableStateOf(false) }
    val colorEffect = remember(player) {
        androidx.media3.effect.RgbMatrix { _, _ -> colorMatrixRef.get() }
    }
    colorMatrixRef.set(EditorLookRender.openGlRgbMatrix(activeMainColor))

    // The player plays the main strip: one clipped item per clip, and for a gap left by Lift a
    // muted stand-in shown behind black (stage 3), rebuilt after each edit.
    // The timeline length is a key too: a layer that outlasts the main strip adds stand-ins (Codex P2).
    val slots = remember(committed.mainTrack, committed.media, committed.durationUs) { com.drivelift.app.feature.editor.EditorPlayback.slots(committed) }
    val currentSlots by rememberUpdatedState(slots)
    var isScrubbing by remember(player) { mutableStateOf(false) }
    var pendingLiveSeekUs by remember(player) { mutableStateOf<Long?>(null) }
    var lastScrubSeekMs by remember(player) { androidx.compose.runtime.mutableLongStateOf(0L) }
    var scrubSettleJob by remember(player) { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun seekPlayer(us: Long, livePreview: Boolean = false) {
        val (index, ms) = com.drivelift.app.feature.editor.EditorPlayback.locate(currentSlots, us)
        if (index >= player.mediaItemCount) return
        if (livePreview) {
            pendingLiveSeekUs = us
            scrubSettleJob?.cancel()
            scrubSettleJob = scope.launch {
                kotlinx.coroutines.delay(Tokens.EDITOR_EXACT_SETTLE_MS)
                val finalUs = pendingLiveSeekUs ?: return@launch
                pendingLiveSeekUs = null
                val (settleIndex, settleMs) = com.drivelift.app.feature.editor.EditorPlayback.locate(currentSlots, finalUs)
                if (settleIndex < player.mediaItemCount) {
                    player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                    player.seekTo(settleIndex, settleMs)
                }
            }
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (nowMs - lastScrubSeekMs < Tokens.EDITOR_SCRUB_THROTTLE_MS) return
            lastScrubSeekMs = nowMs
            player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
            player.seekTo(index, ms)
        } else {
            pendingLiveSeekUs = null
            scrubSettleJob?.cancel()
            scrubSettleJob = null
            player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
            player.seekTo(index, ms)
        }
    }

    androidx.compose.runtime.LaunchedEffect(slots) {
        val items = slots.map { slot ->
            androidx.media3.common.MediaItem.Builder()
                .setUri(slot.uri)
                .setMediaId(slot.itemId)
                .setClippingConfiguration(
                    androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(slot.sourceInUs / 1000L)
                        .setEndPositionMs((slot.sourceOutUs + 999L) / 1000L)
                        .build(),
                )
                .build()
        }
        if (items.isEmpty()) return@LaunchedEffect
        if (!colorEffectInstalled) {
            // Stop/reset the shared player before setting effects so Media3 1.8 initializes
            // the effects sink during prepare(), even for initially neutral clips.
            player.stop()
            player.setVideoEffects(listOf(colorEffect))
            colorEffectInstalled = true
        }
        val (index, ms) = com.drivelift.app.feature.editor.EditorPlayback.locate(slots, session.history.current.playheadUs)
        player.setMediaItems(items, index, ms)
        player.prepare()
    }
    var lastRefreshedColor by remember(player) { mutableStateOf(activeMainColor) }
    androidx.compose.runtime.LaunchedEffect(player, activeMainColor) {
        if (activeMainColor == lastRefreshedColor) return@LaunchedEffect
        lastRefreshedColor = activeMainColor
        if (colorEffectInstalled && !player.isPlaying && player.mediaItemCount > 0) {
            // Media3 1.8 ignores a same-position seek in STATE_READY; stop/seek/prepare forces
            // the current paused frame through RgbMatrix with the updated linear-RGB matrix.
            val idx = player.currentMediaItemIndex
            val pos = player.currentPosition
            player.stop()
            player.seekTo(idx, pos)
            player.prepare()
        }
    }
    // While it plays, the playhead follows the player; a gap's stand-in is silent and hidden.
    // The host (DriveVideo.kt openEditor/exitEditor) owns saving and restoring playback speed.
    val volumeOnOpen = remember(player) { player.volume }
    fun applyGap(itemId: String?) {
        val gap = itemId?.startsWith(com.drivelift.app.feature.editor.EditorSlot.GAP_PREFIX) == true
        if (gap != inGap) inGap = gap
        val wanted = if (gap) 0f else volumeOnOpen
        if (player.volume != wanted) player.volume = wanted
    }
    fun applySlotSpeed(itemId: String?) {
        val slot = slots.firstOrNull { it.itemId == itemId }
        // A speed ramp (stage 5c) changes speed inside the slot, so the player's place picks the step.
        val wanted = if (slot == null || slot.isGap) 1f else slot.speedAt(player.currentPosition) / 100f
        if (player.playbackParameters.speed != wanted) player.setPlaybackSpeed(wanted)
    }
    androidx.compose.runtime.DisposableEffect(player) {
        onDispose {
            player.volume = volumeOnOpen
            // DriveVideo.exitEditor() owns stopping the player and clearing video effects.
            colorMatrixRef.set(EditorLookRender.openGlRgbMatrix(ClipColor.NONE))
        }
    }
    androidx.compose.runtime.LaunchedEffect(player, slots) {
        while (true) {
            playing = player.isPlaying
            val itemId = player.currentMediaItem?.mediaId
            // The transition callback does this at once; this keeps it right if one was missed.
            applyGap(itemId)
            applySlotSpeed(itemId)
            if (player.isPlaying && !isScrubbing) {
                com.drivelift.app.feature.editor.EditorPlayback.sequenceTime(slots, itemId, player.currentPosition)?.let {
                    session = session.seek(it)
                }
            }
            kotlinx.coroutines.delay(Tokens.Motion.EDITOR_POSITION_REFRESH.toLong())
        }
    }
    androidx.compose.runtime.DisposableEffect(player) {
        val listener = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val nextAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    aspect = nextAspect
                    val mediaId = session.history.current.mainAt(session.history.current.playheadUs)?.first?.mediaId
                        ?: session.history.current.mainTrack.clips.firstOrNull()?.mediaId
                    if (mediaId != null) session = session.updateMediaAspect(mediaId, nextAspect)
                }
            }

            // Codex P2: hide and mute a gap's stand-in the moment it starts, and undo that the
            // moment a clip starts, on every transition (playing on, a seek, a new playlist).
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                applyGap(mediaItem?.mediaId)
                applySlotSpeed(mediaItem?.mediaId)
            }
        }
        player.addListener(listener)
        player.videoSize.takeIf { it.width > 0 && it.height > 0 }?.let {
            val nextAspect = it.width * it.pixelWidthHeightRatio / it.height
            aspect = nextAspect
            val mediaId = session.history.current.mainAt(session.history.current.playheadUs)?.first?.mediaId
                ?: session.history.current.mainTrack.clips.firstOrNull()?.mediaId
            if (mediaId != null) session = session.updateMediaAspect(mediaId, nextAspect)
        }
        onDispose { player.removeListener(listener) }
    }
    // Draft: saved after every committed edit; the last good one is kept beside it. Keyed on the
    // edit itself, not the playhead, so playing a preview never holds a save back (Codex P1).
    // Disabled entirely in vault mode.
    val editKey = committed.copy(playheadUs = 0L, selectedClipIds = emptySet(), mark = null)
    androidx.compose.runtime.LaunchedEffect(editKey, vaultMode, drafts) {
        if (drafts == null) {
            saved = true
            saveFailed = false
            return@LaunchedEffect
        }
        saved = false
        saveFailed = false
        kotlinx.coroutines.delay(Tokens.Motion.EDITOR_SAVE_DELAY.toLong())
        // "Draft saved" shows only after a write that worked; a failed write (storage full) says so
        // and keeps trying until it works or the next edit replaces it (Codex P2).
        while (true) {
            val latest = session.history.current
            val stamp = EditorDraftStore.nextStamp()
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.save(latest, stamp) }
            if (ok) break
            saveFailed = true
            kotlinx.coroutines.delay(Tokens.Motion.EDITOR_SAVE_RETRY.toLong())
        }
        saveFailed = false
        saved = true
    }
    // Leaving the editor in any way (Done, a rotation, the app closing) saves where it stood.
    val latestProject by rememberUpdatedState(committed)
    val latestSession by rememberUpdatedState(session)
    val latestNav by rememberUpdatedState(navState)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.LaunchedEffect(session, navState) {
        onSessionSnapshot?.invoke(session, navState)
    }
    androidx.compose.runtime.DisposableEffect(lifecycleOwner, drafts, vaultMode) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE || event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                onSessionSnapshot?.invoke(latestSession, latestNav)
                if (drafts != null) {
                    val last = latestProject
                    val stamp = EditorDraftStore.nextStamp()
                    Thread { drafts.save(last, stamp) }.start()
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (drafts != null) {
                val last = latestProject
                val stamp = EditorDraftStore.nextStamp()
                Thread { drafts.save(last, stamp) }.start()
            }
        }
    }
    // Frames for the timeline and the real frame times, read once per source, off the main thread.
    val mediaKey = committed.media.map { it.id to it.uri }
    androidx.compose.runtime.LaunchedEffect(mediaKey, openMediaDataSource) {
        for (m in session.history.current.media) {
            if (thumbs.containsKey(m.id)) continue
            val uri = android.net.Uri.parse(m.uri)
            val frames = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                readEditorThumbs(context, uri, m.durationUs, openMediaDataSource = openMediaDataSource)
            }
            thumbs = thumbs + (m.id to frames)
            val times = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                readFrameTimes(context, uri, openMediaDataSource = openMediaDataSource)
            }
            if (times != null) frameTimes = frameTimes + (m.id to times)
        }
    }
    // While dragging in Trim, Roll, Slip, or Slide mode, decode both In and Out (or cut-neighbour) frames.
    val finePreviewTargets = if (activeFineEditDrag) session.fineEditPreviewFrames() else null
    val finePreviewKey = finePreviewTargets?.let {
        "${it.leftClip.mediaId}@${it.leftSourceUs}|${it.rightClip.mediaId}@${it.rightSourceUs}"
    }
    androidx.compose.runtime.LaunchedEffect(finePreviewKey, openMediaDataSource) {
        val targets = finePreviewTargets
        if (targets == null) {
            leftPreviewFrame = null
            rightPreviewFrame = null
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(Tokens.Motion.EDITOR_PREVIEW_DELAY.toLong())
        val leftUri = session.project.mediaById(targets.leftClip.mediaId)?.uri?.let(android.net.Uri::parse)
        val rightUri = session.project.mediaById(targets.rightClip.mediaId)?.uri?.let(android.net.Uri::parse)
        leftPreviewFrame = leftUri?.let {
            decodeSourceFrame(context, it, targets.leftSourceUs / 1000L, openMediaDataSource)?.asImageBitmap()
        }
        rightPreviewFrame = rightUri?.let {
            decodeSourceFrame(context, it, targets.rightSourceUs / 1000L, openMediaDataSource)?.asImageBitmap()
        }
    }
    // Decode and cache the actual outgoing/incoming boundary frames for an active dissolve,
    // matching ClipExporter.scaledFrameWithColor instead of picking from the 24 timeline thumbnails.
    val activeDissolve = EditorLooks.dissolveAt(previewProject, previewProject.playheadUs)
    val dissolveLeftClip = activeDissolve?.let { previewProject.clip(it.first.leftClipId) }
    val dissolveRightClip = activeDissolve?.let { previewProject.clip(it.first.rightClipId) }
    val dissolveLeftUri = dissolveLeftClip?.let { previewProject.mediaById(it.mediaId)?.uri }
    val dissolveRightUri = dissolveRightClip?.let { previewProject.mediaById(it.mediaId)?.uri }
    val dissolveLeftSourceUs = dissolveLeftClip?.let { (it.sourceOutUs - 1L).coerceAtLeast(it.sourceInUs) }
    val dissolveRightSourceUs = dissolveRightClip?.sourceInUs
    val dissolveKey = if (
        activeDissolve != null &&
        dissolveLeftUri != null && dissolveRightUri != null &&
        dissolveLeftSourceUs != null && dissolveRightSourceUs != null
    ) {
        "$dissolveLeftUri@$dissolveLeftSourceUs|$dissolveRightUri@$dissolveRightSourceUs"
    } else {
        null
    }
    androidx.compose.runtime.LaunchedEffect(dissolveKey) {
        if (dissolveKey == null || dissolveLeftUri == null || dissolveRightUri == null ||
            dissolveLeftSourceUs == null || dissolveRightSourceUs == null
        ) {
            dissolveFrames = null
            return@LaunchedEffect
        }
        if (dissolveFrames?.first == dissolveKey) return@LaunchedEffect
        val left = decodeSourceFrame(context, android.net.Uri.parse(dissolveLeftUri), dissolveLeftSourceUs / 1000L, openMediaDataSource)?.asImageBitmap()
        val right = decodeSourceFrame(context, android.net.Uri.parse(dissolveRightUri), dissolveRightSourceUs / 1000L, openMediaDataSource)?.asImageBitmap()
        dissolveFrames = dissolveKey to (left to right)
    }
    androidx.compose.runtime.LaunchedEffect(localExporting) {
        while (localExporting) {
            localProgress = exporter.progress()
            kotlinx.coroutines.delay(Tokens.Motion.VIDEO_POSITION_REFRESH.toLong())
        }
    }

    fun clipFrameTimes(): LongArray? = session.selectedClip?.let { frameTimes[it.mediaId] }

    fun stepFrame(forward: Boolean) {
        player.pause()
        val p = session.history.current
        // At the very end no clip holds the playhead (clip ends are open), so Back a frame starts
        // from the end of the last clip (Codex P2).
        val at = p.mainAt(p.playheadUs) ?: if (!forward && p.playheadUs >= p.durationUs) {
            p.mainTrack.clips.maxByOrNull { it.endUs }?.let { it to it.sourceOutUs }
        } else {
            null
        }
        val target = if (at == null) {
            // A gap left by Lift has no frames of its own: step through it by the video's frame
            // length, so the buttons never stick there (Codex P2).
            val frameUs = p.media.firstOrNull()?.frameUs ?: com.drivelift.app.feature.editor.EditorMedia.DEFAULT_FRAME_US
            (p.playheadUs + if (forward) frameUs else -frameUs).coerceIn(0L, p.durationUs)
        } else {
            val (clip, sourceUs) = at
            val media = p.mediaById(clip.mediaId)
            val next = EditorTime.stepFrames(
                sourceUs, if (forward) 1 else -1, media?.frameUs ?: com.drivelift.app.feature.editor.EditorMedia.DEFAULT_FRAME_US,
                0L, media?.durationUs ?: clip.sourceOutUs, frameTimes[clip.mediaId],
            )
            when {
                // A frame index that has run out returns the same time; go on to the next clip
                // rather than stay stuck in this one (Codex P2).
                forward && next <= sourceUs -> clip.endUs
                !forward && next >= sourceUs -> (clip.startUs - 1L).coerceAtLeast(0L)
                next >= clip.sourceOutUs -> clip.endUs
                next < clip.sourceInUs -> (clip.startUs - 1L).coerceAtLeast(0L)
                else -> clip.sequenceAt(next)
            }
        }
        session = session.seek(target)
        seekPlayer(session.project.playheadUs)
    }

    fun export(selectionOnly: Boolean, options: ExportOptions = ExportOptions()) {
        val pieces = session.exportPieces(selectionOnly)
        if (pieces == null) {
            session = session.copy(message = "Set a range or tap a clip to export a part.")
            return
        }
        val layers = session.exportLayerPlan(selectionOnly)
        val renderPieces = layers?.main ?: pieces
        val expectedMs = maxOf(renderPieces.sumOf { it.durationUs }, layers?.project?.durationUs ?: 0L) / 1000L
        val sourceMs = session.project.media.firstOrNull()?.durationUs?.div(1000L) ?: 0L
        val tempRoot = exportTempRoot ?: java.io.File(context.cacheDir, "clips")
        val statDir = tempRoot.takeIf { it.exists() }
            ?: tempRoot.parentFile?.takeIf { it.exists() }
            ?: if (vaultMode) context.noBackupFilesDir else context.cacheDir
        val free = runCatching { android.os.StatFs(statDir.path).availableBytes }.getOrDefault(0L)
        if (!clipFits(free, sourceBytes, sourceMs, ClipRange(0L, expectedMs.coerceAtLeast(1L)))) {
            session = session.copy(message = "There is not enough free space on the phone for this video.")
            return
        }
        val name = editorExportName(session.project.name, selectionOnly, System.currentTimeMillis())
        val estBytes = EditorExportSpec.estimatedSizeBytes(expectedMs * 1000L, options.resolution, options.fps)
        val target = chosenDestination
        val exportToVault = vaultMode || target == MoveDestinationTarget.Vault
        val vaultPublisher = publishExport ?: if (target == MoveDestinationTarget.Vault) {
            { file: java.io.File, outName: String, isCancelled: () -> Boolean, beforeCommit: () -> Boolean ->
                if (isCancelled() || !beforeCommit()) {
                    ClipPublishOutcome.Failed("cancelled")
                } else {
                    var targetSink: com.drivelift.app.feature.savelink.SaveTarget? = null
                    runCatching {
                        val sink = com.drivelift.app.Graph.get(context).vaultSaveSink(context)
                        val created = sink.create(com.drivelift.app.feature.savelink.MediaKind.VIDEO, outName, "video/mp4")
                            ?: return@runCatching ClipPublishOutcome.Failed("Vault save failed")
                        targetSink = created
                        val outStream = created.open()
                            ?: run {
                                created.discard()
                                return@runCatching ClipPublishOutcome.Failed("Vault save failed")
                            }
                        outStream.use { dest -> file.inputStream().use { src -> src.copyTo(dest) } }
                        if (isCancelled()) {
                            created.discard()
                            return@runCatching ClipPublishOutcome.Failed("cancelled")
                        }
                        created.finish()
                        ClipPublishOutcome.Saved(uri = null, sizeBytes = file.length())
                    }.getOrElse { e ->
                        runCatching { targetSink?.discard() }
                        ClipPublishOutcome.Failed(e.message ?: "Vault save failed")
                    }
                }
            }
        } else {
            null
        }
        val phonePublisher: ((java.io.File, String, () -> Boolean, () -> Boolean) -> ClipPublishOutcome)? =
            if (!exportToVault && target is MoveDestinationTarget.PhoneFolder && target.path != "Movies/DriveLift") {
                { file: java.io.File, outName: String, isCancelled: () -> Boolean, beforeCommit: () -> Boolean ->
                    if (isCancelled() || !beforeCommit()) {
                        ClipPublishOutcome.Failed("cancelled")
                    } else {
                        val resolver = context.contentResolver
                        var pendingUri: android.net.Uri? = null
                        runCatching {
                            val uri = com.drivelift.app.feature.savelink.SaveLinkSink.create(
                                resolver = resolver,
                                kind = com.drivelift.app.feature.savelink.MediaKind.VIDEO,
                                name = outName,
                                mime = "video/mp4",
                                relativePath = target.path,
                            ) ?: return@runCatching ClipPublishOutcome.Failed("Could not create file in ${target.name}")
                            pendingUri = uri
                            val outStream = resolver.openOutputStream(uri)
                                ?: run {
                                    com.drivelift.app.feature.savelink.SaveLinkSink.discard(resolver, uri)
                                    return@runCatching ClipPublishOutcome.Failed("Could not write to ${target.name}")
                                }
                            outStream.use { dest -> file.inputStream().use { src -> src.copyTo(dest) } }
                            if (isCancelled()) {
                                com.drivelift.app.feature.savelink.SaveLinkSink.discard(resolver, uri)
                                return@runCatching ClipPublishOutcome.Failed("cancelled")
                            }
                            com.drivelift.app.feature.savelink.SaveLinkSink.finish(resolver, uri)
                            ClipPublishOutcome.Saved(uri = uri, sizeBytes = file.length())
                        }.getOrElse { e ->
                            pendingUri?.let { com.drivelift.app.feature.savelink.SaveLinkSink.discard(resolver, it) }
                            ClipPublishOutcome.Failed(e.message ?: "Could not save to ${target.name}")
                        }
                    }
                }
            } else {
                null
            }
        val chosenPublisher = if (exportToVault) vaultPublisher else phonePublisher
        val onDone: (ClipResult) -> Unit = { result ->
            localExporting = false
            if (result is ClipResult.Saved) successTick?.show("Exported")
            if (result is ClipResult.Saved && result.uri != null && target is MoveDestinationTarget.DriveFolder && onMoveExportedToDrive != null) {
                onMoveExportedToDrive(result.uri, result.name, result.sizeBytes, target.destination)
            }
            val text = when (result) {
                is ClipResult.Saved -> when {
                    exportToVault -> "Saved to the vault as ${result.name}." + (result.note?.let { " $it" } ?: "")
                    target is MoveDestinationTarget.DriveFolder -> "Exported ${result.name}; uploading to ${target.destination.label}."
                    target is MoveDestinationTarget.PhoneFolder -> "Saved to ${target.path} as ${result.name}." + (result.note?.let { " $it" } ?: "")
                    else -> "Saved to Movies/${com.drivelift.app.data.CLIP_FOLDER} as ${result.name}." + (result.note?.let { " $it" } ?: "")
                }
                is ClipResult.Failed -> "The video was not saved: ${result.reason}."
                ClipResult.Cancelled -> null
            }
            if (text != null) {
                if (isMounted) session = session.copy(message = text)
                say(text)
            }
        }
        player.pause()
        // Close sheet so export runs seamlessly in background with live island pill progress.
        exportOpen = false
        val startedInAppScope = exportManager?.startExport(
            pieces = renderPieces,
            name = name,
            estimatedBytes = estBytes,
            layers = layers,
            dataSourceFactory = if (vaultMode) dataSourceFactory else null,
            openMediaDataSource = if (vaultMode) openMediaDataSource else null,
            tempRoot = tempRoot,
            publishTo = chosenPublisher,
            exportOptions = options,
            onComplete = onDone,
        ) == true
        if (!startedInAppScope) {
            if (exportManager?.active?.value?.state == com.drivelift.app.feature.cockpit.activities.CockpitLiveActivity.TransferState.ACTIVE) {
                session = session.copy(message = "Another export is already running.")
                return
            }
            localExporting = true
            localProgress = null
            exporter.startPieces(
                pieces = renderPieces,
                name = name,
                layers = layers,
                dataSourceFactory = if (vaultMode) dataSourceFactory else null,
                openMediaDataSource = if (vaultMode) openMediaDataSource else null,
                tempRoot = tempRoot,
                publishTo = chosenPublisher,
                exportOptions = options,
                onDone = onDone,
            )
        }
    }

    fun act(action: EditorAction) {
        when (action) {
            EditorAction.Back -> {
                player.pause()
                // Edits that no draft keeps are never dropped without asking (owner report,
                // 23 December 2026 PKT: Back closed a vault edit and lost it).
                if ((drafts == null || saveFailed) && session.history.canUndo && !confirmLeave) {
                    confirmLeave = true
                    return
                }
                confirmLeave = false
                if (drafts != null) {
                    val last = session.history.current
                    val stamp = EditorDraftStore.nextStamp()
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { drafts.save(last, stamp) }
                }
                onExit()
            }
            EditorAction.Export -> exportOpen = true
            EditorAction.PlayPause -> {
                if (player.isPlaying) {
                    player.pause()
                } else {
                    // Codex P2: a preview that played to its end starts again from the beginning.
                    if (player.playbackState == androidx.media3.common.Player.STATE_ENDED || session.project.playheadUs >= session.project.durationUs) {
                        session = session.seek(0L)
                        seekPlayer(0L)
                    }
                    player.play()
                }
            }
            is EditorAction.Frame -> stepFrame(action.forward)
            EditorAction.OpenCrop -> {
                player.pause()
                cropFrame = runCatching { monitorTexture?.bitmap?.asImageBitmap() }.getOrNull()
                    ?: session.activeClip?.let { clip ->
                        val source = clip.sourceAt(session.project.playheadUs.coerceIn(clip.startUs, clip.endUs - 1))
                        thumbs[clip.mediaId].orEmpty().minByOrNull { kotlin.math.abs(it.first - source) }?.second
                    }
                cropOpen = true
            }
            EditorAction.OpenDrafts -> {
                if (!vaultMode && drafts != null) {
                    scope.launch {
                        draftsList = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.listAll() }
                    }
                }
            }
            is EditorAction.OpenTitle -> {
                editingTitle = action.title
                titleDialogOpen = true
            }
            EditorAction.Compare -> {
                player.pause()
                if (!vaultMode && drafts != null) {
                    val last = session.history.current
                    val stamp = EditorDraftStore.nextStamp()
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) { drafts.save(last, stamp) }
                }
                onCompare?.invoke()
            }
            EditorAction.TypeTime -> {
                val ready = if (!session.hasActiveRange && session.tool != EditorTool.TRIM) {
                    session.chooseTool(EditorTool.TRIM)
                } else {
                    session
                }
                if (ready.handleTime() != null) {
                    session = ready
                    typing = true
                } else {
                    session = session.copy(message = "Tap a clip or set a range first.")
                }
            }
            EditorAction.BeginScrub -> {
                isScrubbing = true
                player.pause()
                scrubSettleJob?.cancel()
                scrubSettleJob = null
                pendingLiveSeekUs = null
            }
            is EditorAction.EndScrub -> {
                isScrubbing = false
                player.pause()
                session = session.on(action, clipFrameTimes(), frameTimes)
                seekPlayer(session.project.playheadUs, livePreview = false)
            }
            else -> {
                // Codex P2: a marker jump moves the player too, like any other seek.
                val moves = action is EditorAction.Seek || action is EditorAction.SeekBy || action is EditorAction.SelectAt ||
                    action is EditorAction.JumpMarker || action is EditorAction.JumpKeyframe || action is EditorAction.SelectKeyframe ||
                    (action is EditorAction.SelectTitle && action.id != null)
                if (moves) player.pause()
                session = session.on(action, clipFrameTimes(), frameTimes)
                when {
                    action is EditorAction.SeekBy || action is EditorAction.Seek ->
                        seekPlayer(session.project.playheadUs, livePreview = true)
                    moves -> seekPlayer(session.project.playheadUs, livePreview = false)
                    action is EditorAction.DragClipTrim || action is EditorAction.DragFineEdit -> {
                        activeFineEditDrag = true
                        session.pending?.let { p ->
                            val targetId = if (action is EditorAction.DragClipTrim) action.clipId else (action as EditorAction.DragFineEdit).clipId
                            val targetHandle = if (action is EditorAction.DragClipTrim) action.handle else (action as EditorAction.DragFineEdit).handle
                            p.clip(targetId)?.let { c ->
                                val edgeSeq = if (targetHandle == EditorHandle.IN) c.startUs else (c.endUs - 1L).coerceAtLeast(c.startUs)
                                val (idx, ms) = com.drivelift.app.feature.editor.EditorPlayback.locate(
                                    com.drivelift.app.feature.editor.EditorPlayback.slots(p),
                                    edgeSeq,
                                )
                                if (idx < player.mediaItemCount) {
                                    player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                                    player.seekTo(idx, ms)
                                }
                            }
                        }
                    }
                    action is EditorAction.ReleaseHandle || action == EditorAction.CancelPreview -> {
                        activeFineEditDrag = false
                        seekPlayer(session.project.playheadUs, livePreview = false)
                    }
                    // Dragging a range edge shows the frame there.
                    // Codex P2: at the edge as it was set, after any snap, so the picture matches the range.
                    action is EditorAction.DragHandle && session.hasActiveRange ->
                        session.project.mark?.let { seekPlayer(if (action.handle == EditorHandle.IN) it.startUs else it.endUs, livePreview = true) }
                    action is EditorAction.MarkHere -> Unit
                }
            }
        }
    }

    androidx.activity.compose.BackHandler { act(EditorAction.Back) }
    VideoEditorWorkspace(
        session = session,
        title = session.project.name,
        saved = saved,
        saveFailed = saveFailed,
        playing = playing,
        landscape = landscape,
        thumbs = thumbs,
        monitor = { m ->
            val currentSession by rememberUpdatedState(session)
            val haptic = LocalHapticFeedback.current
            Box(
                m
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                val clip = currentSession.activeClip ?: return@detectTapGestures
                                if (clip.hasKeyframes) {
                                    confirmDoubleTapReset = true
                                } else if (!clip.transform.isNone) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    act(EditorAction.ResetPicture)
                                }
                            },
                            onPress = {
                                var held = false
                                val timer = scope.launch {
                                    kotlinx.coroutines.delay(viewConfiguration.longPressTimeoutMillis)
                                    held = true
                                    showingOriginal = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                                tryAwaitRelease()
                                timer.cancel()
                                if (held) showingOriginal = false
                            },
                        )
                    }
                    .pointerInput(Unit) {
                        // One gesture works from the picture as it was when the fingers went down,
                        // so dragging after a zoom moves the picture with the finger and never
                        // makes it shrink or drift (owner report, 23 December 2026 PKT). The main
                        // video always fills the frame; see EditorLayers.coverFrame.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            var base: ClipTransform? = null
                            var lastRotDeg = 0f
                            var panTotal = Offset.Zero
                            var zoomTotal = 1f
                            var turnTotal = 0f
                            var moving = false
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.any { it.isConsumed }) break
                                val zoom = event.calculateZoom()
                                val pan = event.calculatePan()
                                val turn = event.calculateRotation()
                                panTotal += pan
                                zoomTotal *= zoom
                                turnTotal += turn
                                if (!moving) {
                                    val span = event.calculateCentroidSize(useCurrent = false)
                                    moving = panTotal.getDistance() > viewConfiguration.touchSlop ||
                                        kotlin.math.abs(1f - zoomTotal) * span > viewConfiguration.touchSlop ||
                                        kotlin.math.abs(turnTotal) > 1.5f
                                }
                                if (moving) {
                                    val clip = currentSession.activeClip ?: break
                                    if (base == null) {
                                        base = com.drivelift.app.feature.editor.EditorLayers.transformAt(clip, currentSession.project.playheadUs)
                                        lastRotDeg = base!!.rotationDeg
                                    }
                                    val start = base!!
                                    val isMain = currentSession.project.trackOf(clip.id)?.kind == TrackKind.MAIN
                                    val clipSrcAspect = currentSession.project.mediaById(clip.mediaId)?.aspect?.takeIf { it.isFinite() && it > 0.05f } ?: aspect
                                    val outAspect = if (showingOriginal) aspect else currentSession.project.outputAspect(aspect)
                                    val frameW = if (outAspect > size.width.toFloat() / size.height.coerceAtLeast(1)) size.width.toFloat() else size.height * outAspect
                                    val frameH = frameW / outAspect
                                    val roundedTurn = EditorDetents.roundTenth(start.rotationDeg + turnTotal)
                                    val (rotSnapped, entered) = EditorDetents.rotation(roundedTurn, lastRotDeg)
                                    lastRotDeg = rotSnapped
                                    if (kotlin.math.abs(turnTotal) > 0.5f) twistingDegrees = rotSnapped
                                    if (entered) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val rawNext = start.copy(
                                        scale = (start.scale * zoomTotal).coerceIn(ClipTransform.MIN_SCALE, ClipTransform.MAX_SCALE),
                                        x = start.x + panTotal.x / frameW.coerceAtLeast(1f),
                                        y = start.y + panTotal.y / frameH.coerceAtLeast(1f),
                                        rotationDeg = rotSnapped,
                                    )
                                    val next = if (isMain) {
                                        com.drivelift.app.feature.editor.EditorLayers.coverFrame(rawNext, clip.crop, outAspect, clipSrcAspect)
                                    } else {
                                        com.drivelift.app.feature.editor.EditorLayers.clamp(rawNext)
                                    }
                                    act(EditorAction.PreviewTransform(next))
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                            twistingDegrees = null
                            if (base != null) gestureTransformSeq++
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val outputAspect = if (showingOriginal) aspect else previewProject.outputAspect(aspect)
                Box(
                Modifier.aspectRatio(outputAspect.coerceIn(0.3f, 3f)).clipToBounds().testTag("video-editor-output-frame"),
                contentAlignment = Alignment.Center,
            ) {
                // The main strip's own picture settings at the playhead (bypassed while holding Original).
                val mainClipAt = previewProject.mainAt(previewProject.playheadUs)?.first
                val mainSrcAspect = mainClipAt?.let { previewProject.mediaById(it.mediaId)?.aspect }?.takeIf { it.isFinite() && it > 0.05f } ?: aspect
                val mainCrop = if (showingOriginal) ClipCrop.NONE else (mainClipAt?.crop ?: ClipCrop.NONE)
                val mainPicture = if (showingOriginal) {
                    com.drivelift.app.feature.editor.ClipTransform.NONE
                } else {
                    mainClipAt?.let {
                        com.drivelift.app.feature.editor.EditorLayers.coverFrame(
                            com.drivelift.app.feature.editor.EditorLayers.transformAt(it, previewProject.playheadUs),
                            it.crop,
                            outputAspect,
                            mainSrcAspect,
                        )
                    } ?: com.drivelift.app.feature.editor.ClipTransform.NONE
                }
                EditorMonitor(
                    mainSrcAspect,
                    onTexture = {
                        monitorTexture = it
                        player.setVideoTextureView(it)
                    },
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        val placement = com.drivelift.app.feature.editor.EditorCropMath.previewPlacement(
                            outWidthPx = size.width,
                            outHeightPx = size.height,
                            srcAspect = mainSrcAspect,
                            crop = mainCrop,
                            transform = mainPicture,
                        )
                        scaleX = placement.scale
                        scaleY = placement.scale
                        translationX = placement.translationXPx
                        translationY = placement.translationYPx
                        rotationZ = placement.rotationDeg
                        alpha = placement.alpha
                    },
                )
                // A gap on the main strip is black under the layers, never over them (Codex P2).
                if (inGap) {
                    Box(Modifier.fillMaxSize().background(GlassPalette.OledBlack).testTag("video-editor-gap"))
                }
                // Stage 5: dissolve preview across cuts using exact boundary frames and export alpha math.
                activeDissolve?.let { (_, progress) ->
                    val leftClip = dissolveLeftClip
                    val rightClip = dissolveRightClip
                    if (leftClip != null && rightClip != null) {
                        val beforeCut = committed.playheadUs < leftClip.endUs
                        val blendClip = if (beforeCut) rightClip else leftClip
                        val targetTimeline = if (beforeCut) rightClip.startUs else (leftClip.endUs - 1L).coerceAtLeast(leftClip.startUs)
                        val blendSrcAspect = previewProject.mediaById(blendClip.mediaId)?.aspect?.takeIf { it.isFinite() && it > 0.05f } ?: aspect
                        val blendLook = com.drivelift.app.feature.editor.EditorLayers.coverFrame(
                            com.drivelift.app.feature.editor.EditorLayers.transformAt(blendClip, targetTimeline),
                            blendClip.crop,
                            outputAspect,
                            blendSrcAspect,
                        )
                        val cachedPair = dissolveFrames?.takeIf { it.first == dissolveKey }?.second
                        val blendFrame = if (beforeCut) cachedPair?.second else cachedPair?.first
                        val blendAlpha = if (beforeCut) progress else 1f - progress
                        if (blendFrame != null) {
                            val shownBlend = rememberLinearColoredFrame(blendFrame, blendClip.color)
                            androidx.compose.foundation.Image(
                                shownBlend,
                                contentDescription = "Dissolve preview",
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                modifier = Modifier.fillMaxSize().graphicsLayer {
                                    val placement = com.drivelift.app.feature.editor.EditorCropMath.previewPlacement(
                                        outWidthPx = size.width,
                                        outHeightPx = size.height,
                                        srcAspect = blendSrcAspect,
                                        crop = blendClip.crop,
                                        transform = blendLook,
                                    )
                                    scaleX = placement.scale
                                    scaleY = placement.scale
                                    translationX = placement.translationXPx
                                    translationY = placement.translationYPx
                                    rotationZ = placement.rotationDeg
                                    alpha = (placement.alpha * blendAlpha).coerceIn(0f, 1f)
                                }.testTag("video-editor-dissolve-preview"),
                            )
                        }
                    }
                }
                EditorLayerPreview(session.project, thumbs, outputAspect, Modifier.fillMaxSize(), edge = null)
                finePreviewTargets?.let { targets ->
                    EditorDualEdgeFrames(
                        leftLabel = targets.leftLabel,
                        leftTimeUs = targets.leftSourceUs,
                        leftFrame = leftPreviewFrame,
                        rightLabel = targets.rightLabel,
                        rightTimeUs = targets.rightSourceUs,
                        rightFrame = rightPreviewFrame,
                    )
                }
                // Stage 5: bilingual titles drawn with the exact same renderer used by export.
                val activeTitles = EditorLooks.titlesAt(committed, committed.playheadUs)
                if (activeTitles.isNotEmpty()) {
                    val textArgb = GlassPalette.HudGaugeTextPrimary.toArgb()
                    val bgArgb = GlassPalette.OledBlack.copy(alpha = 0.72f).toArgb()
                    BoxWithConstraints(Modifier.fillMaxSize().testTag("video-editor-title-preview")) {
                        val density = LocalDensity.current
                        val pxW = with(density) { maxWidth.toPx() }.roundToInt().coerceAtLeast(1)
                        val pxH = with(density) { maxHeight.toPx() }.roundToInt().coerceAtLeast(1)
                        val titleBitmap = remember(activeTitles, pxW, pxH, textArgb, bgArgb) {
                            EditorLookRender.renderTitleBitmap(activeTitles, pxW, pxH, textArgb, bgArgb).asImageBitmap()
                        }
                        androidx.compose.foundation.Image(
                            titleBitmap,
                            contentDescription = "Title preview",
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (showingOriginal) {
                    Text(
                        "Original",
                        style = MaterialTheme.typography.labelMedium,
                        color = GlassPalette.HudGaugeTextPrimary,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = Tokens.Small)
                            .background(GlassPalette.OledBlack.copy(alpha = 0.78f), Tokens.PillShape)
                            .padding(horizontal = Tokens.Medium, vertical = Tokens.Tiny)
                            .testTag("video-editor-original-badge"),
                    )
                } else {
                    twistingDegrees?.let { deg ->
                        EditorRotationReadoutBadge(
                            degrees = deg,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = Tokens.Small),
                        )
                    }
                }
            }
            }
        },
        onAction = ::act,
        modifier = modifier,
        stepSeconds = stepSeconds,
        onStepSecondsChange = vm?.let { v -> { sec: Int -> v.setSkipSeconds(sec) } },
        vaultMode = vaultMode,
        vaultDrafts = vaultMode && drafts != null,
        canCompare = !vaultMode && onCompare != null,
        aiState = aiState,
        onAiAction = ::handleAiAction,
        personState = personState,
        onPersonAction = ::handlePersonAction,
        navState = navState,
        onNavStateChange = { navState = it },
        draftsList = draftsList,
        onOpenDraft = if (!vaultMode && drafts != null) {
            { id ->
                scope.launch {
                    val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.load(id) }
                    if (loaded != null) {
                        player.pause()
                        session = EditorSession.open(loaded)
                        navState = EditorUiNavState()
                        seekPlayer(loaded.playheadUs)
                    } else {
                        say("That draft could not be opened.")
                    }
                }
            }
        } else {
            null
        },
        onDeleteDraft = if (!vaultMode && drafts != null) {
            { id ->
                scope.launch {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.delete(id) }
                    draftsList = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { drafts.listAll() }
                }
            }
        } else {
            null
        },
    )
    if (confirmLeave) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave the editor?") },
            text = { Text("These edits are not saved anywhere, so leaving now drops them.") },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { act(EditorAction.Back) },
                    modifier = Modifier.testTag("video-editor-leave-confirm"),
                ) { Text("Leave") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirmLeave = false },
                    modifier = Modifier.testTag("video-editor-leave-keep"),
                ) { Text("Keep editing") }
            },
        )
    }
    if (confirmDoubleTapReset) {
        val kfCount = session.activeClip?.allPropertyKeys()?.size ?: 0
        EditorDoubleTapResetDialog(
            keyframeCount = kfCount,
            onKeepKeyframes = {
                confirmDoubleTapReset = false
                act(EditorAction.ResetPictureKeepKeyframes)
            },
            onClearKeyframes = {
                confirmDoubleTapReset = false
                act(EditorAction.ResetPicture)
            },
            onDismiss = { confirmDoubleTapReset = false },
        )
    }
    if (cropOpen) {
        val activeClip = session.activeClip
        val cropSrcAspect = activeClip?.let { session.project.mediaById(it.mediaId)?.aspect }?.takeIf { it.isFinite() && it > 0.05f } ?: aspect
        EditorCropScreen(
            initialCrop = activeClip?.crop ?: ClipCrop.NONE,
            sourceAspect = cropSrcAspect,
            previewContent = { pm ->
                val frame = cropFrame
                if (frame != null) {
                    androidx.compose.foundation.Image(
                        frame,
                        contentDescription = "Frame to crop",
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = pm.testTag("video-editor-crop-frame"),
                    )
                } else {
                    Box(pm.background(GlassPalette.Well))
                }
            },
            onConfirm = { newCrop ->
                cropOpen = false
                cropFrame = null
                session = session.on(EditorAction.SetCrop(newCrop))
            },
            onCancel = {
                cropOpen = false
                cropFrame = null
            },
            // Drawn above the editor, not behind it (owner report, 23 December 2026 PKT: Crop
            // opened nothing because the screen sat under the editor).
            modifier = modifier.fillMaxSize().zIndex(1f).testTag("video-editor-crop-screen"),
        )
    }
    if (typing) {
        val handleName = if (session.handle == EditorHandle.IN) "Start" else "End"
        EditorTimeDialog(
            // Trim and Slip take a time in the original video; Roll, Slide and the range a time on the timeline.
            label = when {
                session.tool != EditorTool.TRIM -> "Range $handleName"
                session.trimMode == com.drivelift.app.feature.editor.TrimMode.ROLL -> "Cut at (time on the timeline)"
                session.trimMode == com.drivelift.app.feature.editor.TrimMode.SLIDE -> "Clip start (time on the timeline)"
                session.trimMode == com.drivelift.app.feature.editor.TrimMode.SLIP -> "Clip $handleName after slipping (time in the original video)"
                else -> "Clip $handleName (time in the original video)"
            },
            initial = session.handleTime()?.let(EditorTime::format).orEmpty(),
            onApply = { us ->
                typing = false
                // Codex P2: the typed time goes through the chosen mode, not always a ripple trim.
                session = session.setHandleTime(us)
            },
            onCancel = { typing = false },
        )
    }
    if (titleDialogOpen) {
        EditorTitleDialog(
            initial = editingTitle,
            onSave = { id, text, second, y, size ->
                titleDialogOpen = false
                editingTitle = null
                session = session.on(EditorAction.SaveTitle(id, text, second, y, size))
            },
            onCancel = {
                titleDialogOpen = false
                editingTitle = null
            },
        )
    }
    if (exportOpen) {
        val selection = session.exportPieces(selectionOnly = true)?.sumOf { it.durationUs }
        val fmt = player.videoFormat
        val srcW = fmt?.width?.takeIf { it > 0 } ?: 1920
        val srcH = fmt?.height?.takeIf { it > 0 } ?: 1080
        val srcFps = fmt?.frameRate?.takeIf { it > 0f } ?: 30f
        val destLabel = when (val d = chosenDestination) {
            is MoveDestinationTarget.PhoneFolder -> "Phone · ${d.name}"
            MoveDestinationTarget.Vault -> "Vault (encrypted)"
            is MoveDestinationTarget.DriveFolder -> "Drive · ${d.destination.label}"
        }
        EditorExportSheet(
            wholeUs = session.project.durationUs,
            selectionUs = selection,
            sourceWidth = srcW,
            sourceHeight = srcH,
            sourceFps = srcFps,
            exporting = exporting,
            progress = progress,
            destinationLabel = destLabel,
            onPickDestination = { destinationSheetOpen = true },
            onExport = ::export,
            onDismiss = { exportOpen = false },
            onCancelExport = {
                if (exporting) {
                    val stopped = if (localExporting) {
                        localExporting = false
                        exporter.cancel()
                    } else {
                        exportManager?.cancelExport() ?: true
                    }
                    session = session.copy(
                        message = if (stopped) "Export stopped. Nothing was saved." else "Saving the video is finishing.",
                    )
                }
                exportOpen = false
            },
        )
    }
    if (destinationSheetOpen && !pickingDriveFolder) {
        val autoDriveOpt = driveSourceFolder?.let {
            MoveDriveOption("source", it.label, it, subtitle = it.label)
        }
        if (vm != null) {
            UnifiedMoveSheet(
                vm = vm,
                title = "Save export to",
                autoDriveOption = autoDriveOpt,
                selectedTarget = chosenDestination,
                showVaultOption = true,
                onDismiss = { destinationSheetOpen = false },
                onBrowseDrive = { pickingDriveFolder = true },
                onPick = { target ->
                    chosenDestination = target
                    destinationSheetOpen = false
                },
            )
        } else {
            MoveDestinationSheet(
                title = "Save export to",
                phoneFolders = listOf(
                    MovePhoneFolderItem("movies", "Movies/DriveLift", "Movies/DriveLift", "external_primary", subtitle = "Gallery Movies folder"),
                ),
                driveOptions = listOfNotNull(autoDriveOpt),
                selectedTarget = chosenDestination,
                onSelectTarget = {
                    chosenDestination = it
                    destinationSheetOpen = false
                },
                onDismiss = { destinationSheetOpen = false },
                showVaultOption = true,
            )
        }
    }
    if (pickingDriveFolder && vm != null) {
        DriveBrowser(
            vm = vm,
            pickMode = true,
            onClose = { pickingDriveFolder = false },
            onPick = { dest, _ ->
                chosenDestination = MoveDestinationTarget.DriveFolder(dest)
                pickingDriveFolder = false
                destinationSheetOpen = false
            },
        )
    }
}

/** A decoded frame as the timeline draws it. */
internal fun editorFrame(bitmap: android.graphics.Bitmap): ImageBitmap = bitmap.asImageBitmap()

/** A few small frames spread across a source, for the timeline. */
internal fun readEditorThumbs(
    context: android.content.Context,
    uri: android.net.Uri,
    durationUs: Long,
    count: Int = Tokens.EDITOR_THUMB_COUNT,
    openMediaDataSource: (() -> android.media.MediaDataSource)? = null,
): List<Pair<Long, ImageBitmap>> =
    runCatching {
        val dataSource = openMediaDataSource?.invoke()
        try {
            android.media.MediaMetadataRetriever().use { r ->
                if (dataSource != null) r.setDataSource(dataSource) else r.setDataSource(context, uri)
                (0 until count).mapNotNull { i ->
                    val at = durationUs * i / count
                    // The frame at that time, not the nearest key frame: a short or screen-recorded
                    // video can have one key frame, so every tile showed the same picture (owner
                    // report, 23 December 2026 PKT).
                    r.getScaledFrameAtTime(at, android.media.MediaMetadataRetriever.OPTION_CLOSEST, Tokens.EDITOR_THUMB_PX, Tokens.EDITOR_THUMB_PX)
                        ?.let { at to it.asImageBitmap() }
                }
            }
        } finally {
            dataSource?.close()
        }
    }.getOrDefault(emptyList())

