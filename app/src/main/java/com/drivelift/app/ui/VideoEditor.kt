package com.drivelift.app.ui

import android.view.TextureView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Title
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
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
import com.drivelift.app.feature.editor.EditorClip
import com.drivelift.app.feature.editor.EditorDraftStore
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
    data object ResetPicture : EditorAction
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
    data class SetTransform(val transform: ClipTransform) : EditorAction
    data class PreviewSpeed(val hundredths: Int) : EditorAction
    data class PreviewColor(val color: ClipColor) : EditorAction
    data class PreviewTransform(val transform: ClipTransform) : EditorAction
    data class PreviewDissolve(val durationUs: Long) : EditorAction
    data class CommitPreview(val label: String) : EditorAction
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
    EditorAction.ResetPicture -> resetPicture()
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
    is EditorAction.SetTransform -> setClipTransform(action.transform)
    is EditorAction.PreviewSpeed -> previewSpeed(action.hundredths)
    is EditorAction.PreviewColor -> previewColor(action.color)
    is EditorAction.PreviewTransform -> previewTransform(action.transform)
    is EditorAction.PreviewDissolve -> previewDissolve(action.durationUs)
    is EditorAction.CommitPreview -> commitPreview(action.label)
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
    canCompare: Boolean = !vaultMode,
) {
    val project = session.project
    var moreOpen by remember { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxSize()
            .background(GlassPalette.OledBlack)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("video-editor"),
    ) {
        EditorHeader(title, saved, saveFailed, vaultMode, session.history.canUndo, landscape, onAction)
        if (landscape) {
            // A landscape phone has too little height for everything in one column, so the
            // picture and status sit on the left and the timeline and main buttons on the right.
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.weight(0.45f).fillMaxHeight()) {
                    Box(
                        Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tokens.Small),
                        contentAlignment = Alignment.Center,
                    ) { monitor(Modifier.fillMaxSize()) }
                    EditorStatusStrip(session, project.playheadUs, project.durationUs)
                }
                Column(Modifier.weight(0.55f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                    EditorTimeline(session, thumbs, onAction, Modifier.fillMaxWidth().height(Tokens.EditorTimelineHeight))
                    EditorMainBar(session, playing, onAction, onOpenMore = { moreOpen = true })
                }
            }
        } else {
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = Tokens.Small),
                contentAlignment = Alignment.Center,
            ) { monitor(Modifier.fillMaxSize()) }
            EditorStatusStrip(session, project.playheadUs, project.durationUs)
            EditorTimeline(session, thumbs, onAction, Modifier.fillMaxWidth().height(Tokens.EditorTimelineHeight))
            EditorMainBar(session, playing, onAction, onOpenMore = { moreOpen = true })
        }
    }
    if (moreOpen) {
        EditorMoreSheet(
            session = session,
            canCompare = canCompare && !vaultMode,
            onAction = { action ->
                if (action is EditorAction.Compare || action is EditorAction.OpenTitle || action is EditorAction.TypeTime) {
                    moreOpen = false
                }
                onAction(action)
            },
            onDismiss = { moreOpen = false },
        )
    }
}

/** Timecode, active range or live trim readout, and any message under the preview. */
@Composable
private fun EditorStatusStrip(session: EditorSession, playheadUs: Long, durationUs: Long) {
    val rangeLine = session.activeRangeLabel() ?: session.activeTrimPreviewLabel()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        Text(
            "${EditorTime.format(playheadUs)} / ${EditorTime.format(durationUs)}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("video-editor-time"),
        )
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

/** Primary thumb-reach controls (Play, Split, Delete, More) and simple Start here / End here range row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorMainBar(
    session: EditorSession,
    playing: Boolean,
    onAction: (EditorAction) -> Unit,
    onOpenMore: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Small, vertical = Tokens.Small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        FlowRow(
            Modifier.fillMaxWidth().testTag("video-editor-actions"),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            FilledTonalButton(
                onClick = { onAction(EditorAction.PlayPause) },
                contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-play"),
            ) { Text(if (playing) "Pause" else "Play") }
            EditorButton("Split", "video-editor-split") { onAction(EditorAction.Split) }
            EditorButton("Delete", "video-editor-delete") { onAction(EditorAction.Delete) }
            EditorButton("More", "video-editor-more", onClick = onOpenMore)
        }
        FlowRow(
            Modifier.fillMaxWidth().testTag("video-editor-range-actions"),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            EditorChip("Start here", "video-editor-start-here", selected = session.hasActiveRange && session.handle == EditorHandle.IN) {
                onAction(EditorAction.StartHere)
            }
            EditorChip("End here", "video-editor-end-here", selected = session.hasActiveRange && session.handle == EditorHandle.OUT) {
                onAction(EditorAction.EndHere)
            }
            if (session.hasActiveRange) {
                TextButton(
                    onClick = { onAction(EditorAction.ClearRange) },
                    contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-range-clear"),
                ) { Text("Clear") }
            }
        }
    }
}

@Composable
private fun EditorHeader(
    title: String,
    saved: Boolean,
    saveFailed: Boolean,
    vaultMode: Boolean,
    canUndo: Boolean,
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
                maxLines = 2,
                modifier = Modifier.testTag("video-editor-saved"),
            )
        }
    }
    val undoButton: @Composable () -> Unit = {
        TextButton(
            onClick = { onAction(EditorAction.Undo) },
            enabled = canUndo,
            contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-undo"),
        ) { Text("Undo") }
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
            contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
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
                    undoButton()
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
                undoButton()
                exportButton()
            }
        }
    }
}

private enum class EditorMoreTab(val label: String, val tag: String, val icon: ImageVector) {
    ADVANCED("Advanced", "video-editor-tab-advanced", Icons.Outlined.Tune),
    SPEED("Speed", "video-editor-tab-speed", Icons.Outlined.Speed),
    COLOR("Color", "video-editor-tab-color", Icons.Outlined.Palette),
    TEXT("Text", "video-editor-tab-text", Icons.Outlined.Title),
    TRANSITIONS("Transitions", "video-editor-tab-transitions", Icons.Outlined.BlurOn),
    LAYERS("Layers", "video-editor-tab-layers", Icons.Outlined.Layers),
}

/** Single More sheet with six icon tabs showing one panel at a time. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorMoreSheet(
    session: EditorSession,
    canCompare: Boolean,
    onAction: (EditorAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember { mutableStateOf(EditorMoreTab.ADVANCED) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tokens.Edge)
                .padding(bottom = Tokens.Edge)
                .navigationBarsPadding()
                .testTag("video-editor-more-sheet"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "More tools",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDismiss,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                    contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-more-close"),
                ) { Text("Close") }
            }
            // All six tabs stay in view: three to a row, or two to a row at a large font, so none
            // scrolls off the edge or clips its label (owner request, 22 December 2026).
            val tabColumns = if (LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE) 2 else 3
            Column(
                Modifier.fillMaxWidth().testTag("video-editor-more-tabs"),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                for (rowTabs in EditorMoreTab.entries.chunked(tabColumns)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                        for (tab in rowTabs) {
                            val isSelected = tab == activeTab
                            val bg = if (isSelected) MaterialTheme.colorScheme.primaryContainer else GlassPalette.Well
                            val edge = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            val fg = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = Tokens.TouchTarget)
                                    .clip(Tokens.PanelShape)
                                    .background(bg, Tokens.PanelShape)
                                    .border(Tokens.Hairline, edge, Tokens.PanelShape)
                                    .clickable { activeTab = tab }
                                    .padding(horizontal = Tokens.Small, vertical = Tokens.Small)
                                    .testTag(tab.tag)
                                    .semantics { selected = isSelected },
                            ) {
                                Icon(tab.icon, contentDescription = null, tint = fg, modifier = Modifier.size(Tokens.IconSmall))
                                Text(tab.label, style = MaterialTheme.typography.labelMedium, color = fg)
                            }
                        }
                        // Keep the last row's tabs the same width as the rows above.
                        repeat(tabColumns - rowTabs.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            session.message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("video-editor-more-message"),
                )
            }
            when (activeTab) {
                EditorMoreTab.ADVANCED -> EditorAdvancedTabPanel(session, canCompare, onAction)
                EditorMoreTab.SPEED -> EditorSpeedControls(session, onAction)
                EditorMoreTab.COLOR -> EditorColorControls(session, onAction)
                EditorMoreTab.TEXT -> EditorTitleControls(session, onAction)
                EditorMoreTab.TRANSITIONS -> EditorDissolveControls(session, onAction)
                EditorMoreTab.LAYERS -> EditorLayersTabPanel(session, onAction)
            }
        }
    }
}

@Composable
private fun EditorTabSummary(text: String?) {
    text?.let {
        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorAdvancedTabPanel(session: EditorSession, canCompare: Boolean, onAction: (EditorAction) -> Unit) {
    val hasClipboard = session.clipboard != null
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-advanced"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
    ) {
        EditorTabSummary(session.fineTrimSummary())
        EditorFineTrimControls(session, onAction)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("Clip and history", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            EditorButton("Redo", "video-editor-redo", enabled = session.history.canRedo) { onAction(EditorAction.Redo) }
            EditorButton("Back a frame", "video-editor-frame-back") { onAction(EditorAction.Frame(false)) }
            EditorButton("Forward a frame", "video-editor-frame-forward") { onAction(EditorAction.Frame(true)) }
            EditorButton("Copy", "video-editor-copy") { onAction(EditorAction.Copy) }
            EditorButton("Cut", "video-editor-cut") { onAction(EditorAction.Cut) }
            EditorButton("Paste insert", "video-editor-paste-insert", enabled = hasClipboard) { onAction(EditorAction.PasteInsert) }
            EditorButton("Paste overwrite", "video-editor-paste-overwrite", enabled = hasClipboard) { onAction(EditorAction.PasteOverwrite) }
            EditorButton("Duplicate", "video-editor-duplicate") { onAction(EditorAction.Duplicate) }
            EditorButton("Lift", "video-editor-lift") { onAction(EditorAction.Lift) }
            EditorButton("Group", "video-editor-group", enabled = session.project.selectedClipIds.size >= 2) { onAction(EditorAction.Group) }
            EditorButton("Ungroup", "video-editor-ungroup") { onAction(EditorAction.Ungroup) }
        }
        if (canCompare) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Text("Compare", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            EditorButton("Compare with another video", "video-editor-compare") {
                onAction(EditorAction.Compare)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorLayersTabPanel(session: EditorSession, onAction: (EditorAction) -> Unit) {
    val active = session.activeClip
    val t = active?.let { com.drivelift.app.feature.editor.EditorLayers.transformAt(it, session.project.playheadUs) }
        ?: ClipTransform.NONE
    val hasClipboard = session.clipboard != null
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-layers"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        EditorTabSummary(session.activePictureSummary())
        EditorSliderRow(
            label = "Scale",
            valueText = "${(t.scale * 100f).roundToInt()}%",
            value = t.scale.coerceIn(0.1f, 4.0f),
            range = 0.1f..4.0f,
            tag = "video-editor-picture-scale-slider",
            enabled = active != null,
            onValueChange = { v ->
                val rounded = (v * 10f).roundToInt() / 10f
                onAction(EditorAction.PreviewTransform(t.copy(scale = rounded)))
            },
            onValueChangeFinished = { onAction(EditorAction.CommitPreview("Transform")) },
        )
        EditorSliderRow(
            label = "Rotation",
            valueText = "${t.rotationDeg.roundToInt()}°",
            value = t.rotationDeg.coerceIn(-180f, 180f),
            range = -180f..180f,
            tag = "video-editor-picture-rotation-slider",
            enabled = active != null,
            onValueChange = { v ->
                onAction(EditorAction.PreviewTransform(t.copy(rotationDeg = v.roundToInt().toFloat())))
            },
            onValueChangeFinished = { onAction(EditorAction.CommitPreview("Transform")) },
        )
        EditorSliderRow(
            label = "Opacity",
            valueText = "${(t.opacity * 100f).roundToInt()}%",
            value = t.opacity.coerceIn(0f, 1f),
            range = 0f..1f,
            tag = "video-editor-picture-opacity-slider",
            enabled = active != null,
            onValueChange = { v ->
                val rounded = (v * 20f).roundToInt() / 20f
                onAction(EditorAction.PreviewTransform(t.copy(opacity = rounded)))
            },
            onValueChangeFinished = { onAction(EditorAction.CommitPreview("Transform")) },
        )
        EditorSliderRow(
            label = "Move X",
            valueText = "${(t.x * 100f).roundToInt()}%",
            value = t.x.coerceIn(-ClipTransform.MAX_MOVE, ClipTransform.MAX_MOVE),
            range = -ClipTransform.MAX_MOVE..ClipTransform.MAX_MOVE,
            tag = "video-editor-picture-x-slider",
            enabled = active != null,
            onValueChange = { v ->
                val rounded = (v * 20f).roundToInt() / 20f
                onAction(EditorAction.PreviewTransform(t.copy(x = rounded)))
            },
            onValueChangeFinished = { onAction(EditorAction.CommitPreview("Transform")) },
        )
        EditorSliderRow(
            label = "Move Y",
            valueText = "${(t.y * 100f).roundToInt()}%",
            value = t.y.coerceIn(-ClipTransform.MAX_MOVE, ClipTransform.MAX_MOVE),
            range = -ClipTransform.MAX_MOVE..ClipTransform.MAX_MOVE,
            tag = "video-editor-picture-y-slider",
            enabled = active != null,
            onValueChange = { v ->
                val rounded = (v * 20f).roundToInt() / 20f
                onAction(EditorAction.PreviewTransform(t.copy(y = rounded)))
            },
            onValueChangeFinished = { onAction(EditorAction.CommitPreview("Transform")) },
        )
        FlowRow(
            Modifier.fillMaxWidth().testTag("video-editor-picture"),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            EditorButton("Turn 90°", "video-editor-picture-turn-90", enabled = active != null) {
                onAction(EditorAction.Nudge(com.drivelift.app.feature.editor.PictureNudge.TURN, 90))
            }
            EditorButton("Add keyframe", "video-editor-keyframe-add", enabled = active != null) { onAction(EditorAction.AddKeyframe) }
            EditorButton("Remove keyframe", "video-editor-keyframe-remove", enabled = active != null) { onAction(EditorAction.RemoveKeyframe) }
            EditorButton("Reset picture", "video-editor-picture-reset", enabled = active != null) { onAction(EditorAction.ResetPicture) }
            EditorButton("Paste as picture in picture", "video-editor-paste-picture", enabled = hasClipboard) { onAction(EditorAction.PastePicture) }
            EditorButton("Add layer", "video-editor-layer-add") { onAction(EditorAction.AddLayer) }
            EditorButton("Remove empty layer", "video-editor-layer-remove") { onAction(EditorAction.RemoveLayer) }
            for (track in session.project.tracks.reversed()) {
                EditorButton("Pick ${track.id}", "video-editor-pick-${track.id}") {
                    onAction(EditorAction.SelectAt(session.project.playheadUs, trackId = track.id))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorFineTrimControls(session: EditorSession, onAction: (EditorAction) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().testTag("video-editor-modes"),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        for ((mode, label) in listOf(
            com.drivelift.app.feature.editor.TrimMode.TRIM to "Trim",
            com.drivelift.app.feature.editor.TrimMode.ROLL to "Roll",
            com.drivelift.app.feature.editor.TrimMode.SLIP to "Slip",
            com.drivelift.app.feature.editor.TrimMode.SLIDE to "Slide",
        )) {
            EditorChip(label, "video-editor-mode-${mode.name.lowercase()}", selected = session.trimMode == mode) {
                onAction(EditorAction.Mode(mode))
            }
        }
    }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        EditorChip("Start", "video-editor-handle-in", selected = session.handle == EditorHandle.IN) { onAction(EditorAction.Handle(EditorHandle.IN)) }
        EditorChip("End", "video-editor-handle-out", selected = session.handle == EditorHandle.OUT) { onAction(EditorAction.Handle(EditorHandle.OUT)) }
        EditorButton("−1s", "video-editor-minus-second") { onAction(EditorAction.Step(seconds = -1)) }
        EditorButton("+1s", "video-editor-plus-second") { onAction(EditorAction.Step(seconds = 1)) }
        EditorButton("−1 frame", "video-editor-minus-frame") { onAction(EditorAction.Step(frames = -1)) }
        EditorButton("+1 frame", "video-editor-plus-frame") { onAction(EditorAction.Step(frames = 1)) }
        EditorButton("Type time", "video-editor-type-time") { onAction(EditorAction.TypeTime) }
    }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        EditorButton("Add marker", "video-editor-marker-add") { onAction(EditorAction.AddMarker) }
        EditorButton("Previous marker", "video-editor-marker-previous") { onAction(EditorAction.JumpMarker(false)) }
        EditorButton("Next marker", "video-editor-marker-next") { onAction(EditorAction.JumpMarker(true)) }
        EditorButton("Remove marker", "video-editor-marker-remove") { onAction(EditorAction.RemoveMarker) }
        EditorChip("Snap", "video-editor-snap", selected = session.snapping) { onAction(EditorAction.ToggleSnap) }
        EditorChip("Lock track", "video-editor-lock", selected = session.project.mainTrack.locked) { onAction(EditorAction.ToggleLock) }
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

@Composable
private fun EditorEdgeFrame(frame: androidx.compose.ui.graphics.ImageBitmap, clip: com.drivelift.app.feature.editor.EditorClip?, atUs: Long, onLayer: Boolean) {
    val look = clip?.let { com.drivelift.app.feature.editor.EditorLayers.transformAt(it, atUs) }
        ?: com.drivelift.app.feature.editor.ClipTransform.NONE
    val color = clip?.color ?: ClipColor.NONE
    val shown = rememberLinearColoredFrame(frame, color)
    Box(Modifier.fillMaxSize().then(if (onLayer) Modifier else Modifier.background(GlassPalette.OledBlack)).testTag("video-editor-edge-frame")) {
        androidx.compose.foundation.Image(
            shown,
            contentDescription = "Frame at the edge",
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = look.scale
                scaleY = look.scale
                translationX = look.x * size.width
                translationY = look.y * size.height
                rotationZ = look.rotationDeg
                alpha = look.opacity
            },
        )
    }
}

/** Stage 5: per-clip speed slider (0.05x to 2.00x), presets, ramps and smooth slow motion. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorSpeedControls(session: EditorSession, onAction: (EditorAction) -> Unit) {
    val active = session.activeClip
    val current = active?.speedHundredths ?: 100
    val ramp = active?.ramp ?: com.drivelift.app.feature.editor.SpeedRamp.NONE
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-speed"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        EditorTabSummary(session.speedSummary())
        EditorSliderRow(
            label = "Speed",
            valueText = EditorLooks.label(current),
            value = current.toFloat(),
            range = com.drivelift.app.feature.editor.EditorLooks.MIN_SPEED.toFloat()..com.drivelift.app.feature.editor.EditorLooks.MAX_SPEED.toFloat(),
            tag = "video-editor-speed-slider",
            enabled = active != null,
            onValueChange = { v -> onAction(EditorAction.PreviewSpeed(v.roundToInt().coerceIn(5, 200))) },
            onValueChangeFinished = { onAction(EditorAction.CommitPreview("Speed")) },
        )
        FlowRow(
            Modifier.fillMaxWidth().testTag("video-editor-speed"),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            for (preset in listOf(25, 50, 100, 150, 200)) {
                EditorChip(EditorLooks.label(preset), "video-editor-speed-$preset", selected = current == preset) {
                    onAction(EditorAction.SetSpeed(preset))
                }
            }
        }
        // Stage 5c: ease between 1.00x and the clip's speed, and slow motion from high frame rate footage.
        FlowRow(
            Modifier.fillMaxWidth().testTag("video-editor-ramp"),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            for (r in com.drivelift.app.feature.editor.SpeedRamp.entries) {
                EditorChip(r.label, "video-editor-ramp-${r.name.lowercase()}", selected = ramp == r) {
                    onAction(EditorAction.SetRamp(r))
                }
            }
            EditorButton("Smooth slow motion", "video-editor-smooth-slowmo", enabled = active != null) {
                onAction(EditorAction.SmoothSlowMotion)
            }
        }
    }
}

/** Stage 5: per-clip brightness, contrast and saturation sliders. */
@Composable
private fun EditorColorControls(session: EditorSession, onAction: (EditorAction) -> Unit) {
    val active = session.activeClip
    val cur = active?.color ?: ClipColor.NONE
    fun pctLabel(v: Float): String {
        val pct = (v * 100f).roundToInt()
        return if (pct > 0) "+$pct%" else "$pct%"
    }
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-color"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        EditorTabSummary(session.activeColorSummary())
        Column(Modifier.fillMaxWidth().testTag("video-editor-color"), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
            EditorSliderRow(
                label = "Brightness",
                valueText = pctLabel(cur.brightness),
                value = cur.brightness,
                range = -1f..1f,
                tag = "video-editor-color-brightness-slider",
                enabled = active != null,
                onValueChange = { v ->
                    val rounded = (v * 20f).roundToInt() / 20f
                    onAction(EditorAction.PreviewColor(cur.copy(brightness = rounded)))
                },
                onValueChangeFinished = { onAction(EditorAction.CommitPreview("Color")) },
            )
            EditorSliderRow(
                label = "Contrast",
                valueText = pctLabel(cur.contrast),
                value = cur.contrast,
                range = -1f..1f,
                tag = "video-editor-color-contrast-slider",
                enabled = active != null,
                onValueChange = { v ->
                    val rounded = (v * 20f).roundToInt() / 20f
                    onAction(EditorAction.PreviewColor(cur.copy(contrast = rounded)))
                },
                onValueChangeFinished = { onAction(EditorAction.CommitPreview("Color")) },
            )
            EditorSliderRow(
                label = "Saturation",
                valueText = pctLabel(cur.saturation),
                value = cur.saturation,
                range = -1f..1f,
                tag = "video-editor-color-saturation-slider",
                enabled = active != null,
                onValueChange = { v ->
                    val rounded = (v * 20f).roundToInt() / 20f
                    onAction(EditorAction.PreviewColor(cur.copy(saturation = rounded)))
                },
                onValueChangeFinished = { onAction(EditorAction.CommitPreview("Color")) },
            )
        }
        EditorButton("Reset color", "video-editor-color-reset", enabled = active != null && !cur.isNone) {
            onAction(EditorAction.ResetColor)
        }
    }
}

/** Stage 5: bilingual titles (including right-to-left Urdu and Arabic). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorTitleControls(session: EditorSession, onAction: (EditorAction) -> Unit) {
    val selected = session.selectedTitle
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-text"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        EditorTabSummary(session.activeTitleSummary())
        FlowRow(
            Modifier.fillMaxWidth().testTag("video-editor-titles"),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            EditorButton("Add title", "video-editor-title-add") { onAction(EditorAction.OpenTitle(null)) }
            if (selected != null) {
                EditorButton("Edit title", "video-editor-title-edit") { onAction(EditorAction.OpenTitle(selected)) }
                EditorButton("Remove title", "video-editor-title-remove") { onAction(EditorAction.RemoveTitle(selected.id)) }
            }
            for (title in session.project.titles) {
                val label = EditorLookRender.titleLines(title).firstOrNull()?.take(16) ?: title.id
                EditorChip(label, "video-editor-title-${title.id}", selected = title.id == session.selectedTitleId) {
                    onAction(EditorAction.SelectTitle(title.id))
                }
            }
        }
    }
}

/** Stage 5: dissolve length slider across the nearest cut on the main strip. */
@Composable
private fun EditorDissolveControls(session: EditorSession, onAction: (EditorAction) -> Unit) {
    val maxUs = session.maxDissolveDurationUs()
    val currentUs = session.activeDissolveDurationUs()
    val maxSec = (maxUs / 1_000_000f).coerceAtLeast(0f)
    val canDissolve = maxSec >= 0.2f
    val currentSec = (currentUs / 1_000_000f).coerceIn(0f, maxSec.coerceAtLeast(2f))
    val valueText = if (currentUs <= 0L) "Off" else String.format(java.util.Locale.US, "%.1fs", currentSec)
    Column(
        Modifier.fillMaxWidth().testTag("video-editor-panel-transitions"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        EditorTabSummary(session.activeTransitionSummary())
        Column(Modifier.fillMaxWidth().testTag("video-editor-dissolves"), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
            EditorSliderRow(
                label = "Dissolve length",
                valueText = valueText,
                value = currentSec,
                range = 0f..maxSec.coerceAtLeast(2f),
                tag = "video-editor-dissolve-slider",
                enabled = canDissolve,
                onValueChange = { v ->
                    val snappedUs = if (v < 0.05f) 0L else {
                        ((v * 10f).roundToInt().coerceAtLeast(1) * 100_000L).coerceAtMost(maxUs)
                    }
                    onAction(EditorAction.PreviewDissolve(snappedUs))
                },
                onValueChangeFinished = { onAction(EditorAction.CommitPreview("Dissolve")) },
            )
            if (!canDissolve) {
                Text(
                    "Split a clip first to add a dissolve.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        EditorButton("Remove dissolve", "video-editor-dissolve-remove", enabled = currentUs > 0L) {
            onAction(EditorAction.RemoveDissolve)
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
internal fun EditorTimeline(session: EditorSession, thumbs: EditorThumbs, onAction: (EditorAction) -> Unit, modifier: Modifier = Modifier) {
    val project = session.project
    var pxPerSecond by remember { mutableStateOf(Tokens.EDITOR_PX_PER_SECOND) }
    val density = LocalDensity.current
    val minGap = with(density) { Tokens.SeekTickMinGap.toPx() * 2 }
    val handleWidth = with(density) { Tokens.TouchTarget.toPx() }
    val snapPx = with(density) { Tokens.EditorSnapReach.toPx() }
    val cyan = GlassPalette.PrimaryCyan
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // The gesture handlers outlive recompositions, so they read the latest playhead and callback.
    val currentPlayhead by rememberUpdatedState(project.playheadUs)
    val layerIds = project.tracks.filter { it.kind == com.drivelift.app.feature.editor.TrackKind.OVERLAY }.map { it.id }.reversed()
    val currentLayers by rememberUpdatedState(layerIds)
    val currentOnAction by rememberUpdatedState(onAction)
    // For screen readers: what the timeline holds, and its main moves as actions.
    val describe = "Timeline, ${project.mainTrack.clips.size} clips, ${project.markers.size} markers, " +
        "playhead at ${EditorTime.format(project.playheadUs)} of ${EditorTime.format(project.durationUs)}" +
        (if (project.mainTrack.locked) ", locked" else "")
    BoxWithConstraints(
        modifier.testTag("video-editor-timeline").semantics {
            contentDescription = describe
            customActions = listOf(
                CustomAccessibilityAction("Split at the playhead") { currentOnAction(EditorAction.Split); true },
                CustomAccessibilityAction("Select the clip at the playhead") { currentOnAction(EditorAction.SelectAt(currentPlayhead)); true },
                CustomAccessibilityAction("Add a marker") { currentOnAction(EditorAction.AddMarker); true },
                CustomAccessibilityAction("Next marker") { currentOnAction(EditorAction.JumpMarker(true)); true },
                CustomAccessibilityAction("Previous marker") { currentOnAction(EditorAction.JumpMarker(false)); true },
            ) + layerIds.map { id ->
                // Each picture layer can be picked without touching its thin row (Codex P1).
                CustomAccessibilityAction("Select the clip at the playhead on layer $id") {
                    currentOnAction(EditorAction.SelectAt(currentPlayhead, trackId = id)); true
                }
            }
        },
    ) {
        val width = with(density) { maxWidth.toPx() }
        val center = width / 2f
        val playhead = project.playheadUs
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(project.durationUs) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (zoom != 1f) pxPerSecond = (pxPerSecond * zoom).coerceIn(Tokens.EDITOR_MIN_PX_PER_SECOND, Tokens.EDITOR_MAX_PX_PER_SECOND)
                        if (pan.x != 0f) currentOnAction(EditorAction.SeekBy((-pan.x / pxPerSecond * 1_000_000f).toLong()))
                    }
                }
                .pointerInput(project.durationUs) {
                    detectTapGestures(
                        onLongPress = { at ->
                            val row = timelineRowAt(at.y, Tokens.EditorTrackTop.toPx(), Tokens.EditorLayerRow.toPx(), currentLayers)
                            currentOnAction(EditorAction.SelectAdd(timelineTime(at.x, currentPlayhead, center, pxPerSecond), row))
                        },
                    ) { at ->
                        // A tap on a picture layer's row selects on that layer; elsewhere, the main strip.
                        val row = timelineRowAt(at.y, Tokens.EditorTrackTop.toPx(), Tokens.EditorLayerRow.toPx(), currentLayers)
                        currentOnAction(EditorAction.SelectAt(timelineTime(at.x, currentPlayhead, center, pxPerSecond), row))
                    }
                },
        ) {
            val rulerBottom = Tokens.EditorRulerBottom.toPx()
            // Picture layers (stage 4) sit in thin rows above the main strip, the top layer first.
            val layersTop = Tokens.EditorTrackTop.toPx()
            val rowPx = Tokens.EditorLayerRow.toPx()
            val trackTop = layersTop + layerIds.size * rowPx
            val trackBottom = size.height - Tokens.EditorTrackBottomInset.toPx()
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
                    // Keyframes: small dots along the row.
                    for (key in clip.keyframes) {
                        val seq = clip.sequenceAt(key.sourceUs)
                        drawCircle(cyan, Tokens.EditorMarkerDot.toPx(), Offset(timelineX(seq, playhead, center, pxPerSecond), top + rowPx / 2f))
                    }
                }
            }
            // Ruler: a mark every step, a taller one every five seconds anchored at zero.
            val step = rulerStepSeconds(pxPerSecond, minGap)
            val firstSecond = ((timelineTime(0f, playhead, center, pxPerSecond) / 1_000_000L) - 1).coerceAtLeast(0L)
            val lastSecond = timelineTime(size.width, playhead, center, pxPerSecond) / 1_000_000L + 1
            var sec = firstSecond - firstSecond % step
            while (sec <= lastSecond) {
                val x = timelineX(sec * 1_000_000L, playhead, center, pxPerSecond)
                val major = sec % 5L == 0L
                drawLine(if (major) ink else muted, Offset(x, rulerBottom - (if (major) Tokens.EditorTickMajor else Tokens.EditorTick).toPx()), Offset(x, rulerBottom), strokeWidth = Tokens.SeekTickWidth.toPx())
                sec += step
            }
            // Clips on the main strip, with their frames.
            val shown = project.mainTrack.clips
            for (clip in shown) {
                val left = timelineX(clip.startUs, playhead, center, pxPerSecond)
                val right = timelineX(clip.endUs, playhead, center, pxPerSecond)
                if (right < 0f || left > size.width) continue
                val selected = clip.id in project.selectedClipIds
                drawRoundRect(GlassPalette.Well, Offset(left, trackTop), Size(right - left, trackBottom - trackTop), CornerRadius(Tokens.EditorClipCorner.toPx()))
                drawClipFrames(clip, thumbs[clip.mediaId].orEmpty(), left, right, trackTop, trackBottom, playhead, center, pxPerSecond)
                // The cut line between clips.
                drawLine(ink, Offset(left, trackTop), Offset(left, trackBottom), strokeWidth = Tokens.EditorCutLine.toPx())
                if (selected) {
                    drawRoundRect(cyan, Offset(left, trackTop), Size(right - left, trackBottom - trackTop), CornerRadius(Tokens.EditorClipCorner.toPx()), style = Stroke(Tokens.SelectionStroke.toPx()))
                }
                for (key in clip.keyframes) {
                    val seq = clip.sequenceAt(key.sourceUs)
                    drawCircle(cyan, Tokens.EditorMarkerDot.toPx(), Offset(timelineX(seq, playhead, center, pxPerSecond), trackBottom - Tokens.EditorMarkerDot.toPx() * 2))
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
            // Markers: a short line down from the ruler with a dot.
            for (marker in project.markers) {
                val x = timelineX(marker.timeUs, playhead, center, pxPerSecond)
                if (x < 0f || x > size.width) continue
                drawLine(cyan, Offset(x, 0f), Offset(x, trackTop), strokeWidth = Tokens.EditorMarkLine.toPx())
                drawCircle(cyan, Tokens.EditorMarkerDot.toPx(), Offset(x, Tokens.EditorMarkerDot.toPx()))
            }
            // The active range set with Start here / End here.
            if (session.hasActiveRange) {
                project.mark?.let { m ->
                    val l = timelineX(m.startUs, playhead, center, pxPerSecond)
                    val r = timelineX(m.endUs, playhead, center, pxPerSecond)
                    drawRect(cyan.copy(alpha = Tokens.EDITOR_MARK_ALPHA), Offset(l, trackTop), Size(r - l, trackBottom - trackTop))
                    drawLine(cyan, Offset(l, trackBottom + Tokens.EditorMarkLineGap.toPx()), Offset(r, trackBottom + Tokens.EditorMarkLineGap.toPx()), strokeWidth = Tokens.EditorMarkLine.toPx())
                }
            }
            // Stage 5: title bars along the top edge of the track, and small markers at dissolve cuts.
            for (title in project.titles) {
                val l = timelineX(title.startUs, playhead, center, pxPerSecond)
                val r = timelineX(title.endUs, playhead, center, pxPerSecond)
                if (r < 0f || l > size.width) continue
                val lineColor = if (title.id == session.selectedTitleId) cyan else ink
                drawLine(lineColor, Offset(l, rulerBottom + Tokens.EditorMarkLineGap.toPx()), Offset(r, rulerBottom + Tokens.EditorMarkLineGap.toPx()), strokeWidth = Tokens.EditorMarkLine.toPx() * 2f)
            }
            for (tr in project.transitions) {
                val leftClip = project.clip(tr.leftClipId) ?: continue
                val x = timelineX(leftClip.endUs, playhead, center, pxPerSecond)
                if (x < 0f || x > size.width) continue
                drawCircle(cyan, Tokens.EditorMarkerDot.toPx() * 1.4f, Offset(x, (trackTop + trackBottom) / 2f))
            }
            // Stage 5: subtle color dot and speed strip on edited clips.
            for (clip in shown) {
                val l = timelineX(clip.startUs, playhead, center, pxPerSecond)
                val r = timelineX(clip.endUs, playhead, center, pxPerSecond)
                if (r < 0f || l > size.width) continue
                if (clip.speedHundredths != 100) {
                    drawLine(GlassPalette.HudAmber, Offset(l, trackBottom - Tokens.EditorMarkLine.toPx()), Offset(r, trackBottom - Tokens.EditorMarkLine.toPx()), strokeWidth = Tokens.EditorMarkLine.toPx())
                }
                if (!clip.color.isNone) {
                    drawCircle(GlassPalette.HudAmber, Tokens.EditorMarkerDot.toPx(), Offset(l + Tokens.EditorMarkerDot.toPx() * 2f, trackTop + Tokens.EditorMarkerDot.toPx() * 2f))
                }
            }
            // The fixed I playhead: a stem with short caps.
            val cap = Tokens.SeekCap.toPx() / 2f
            val stem = Tokens.SeekStem.toPx()
            drawLine(ink, Offset(center, rulerBottom), Offset(center, size.height), strokeWidth = stem)
            drawLine(ink, Offset(center - cap, rulerBottom), Offset(center + cap, rulerBottom), strokeWidth = Tokens.SeekCapThickness.toPx())
            drawLine(ink, Offset(center - cap, size.height - 1f), Offset(center + cap, size.height - 1f), strokeWidth = Tokens.SeekCapThickness.toPx())
        }
        // Drag handles: the active range's ends, or the active clip's ends directly on the timeline.
        val rangeMode = session.hasActiveRange
        val trimClip = if (rangeMode) null else session.activeClip
        val currentRangeMode by rememberUpdatedState(rangeMode)
        val currentTrimClip by rememberUpdatedState(trimClip)
        val currentPxPerSecond by rememberUpdatedState(pxPerSecond)
        val handles: List<Pair<EditorHandle, Long>> = if (rangeMode) {
            project.mark?.let { listOf(EditorHandle.IN to it.startUs, EditorHandle.OUT to it.endUs) }.orEmpty()
        } else {
            trimClip?.let { listOf(EditorHandle.IN to it.startUs, EditorHandle.OUT to it.endUs) }.orEmpty()
        }
        for ((handle, atUs) in handles) {
            val x = timelineX(atUs, playhead, center, pxPerSecond)
            val active = handle == session.handle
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
                    .offset { IntOffset((x - handleWidth / 2f).roundToInt(), 0) }
                    .width(Tokens.TouchTarget)
                    .fillMaxHeight(),
                onDrag = { dxPx, startUs ->
                    val scale = currentPxPerSecond
                    val deltaUs = (dxPx / scale * 1_000_000f).toLong()
                    if (currentRangeMode) {
                        // Snapping reaches a fixed distance on screen, whatever the zoom.
                        val snapUs = (snapPx / scale * 1_000_000f).toLong()
                        onAction(EditorAction.DragHandle(handle, startUs + deltaUs, snapUs))
                    } else {
                        val clip = currentTrimClip ?: return@EditorHandleGrip
                        val sourceDelta = deltaUs * clip.speedHundredths / 100L
                        onAction(EditorAction.DragClipTrim(clip.id, handle, startUs + sourceDelta))
                    }
                },
                startValue = {
                    if (currentRangeMode) {
                        atUs
                    } else {
                        currentTrimClip?.let { if (handle == EditorHandle.IN) it.sourceInUs else it.sourceOutUs } ?: 0L
                    }
                },
                onRelease = { onAction(EditorAction.ReleaseHandle) },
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
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.width(Tokens.EditorGripWidth).fillMaxHeight().padding(vertical = Tokens.EditorGripInset)) {
            val color = if (active) GlassPalette.PrimaryCyan else inactive
            val w = size.width
            val bracket = Tokens.EditorGripStroke.toPx()
            drawRect(color, Offset(w / 2f - bracket / 2f, 0f), Size(bracket, size.height))
            val inward = if (handle == EditorHandle.IN) 1f else -1f
            drawLine(color, Offset(w / 2f, 0f), Offset(w / 2f + inward * w, 0f), strokeWidth = bracket)
            drawLine(color, Offset(w / 2f, size.height), Offset(w / 2f + inward * w, size.height), strokeWidth = bracket)
        }
    }
}

// --- Dialogs ----------------------------------------------------------------------------------------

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
                    DotArcGauge(
                        fraction = fraction,
                        label = if (progress != null) "$progress%" else "...",
                        active = true,
                        indeterminate = progress == null,
                        modifier = Modifier.align(Alignment.CenterHorizontally).testTag("video-editor-export-progress"),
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
    var previewFrame by remember { mutableStateOf<ImageBitmap?>(null) }
    // Bounded single-transition cache holding the exact decoded boundary frames for dissolve preview.
    var dissolveFrames by remember { mutableStateOf<Pair<String, Pair<ImageBitmap?, ImageBitmap?>>?>(null) }
    var inGap by remember { mutableStateOf(false) }
    val committed = session.history.current
    val previewProject = session.project
    val activeMainColor = previewProject.mainAt(previewProject.playheadUs)?.first?.color ?: ClipColor.NONE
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

    fun seekPlayer(us: Long) {
        val (index, ms) = editorLocate(session.history.current, us)
        if (index < player.mediaItemCount) player.seekTo(index, ms)
    }

    // The player plays the main strip: one clipped item per clip, and for a gap left by Lift a
    // muted stand-in shown behind black (stage 3), rebuilt after each edit.
    // The timeline length is a key too: a layer that outlasts the main strip adds stand-ins (Codex P2).
    val slots = remember(committed.mainTrack, committed.media, committed.durationUs) { com.drivelift.app.feature.editor.EditorPlayback.slots(committed) }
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
            if (player.isPlaying) {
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
                if (videoSize.width > 0 && videoSize.height > 0) aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }

            // Codex P2: hide and mute a gap's stand-in the moment it starts, and undo that the
            // moment a clip starts, on every transition (playing on, a seek, a new playlist).
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                applyGap(mediaItem?.mediaId)
                applySlotSpeed(mediaItem?.mediaId)
            }
        }
        player.addListener(listener)
        player.videoSize.takeIf { it.width > 0 && it.height > 0 }?.let { aspect = it.width * it.pixelWidthHeightRatio / it.height }
        onDispose { player.removeListener(listener) }
    }
    // Draft: saved after every committed edit; the last good one is kept beside it. Keyed on the
    // edit itself, not the playhead, so playing a preview never holds a save back (Codex P1).
    // Disabled entirely in vault mode.
    val editKey = committed.copy(playheadUs = 0L, selectedClipIds = emptySet(), mark = null)
    androidx.compose.runtime.LaunchedEffect(editKey, vaultMode, drafts) {
        if (vaultMode || drafts == null) {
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
    androidx.compose.runtime.DisposableEffect(drafts, vaultMode) {
        onDispose {
            if (!vaultMode && drafts != null) {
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
    // While a trim edge is dragged, the frame it now starts or ends on.
    val pendingClip = session.pending?.let { p -> (session.selectedClip ?: session.activeClip)?.let { p.clip(it.id) } }
    val previewKey = pendingClip?.let { if (session.handle == EditorHandle.IN) it.sourceInUs else it.sourceOutUs - 1L }
    androidx.compose.runtime.LaunchedEffect(previewKey, openMediaDataSource) {
        if (previewKey == null || pendingClip == null) {
            previewFrame = null
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(Tokens.Motion.EDITOR_PREVIEW_DELAY.toLong())
        val uri = session.project.mediaById(pendingClip.mediaId)?.uri?.let(android.net.Uri::parse) ?: return@LaunchedEffect
        previewFrame = decodeSourceFrame(context, uri, previewKey / 1000L, openMediaDataSource)?.let { it.asImageBitmap() }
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
        val layers = if (selectionOnly) null else com.drivelift.app.feature.editor.ExportLayerPlan.of(session.history.current)
        val expectedMs = maxOf(pieces.sumOf { it.durationUs }, layers?.project?.durationUs ?: 0L) / 1000L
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
            pieces = pieces,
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
                pieces = pieces,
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
                if (!vaultMode && drafts != null) {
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
            else -> {
                // Codex P2: a marker jump moves the player too, like any other seek.
                val moves = action is EditorAction.Seek || action is EditorAction.SeekBy || action is EditorAction.SelectAt || action is EditorAction.JumpMarker || (action is EditorAction.SelectTitle && action.id != null)
                if (moves) player.pause()
                session = session.on(action, clipFrameTimes(), frameTimes)
                when {
                    moves -> seekPlayer(session.project.playheadUs)
                    // Dragging a range edge shows the frame there.
                    // Codex P2: at the edge as it was set, after any snap, so the picture matches the range.
                    action is EditorAction.DragHandle && session.hasActiveRange ->
                        session.project.mark?.let { seekPlayer(if (action.handle == EditorHandle.IN) it.startUs else it.endUs) }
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
            // The video's own frame, clipped: what lies outside it is cropped from the export, so the
            // preview hides it too (Codex P2).
            Box(m, contentAlignment = Alignment.Center) { Box(
                Modifier.aspectRatio(aspect.coerceIn(0.3f, 3f)).clipToBounds(),
                contentAlignment = Alignment.Center,
            ) {
                // The main strip's own picture settings at the playhead (color runs via Media3 RgbMatrix).
                val mainClipAt = previewProject.mainAt(previewProject.playheadUs)?.first
                val mainPicture = mainClipAt
                    ?.let { com.drivelift.app.feature.editor.EditorLayers.transformAt(it, previewProject.playheadUs) }
                    ?: com.drivelift.app.feature.editor.ClipTransform.NONE
                EditorMonitor(
                    aspect,
                    onTexture = { player.setVideoTextureView(it) },
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = mainPicture.scale
                        scaleY = mainPicture.scale
                        // Move by the fitted video frame, not the whole monitor box (Codex P2).
                        val fitWidth = if (aspect > size.width / size.height) size.width else size.height * aspect
                        translationX = mainPicture.x * fitWidth
                        translationY = mainPicture.y * (fitWidth / aspect)
                        rotationZ = mainPicture.rotationDeg
                        alpha = mainPicture.opacity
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
                        val blendLook = com.drivelift.app.feature.editor.EditorLayers.transformAt(blendClip, targetTimeline)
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
                                    scaleX = blendLook.scale
                                    scaleY = blendLook.scale
                                    val fitWidth = if (aspect > size.width / size.height) size.width else size.height * aspect
                                    translationX = blendLook.x * fitWidth
                                    translationY = blendLook.y * (fitWidth / aspect)
                                    rotationZ = blendLook.rotationDeg
                                    alpha = (blendLook.opacity * blendAlpha).coerceIn(0f, 1f)
                                }.testTag("video-editor-dissolve-preview"),
                            )
                        }
                    }
                }
                // The trim edge frame takes the trimmed clip's place: a main-strip clip's under the
                // layers, a layer's over the rest, each with its own picture settings (Codex P2).
                val edgeClip = pendingClip ?: session.selectedClip
                val edgeUs = edgeClip?.let { if (session.handle == EditorHandle.IN) it.startUs else it.endUs - 1L } ?: 0L
                val edgeOnLayer = edgeClip?.let { committed.trackOf(it.id)?.kind == com.drivelift.app.feature.editor.TrackKind.OVERLAY } == true
                if (!edgeOnLayer) previewFrame?.let { frame -> EditorEdgeFrame(frame, edgeClip, edgeUs, onLayer = false) }
                // A trimmed layer shown at the playhead takes its edge frame in its own slot, once;
                // a layer away from the playhead is drawn over the rest while it is trimmed.
                val layerEdge = if (edgeOnLayer && edgeClip != null) previewFrame?.let { edgeClip.id to it } else null
                val layerShown = layerEdge != null &&
                    com.drivelift.app.feature.editor.EditorLayers.layersAt(session.project, session.project.playheadUs).any { it.first.id == layerEdge.first }
                EditorLayerPreview(session.project, thumbs, aspect, Modifier.fillMaxSize(), edge = layerEdge.takeIf { layerShown })
                if (edgeOnLayer && !layerShown) previewFrame?.let { frame -> EditorEdgeFrame(frame, edgeClip, edgeUs, onLayer = true) }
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
            } }
        },
        onAction = ::act,
        modifier = modifier,
        vaultMode = vaultMode,
        canCompare = !vaultMode && onCompare != null,
    )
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
                confirmLabel = "Use destination",
                showVaultOption = true,
                onDismiss = { destinationSheetOpen = false },
                onBrowseDrive = { pickingDriveFolder = true },
                onConfirm = { target ->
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
                onSelectTarget = { chosenDestination = it },
                onConfirm = { destinationSheetOpen = false },
                onDismiss = { destinationSheetOpen = false },
                confirmLabel = "Use destination",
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
                    r.getScaledFrameAtTime(at, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, Tokens.EDITOR_THUMB_PX, Tokens.EDITOR_THUMB_PX)
                        ?.let { at to it.asImageBitmap() }
                }
            }
        } finally {
            dataSource?.close()
        }
    }.getOrDefault(emptyList())

