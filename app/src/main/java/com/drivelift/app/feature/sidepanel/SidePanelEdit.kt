package com.drivelift.app.feature.sidepanel

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingRuler
import com.drivelift.app.ui.LocalMotionLevel
import com.drivelift.app.ui.MotionKit
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.PillPalette
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.rememberAppHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where an in-progress Edit drag originated (either the pinned grid or the bottom All apps tray). */
sealed interface EditDragOrigin {
    data class Grid(val originalIndex: Int, val entry: SidePanelEntry) : EditDragOrigin
    data class Tray(val app: PinnedAppInfo) : EditDragOrigin
}

/** Active in-memory drag state in Edit mode; cancelled drags discard this and change nothing. */
data class EditDragState(
    val sourceIndex: Int = -1,
    val pointerInRoot: Offset = Offset.Zero,
    val hoverIndex: Int? = null,
    val hoverCreatesFolder: Boolean = false,
    val origin: EditDragOrigin? = null,
    val itemKey: String = "",
    val originIconTopLeft: Offset = Offset.Zero,
    val grabOffset: Offset = Offset.Zero,
    val folderTargetKey: String? = null,
)

private data class SettlingIcon(
    val origin: EditDragOrigin,
    val itemKey: String,
    val fromTopLeft: Offset,
    val toTopLeft: Offset,
)

internal fun editEntryKey(entry: SidePanelEntry): String = when (entry) {
    is SidePanelEntry.App -> "app:${entry.packageName}"
    is SidePanelEntry.Folder -> "folder:${entry.id}"
}

@Composable
internal fun SidePanelEditPage(
    entries: List<SidePanelEntry>,
    byPkg: Map<String, PinnedAppInfo>,
    allApps: List<PinnedAppInfo>,
    cols: Int,
    showAppNames: Boolean,
    traySearching: Boolean,
    trayQuery: String,
    activeDrag: EditDragState?,
    onActiveDragChange: (EditDragState?) -> Unit,
    onTraySearchingChange: (Boolean) -> Unit,
    onTrayQueryChange: (String) -> Unit,
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit,
    onCreateOrAddFolder: (sourceIndex: Int, targetIndex: Int) -> Unit,
    onInsertTrayAppAt: (packageName: String, index: Int) -> Unit,
    onCreateOrAddFolderFromTray: (packageName: String, targetIndex: Int) -> Unit,
    onRemoveApp: (String) -> Unit,
    onRequestRemoveFolder: (SidePanelEntry.Folder) -> Unit,
    onAddApp: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val level = LocalMotionLevel.current
    val flows = MotionKit.playEntrances && level != MotionLevel.STILL
    val editGridState = rememberLazyGridState()
    val trayGridState = rememberLazyGridState()

    var editRootInWindow by remember { mutableStateOf(Offset.Zero) }
    var gridBoundsInEdit by remember { mutableStateOf(Rect.Zero) }
    var trayBoundsInEdit by remember { mutableStateOf(Rect.Zero) }
    val minusRectsInEdit = remember { mutableStateMapOf<String, Rect>() }
    val iconTopLeftByKey = remember { mutableStateMapOf<String, Offset>() }

    var draftEntries by remember { mutableStateOf(entries) }
    var lastDrag by remember { mutableStateOf<EditDragState?>(null) }
    var dragGeneration by remember { mutableIntStateOf(0) }
    var cancelledGeneration by remember { mutableIntStateOf(-1) }
    var dwellCandidateKey by remember { mutableStateOf<String?>(null) }
    var dwellCandidateIndex by remember { mutableStateOf<Int?>(null) }
    var lastMovedTargetIndex by remember { mutableIntStateOf(-1) }
    var settling by remember { mutableStateOf<SettlingIcon?>(null) }
    val settleAnim = remember { Animatable(0f) }

    val edgePx = with(density) { Tokens.SidePill.EditDragEdge.toPx() }
    val iconSizePx = with(density) { Tokens.SidePill.GridIcon.toPx() }
    val maxAutoScrollPxPerSec = with(density) { 420.dp.toPx() }

    val existingPkgs = remember(entries) {
        entries.flatMap {
            when (it) {
                is SidePanelEntry.App -> listOf(it.packageName)
                is SidePanelEntry.Folder -> it.packages
            }
        }.toHashSet()
    }
    val trayApps = remember(allApps, existingPkgs, trayQuery) {
        SidePanelStore.searchApps(trayQuery, allApps.filterNot { it.packageName in existingPkgs })
    }
    val letters = remember(trayApps) {
        trayApps.mapNotNull { it.label.firstOrNull()?.uppercaseChar() }.distinct().sorted()
    }

    val latestEntries by rememberUpdatedState(entries)
    val latestActiveDrag by rememberUpdatedState(activeDrag)
    val latestTrayApps by rememberUpdatedState(trayApps)
    val latestGridBounds by rememberUpdatedState(gridBoundsInEdit)
    val latestTrayBounds by rememberUpdatedState(trayBoundsInEdit)
    val latestFlows by rememberUpdatedState(flows)

    // Keep draft synchronized with persisted entries when idle.
    LaunchedEffect(entries, activeDrag == null) {
        if (activeDrag == null) {
            draftEntries = entries
            minusRectsInEdit.clear()
        }
    }

    // Handle external cancellation (for example, Back pressed mid-drag).
    LaunchedEffect(activeDrag) {
        val prev = lastDrag
        if (activeDrag == null && prev != null) {
            cancelledGeneration = dragGeneration
            dwellCandidateKey = null
            dwellCandidateIndex = null
            val from = prev.pointerInRoot - prev.grabOffset
            val to = prev.originIconTopLeft
            draftEntries = entries
            lastDrag = null
            val origin = prev.origin
            if (origin != null) {
                settling = SettlingIcon(origin, prev.itemKey, from, to)
                if (flows) {
                    settleAnim.snapTo(0f)
                    settleAnim.animateTo(1f, tween(Tokens.SidePill.DRAG_GLIDE_MS, easing = FastOutSlowInEasing))
                } else {
                    settleAnim.snapTo(1f)
                }
                settling = null
            }
        }
    }

    fun itemRectInContainer(info: LazyGridItemInfo, container: Rect): Rect = Rect(
        offset = container.topLeft + Offset(info.offset.x.toFloat(), info.offset.y.toFloat()),
        size = Size(info.size.width.toFloat(), info.size.height.toFloat()),
    )

    fun moveDraftEntry(drag: EditDragState, targetIndex: Int) {
        val current = draftEntries.toMutableList()
        val key = drag.itemKey
        val existingIdx = current.indexOfFirst { editEntryKey(it) == key }
        val clamped = targetIndex.coerceIn(0, (if (existingIdx >= 0) current.lastIndex else current.size).coerceAtLeast(0))
        if (existingIdx >= 0) {
            if (existingIdx == clamped) return
            val item = current.removeAt(existingIdx)
            current.add(clamped, item)
            lastMovedTargetIndex = clamped
            draftEntries = current
        } else if (drag.origin is EditDragOrigin.Tray) {
            val item = SidePanelEntry.App(drag.origin.app.packageName)
            current.add(clamped, item)
            lastMovedTargetIndex = clamped
            draftEntries = current
        }
    }

    fun removeTrayDraftIfPresent(drag: EditDragState) {
        if (drag.origin is EditDragOrigin.Tray) {
            val idx = draftEntries.indexOfFirst { editEntryKey(it) == drag.itemKey }
            if (idx >= 0) {
                val mutable = draftEntries.toMutableList()
                mutable.removeAt(idx)
                draftEntries = mutable
            }
        }
    }

    fun updateHoverAt(pointer: Offset, currentDrag: EditDragState) {
        val gridRect = latestGridBounds
        val isDraggedApp = currentDrag.origin is EditDragOrigin.Tray ||
            (currentDrag.origin is EditDragOrigin.Grid && currentDrag.origin.entry is SidePanelEntry.App)

        // Dragging a tray app back down into the tray removes its temporary grid slot.
        if (currentDrag.origin is EditDragOrigin.Tray && pointer.y > gridRect.bottom + edgePx * 0.25f) {
            dwellCandidateKey = null
            dwellCandidateIndex = null
            removeTrayDraftIfPresent(currentDrag)
            val updated = currentDrag.copy(
                pointerInRoot = pointer,
                hoverIndex = null,
                hoverCreatesFolder = false,
                folderTargetKey = null,
            )
            lastDrag = updated
            onActiveDragChange(updated)
            return
        }

        val visible = editGridState.layoutInfo.visibleItemsInfo
        val hit = visible.firstOrNull { info -> itemRectInContainer(info, gridRect).contains(pointer) }
        if (hit != null) {
            val hitKey = hit.key as? String
            val isSelf = hitKey == currentDrag.itemKey
            val rect = itemRectInContainer(hit, gridRect)
            val insetX = rect.width * 0.25f
            val insetY = rect.height * 0.22f
            val inCenter = pointer.x in (rect.left + insetX)..(rect.right - insetX) &&
                pointer.y in (rect.top + insetY)..(rect.bottom - insetY)

            if (!isSelf && isDraggedApp && inCenter && hitKey != null && hitKey != "add") {
                // Rest over center for 300 ms before lighting violet for folder create/add.
                if (dwellCandidateKey != hitKey) {
                    dwellCandidateKey = hitKey
                    dwellCandidateIndex = hit.index
                    val updated = currentDrag.copy(
                        pointerInRoot = pointer,
                        hoverIndex = hit.index,
                        hoverCreatesFolder = false,
                        folderTargetKey = null,
                    )
                    lastDrag = updated
                    onActiveDragChange(updated)
                } else {
                    val updated = currentDrag.copy(pointerInRoot = pointer)
                    lastDrag = updated
                    onActiveDragChange(updated)
                }
                return
            }

            // Outside the center core (or dragging a folder): clear dwell and wave-reorder live.
            dwellCandidateKey = null
            dwellCandidateIndex = null
            if (!isSelf && hitKey != "add") {
                moveDraftEntry(currentDrag, hit.index)
            }
            val updated = currentDrag.copy(
                pointerInRoot = pointer,
                hoverIndex = hit.index,
                hoverCreatesFolder = false,
                folderTargetKey = null,
            )
            lastDrag = updated
            onActiveDragChange(updated)
        } else {
            // Empty space inside the pinned grid below/beside items -> move to the end.
            dwellCandidateKey = null
            dwellCandidateIndex = null
            if (gridRect.contains(pointer)) {
                val endIdx = if (currentDrag.origin is EditDragOrigin.Tray) draftEntries.size else draftEntries.lastIndex.coerceAtLeast(0)
                moveDraftEntry(currentDrag, endIdx)
            }
            val updated = currentDrag.copy(
                pointerInRoot = pointer,
                hoverIndex = draftEntries.indexOfFirst { editEntryKey(it) == currentDrag.itemKey }.takeIf { it >= 0 },
                hoverCreatesFolder = false,
                folderTargetKey = null,
            )
            lastDrag = updated
            onActiveDragChange(updated)
        }
    }

    // 300 ms hover dwell timer for folder creation / adding into an existing folder.
    LaunchedEffect(activeDrag != null, dwellCandidateKey) {
        val candidate = dwellCandidateKey
        if (activeDrag == null || candidate == null) return@LaunchedEffect
        delay(Tokens.SidePill.FOLDER_HOVER_MS)
        val drag = latestActiveDrag ?: return@LaunchedEffect
        if (dwellCandidateKey == candidate && drag.folderTargetKey != candidate) {
            if (drag.origin is EditDragOrigin.Tray) {
                removeTrayDraftIfPresent(drag)
            }
            haptics.tick()
            val updated = drag.copy(
                hoverCreatesFolder = true,
                folderTargetKey = candidate,
                hoverIndex = dwellCandidateIndex,
            )
            lastDrag = updated
            onActiveDragChange(updated)
        }
    }

    // Continuous frame-by-frame auto-scroll while pointer rests near top/bottom edge of Edit grid.
    val autoScrollSpeed = run {
        val d = activeDrag ?: return@run 0f
        if (gridBoundsInEdit == Rect.Zero) return@run 0f
        val y = d.pointerInRoot.y
        when {
            y < gridBoundsInEdit.top + edgePx && editGridState.canScrollBackward -> {
                val k = ((gridBoundsInEdit.top + edgePx - y) / edgePx).coerceIn(0.25f, 1.5f)
                -maxAutoScrollPxPerSec * k
            }
            y > gridBoundsInEdit.bottom - edgePx && editGridState.canScrollForward -> {
                val k = ((y - (gridBoundsInEdit.bottom - edgePx)) / edgePx).coerceIn(0.25f, 1.5f)
                maxAutoScrollPxPerSec * k
            }
            else -> 0f
        }
    }
    LaunchedEffect(activeDrag != null, autoScrollSpeed != 0f) {
        if (activeDrag == null || autoScrollSpeed == 0f) return@LaunchedEffect
        var prevNs = 0L
        while (latestActiveDrag != null) {
            withFrameNanos { ns ->
                val dt = if (prevNs == 0L) 1f / 60f else ((ns - prevNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                prevNs = ns
                val d = latestActiveDrag ?: return@withFrameNanos
                val y = d.pointerInRoot.y
                val speed = when {
                    y < latestGridBounds.top + edgePx && editGridState.canScrollBackward ->
                        -maxAutoScrollPxPerSec * ((latestGridBounds.top + edgePx - y) / edgePx).coerceIn(0.25f, 1.5f)
                    y > latestGridBounds.bottom - edgePx && editGridState.canScrollForward ->
                        maxAutoScrollPxPerSec * ((y - (latestGridBounds.bottom - edgePx)) / edgePx).coerceIn(0.25f, 1.5f)
                    else -> 0f
                }
                if (speed != 0f) {
                    scope.launch {
                        editGridState.scrollBy(speed * dt)
                        latestActiveDrag?.let { cur -> updateHoverAt(cur.pointerInRoot, cur) }
                    }
                }
            }
        }
    }

    fun finishDrop(drag: EditDragState) {
        val origin = drag.origin ?: return
        val fromTopLeft = drag.pointerInRoot - drag.grabOffset
        val targetFolderKey = drag.folderTargetKey
        val origEntries = latestEntries
        val currentDraft = draftEntries
        var targetIconTopLeft = drag.originIconTopLeft

        if (targetFolderKey != null) {
            val targetOrigIdx = origEntries.indexOfFirst { editEntryKey(it) == targetFolderKey }
            if (targetOrigIdx >= 0) {
                targetIconTopLeft = iconTopLeftByKey[targetFolderKey] ?: drag.pointerInRoot - drag.grabOffset
                when (origin) {
                    is EditDragOrigin.Grid -> onCreateOrAddFolder(origin.originalIndex, targetOrigIdx)
                    is EditDragOrigin.Tray -> onCreateOrAddFolderFromTray(origin.app.packageName, targetOrigIdx)
                }
            }
        } else {
            val draftIdx = currentDraft.indexOfFirst { editEntryKey(it) == drag.itemKey }
            when (origin) {
                is EditDragOrigin.Grid -> {
                    val quickTargetIdx = dwellCandidateIndex
                    val finalIdx = when {
                        quickTargetIdx != null && quickTargetIdx in origEntries.indices -> quickTargetIdx
                        draftIdx >= 0 -> draftIdx
                        else -> origin.originalIndex
                    }
                    if (finalIdx != origin.originalIndex) {
                        targetIconTopLeft = editGridState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.index == finalIdx }
                            ?.let { itemRectInContainer(it, latestGridBounds).let { r -> Offset(r.center.x - iconSizePx / 2f, r.top + 4f) } }
                            ?: fromTopLeft
                        onReorder(origin.originalIndex, finalIdx)
                    } else {
                        targetIconTopLeft = drag.originIconTopLeft
                    }
                }
                is EditDragOrigin.Tray -> {
                    val insertIdx = when {
                        dwellCandidateIndex != null -> dwellCandidateIndex!!.coerceIn(0, origEntries.size)
                        draftIdx >= 0 -> draftIdx.coerceIn(0, origEntries.size)
                        else -> -1
                    }
                    if (insertIdx >= 0 && drag.pointerInRoot.y <= latestGridBounds.bottom + edgePx * 0.25f) {
                        targetIconTopLeft = editGridState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.index == insertIdx }
                            ?.let { itemRectInContainer(it, latestGridBounds).let { r -> Offset(r.center.x - iconSizePx / 2f, r.top + 4f) } }
                            ?: fromTopLeft
                        onInsertTrayAppAt(origin.app.packageName, insertIdx)
                    }
                }
            }
        }

        // Clear lastDrag before clearing activeDrag so LaunchedEffect doesn't run cancel rollback.
        dwellCandidateKey = null
        dwellCandidateIndex = null
        lastDrag = null
        onActiveDragChange(null)

        scope.launch {
            settling = SettlingIcon(origin, drag.itemKey, fromTopLeft, targetIconTopLeft)
            if (latestFlows) {
                settleAnim.snapTo(0f)
                settleAnim.animateTo(1f, tween(Tokens.SidePill.DRAG_GLIDE_MS, easing = FastOutSlowInEasing))
            } else {
                settleAnim.snapTo(1f)
            }
            settling = null
        }
    }

    val displayedEntries = if (activeDrag != null) draftEntries else entries

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> editRootInWindow = coords.positionInRoot() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Never hijack taps on the minus buttons.
                    if (minusRectsInEdit.values.any { it.contains(down.position) }) return@awaitEachGesture

                    val gridRect = latestGridBounds
                    val trayRect = latestTrayBounds
                    val gridHit = if (gridRect.contains(down.position)) {
                        editGridState.layoutInfo.visibleItemsInfo.firstOrNull {
                            itemRectInContainer(it, gridRect).contains(down.position)
                        }
                    } else null
                    val trayHit = if (gridHit == null && trayRect.contains(down.position)) {
                        trayGridState.layoutInfo.visibleItemsInfo.firstOrNull {
                            itemRectInContainer(it, trayRect).contains(down.position)
                        }
                    } else null

                    val hitOrigin: EditDragOrigin
                    val hitKey: String
                    val hitIconTopLeft: Offset
                    when {
                        gridHit != null -> {
                            val idx = gridHit.index
                            val entry = latestEntries.getOrNull(idx) ?: return@awaitEachGesture
                            val key = editEntryKey(entry)
                            hitOrigin = EditDragOrigin.Grid(idx, entry)
                            hitKey = key
                            val r = itemRectInContainer(gridHit, gridRect)
                            hitIconTopLeft = iconTopLeftByKey[key] ?: Offset(r.center.x - iconSizePx / 2f, r.top + 4f)
                        }
                        trayHit != null -> {
                            val app = latestTrayApps.getOrNull(trayHit.index) ?: return@awaitEachGesture
                            val key = "app:${app.packageName}"
                            hitOrigin = EditDragOrigin.Tray(app)
                            hitKey = key
                            val r = itemRectInContainer(trayHit, trayRect)
                            hitIconTopLeft = iconTopLeftByKey[key] ?: Offset(r.center.x - iconSizePx / 2f, r.top + 4f)
                        }
                        else -> return@awaitEachGesture
                    }

                    // Wait for long press on Main pass without consuming so normal grid scrolling works.
                    var lastPos = down.position
                    var aborted = false
                    var lifted = false
                    var movedAfterLongPress = false
                    val timedOut = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val c = ev.changes.firstOrNull { it.id == down.id }
                            if (c == null) {
                                lifted = true
                                break
                            }
                            lastPos = c.position
                            if (c.isConsumed) {
                                aborted = true
                                break
                            }
                            if (!c.pressed) {
                                lifted = true
                                break
                            }
                            if (c.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) {
                                movedAfterLongPress = true
                                break
                            }
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                aborted = true
                                break
                            }
                        }
                    }
                    if (lifted && !aborted) {
                        if (hitOrigin is EditDragOrigin.Tray) {
                            haptics.tick()
                            onAddApp(hitOrigin.app.packageName)
                        }
                        return@awaitEachGesture
                    }
                    if (aborted || (timedOut != null && !movedAfterLongPress)) return@awaitEachGesture

                    // Long press confirmed: track on Initial pass so LazyVerticalGrid cannot cancel
                    // the gesture when the source cell scrolls out of view.
                    val myGen = ++dragGeneration
                    draftEntries = latestEntries
                    dwellCandidateKey = null
                    dwellCandidateIndex = null
                    lastMovedTargetIndex = -1
                    val grab = down.position - hitIconTopLeft
                    val startState = EditDragState(
                        sourceIndex = (hitOrigin as? EditDragOrigin.Grid)?.originalIndex ?: -1,
                        pointerInRoot = lastPos,
                        hoverIndex = (hitOrigin as? EditDragOrigin.Grid)?.originalIndex,
                        hoverCreatesFolder = false,
                        origin = hitOrigin,
                        itemKey = hitKey,
                        originIconTopLeft = hitIconTopLeft,
                        grabOffset = grab,
                        folderTargetKey = null,
                    )
                    lastDrag = startState
                    haptics.confirm()
                    onActiveDragChange(startState)
                    if (movedAfterLongPress && (lastPos - down.position).getDistance() > 1f) {
                        updateHoverAt(lastPos, startState)
                    }

                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        ev.changes.forEach { it.consume() }

                        // If Back cancelled this drag, consume until lift and never start another drag.
                        if (cancelledGeneration == myGen) {
                            if (ev.changes.none { it.pressed }) break
                            continue
                        }
                        if (!c.pressed) {
                            val active = lastDrag ?: startState
                            finishDrop(active)
                            break
                        }
                        val active = lastDrag ?: startState
                        updateHoverAt(c.position, active)
                    }
                }
            }
            .testTag("side-panel-edit-page"),
    ) {
        val isLargeText = density.fontScale >= Tokens.STACK_AT_FONT_SCALE
        val trayHeaderH = Tokens.TouchTarget
        val letterH = if (letters.isNotEmpty() && trayQuery.isEmpty()) Tokens.SidePill.LetterStripHeight else 0.dp
        val maxTrayTotal = maxHeight * 0.58f
        val defaultTrayH = if (isLargeText) Tokens.SidePill.TrayDefaultGridHeight + 28.dp else Tokens.SidePill.TrayDefaultGridHeight
        val desiredTrayGridH = if (traySearching) {
            minOf(
                Tokens.SidePill.TrayMinGridHeight + Tokens.Small,
                (maxTrayTotal - trayHeaderH - letterH).coerceAtLeast(Tokens.SidePill.TrayMinGridHeight),
            )
        } else {
            minOf(
                defaultTrayH,
                (maxTrayTotal - trayHeaderH - letterH).coerceAtLeast(Tokens.SidePill.TrayMinGridHeight),
            )
        }

        Column(Modifier.fillMaxSize()) {
            // Lazy pinned grid with wave stagger and 0.3 s violet folder target highlight.
            LazyVerticalGrid(
                columns = GridCells.Fixed(cols),
                state = editGridState,
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        gridBoundsInEdit = Rect(
                            coords.positionInRoot() - editRootInWindow,
                            Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                        )
                    }
                    .testTag("side-panel-edit-grid"),
            ) {
                itemsIndexed(
                    items = displayedEntries,
                    key = { _, entry -> editEntryKey(entry) },
                ) { idx, entry ->
                    val key = editEntryKey(entry)
                    val isDragged = activeDrag?.itemKey == key || settling?.itemKey == key
                    val isFolderTarget = activeDrag?.folderTargetKey == key
                    val waveOffset = rememberWaveOffset(
                        key = key,
                        currentIndex = idx,
                        targetIndex = lastMovedTargetIndex,
                        active = activeDrag != null,
                        flows = flows,
                        cols = cols,
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragged) 0f else 1f)
                            .offset { waveOffset }
                            .graphicsLayer { alpha = if (isDragged) 0f else 1f }
                            .then(
                                if (isFolderTarget) {
                                    Modifier
                                        .clip(Tokens.PanelShape)
                                        .background(PillPalette.HighlightFill, Tokens.PanelShape)
                                        .border(Tokens.Stroke, PillPalette.HighlightEdge, Tokens.PanelShape)
                                        .testTag("side-panel-edit-folder-target")
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        when (entry) {
                            is SidePanelEntry.App -> {
                                val app = byPkg[entry.packageName]
                                if (app != null) {
                                    AppCell(
                                        app = app,
                                        held = false,
                                        highlighted = false,
                                        showLabel = showAppNames,
                                        onTap = {},
                                        onLongPress = {},
                                        iconAlpha = { 1f },
                                        tagPrefix = "side-panel-edit-app",
                                        interactive = false,
                                        onIconBounds = { rect ->
                                            iconTopLeftByKey[key] = rect.topLeft - editRootInWindow
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    if (!isDragged) {
                                        val minusHitRadiusPx = with(density) { 12.dp.toPx() }
                                        MinusBadgeButton(
                                            label = "Remove ${app.label}",
                                            onClick = { onRemoveApp(app.packageName) },
                                            tag = "side-panel-minus-${app.packageName}",
                                            modifier = Modifier
                                                .align(Alignment.TopCenter)
                                                .offset(x = 15.dp, y = (-11).dp)
                                                .onGloballyPositioned { coords ->
                                                    val pos = coords.positionInRoot() - editRootInWindow
                                                    val center = Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f)
                                                    minusRectsInEdit[key] = Rect(center, minusHitRadiusPx)
                                                },
                                        )
                                    }
                                }
                            }
                            is SidePanelEntry.Folder -> {
                                FolderCell(
                                    folder = entry,
                                    byPkg = byPkg,
                                    held = false,
                                    highlighted = isFolderTarget,
                                    showLabel = showAppNames,
                                    onTap = {},
                                    onLongPress = {},
                                    iconAlpha = { 1f },
                                    interactive = false,
                                    onBallBounds = { rect ->
                                        iconTopLeftByKey[key] = rect.topLeft - editRootInWindow
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (!isDragged) {
                                    val minusHitRadiusPx = with(density) { 12.dp.toPx() }
                                    MinusBadgeButton(
                                        label = "Remove folder ${entry.name}",
                                        onClick = { onRequestRemoveFolder(entry) },
                                        tag = "side-panel-minus-folder-${entry.id}",
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .offset(x = 15.dp, y = (-11).dp)
                                            .onGloballyPositioned { coords ->
                                                val pos = coords.positionInRoot() - editRootInWindow
                                                val center = Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f)
                                                minusRectsInEdit[key] = Rect(center, minusHitRadiusPx)
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "add") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = if (showAppNames) Tokens.SidePill.GridCellHeight else Tokens.TouchTarget)
                            .padding(vertical = Tokens.Tiny),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(Modifier.size(Tokens.SidePill.GridIcon), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize()) {
                                drawCircle(
                                    color = PillPalette.AddDashed.copy(alpha = 0.65f),
                                    style = Stroke(
                                        width = Tokens.Hairline.toPx(),
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                                    ),
                                )
                            }
                            Icon(Icons.Outlined.Add, null, tint = LivingPalette.Quiet.copy(alpha = 0.7f), modifier = Modifier.size(Tokens.IconSmall))
                        }
                        if (showAppNames) {
                            Spacer(Modifier.height(Tokens.Tiny))
                            Text("Add", style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp), color = LivingPalette.Quiet.copy(alpha = 0.7f))
                        }
                    }
                }
            }

            LivingRuler(Modifier.padding(vertical = Tokens.Tiny))

            // Bottom "All apps" tray: always keeps at least one full row visible even with filter open.
            Column(Modifier.fillMaxWidth()) {
                if (traySearching) {
                    SearchField(
                        query = trayQuery,
                        placeholder = "Filter apps",
                        onQueryChange = onTrayQueryChange,
                        onClear = {
                            onTrayQueryChange("")
                            onTraySearchingChange(false)
                        },
                        tag = "side-panel-tray-search",
                        autoFocus = false,
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                    ) {
                        Text(
                            text = "All apps",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "drag one up",
                            style = MaterialTheme.typography.labelSmall,
                            color = LivingPalette.Quiet,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .size(Tokens.TouchTarget)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClickLabel = "Filter tray apps") {
                                    onTraySearchingChange(true)
                                }
                                .testTag("side-panel-tray-search-toggle"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Search, null, tint = GlassPalette.PrimaryCyan, modifier = Modifier.size(Tokens.IconSmall))
                        }
                    }
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(cols),
                    state = trayGridState,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(desiredTrayGridH)
                        .onGloballyPositioned { coords ->
                            trayBoundsInEdit = Rect(
                                coords.positionInRoot() - editRootInWindow,
                                Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                            )
                        }
                        .testTag("side-panel-tray-grid"),
                ) {
                    itemsIndexed(
                        items = trayApps,
                        key = { _, app -> "tray:${app.packageName}" },
                    ) { _, app ->
                        val key = "app:${app.packageName}"
                        val isDraggedFromTray = activeDrag?.itemKey == key || settling?.itemKey == key
                        AppCell(
                            app = app,
                            held = false,
                            highlighted = false,
                            showLabel = showAppNames,
                            onTap = {},
                            onLongPress = {},
                            iconAlpha = { if (isDraggedFromTray) 0.25f else 1f },
                            tagPrefix = "side-panel-tray-app",
                            interactive = false,
                            onIconBounds = { rect ->
                                iconTopLeftByKey[key] = rect.topLeft - editRootInWindow
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics {
                                    role = Role.Button
                                    contentDescription = app.label
                                    onClick("Add ${app.label}") {
                                        onAddApp(app.packageName)
                                        true
                                    }
                                },
                        )
                    }
                }

                if (letters.isNotEmpty() && trayQuery.isEmpty()) {
                    val activeFirstLetter = trayApps.getOrNull(trayGridState.firstVisibleItemIndex)
                        ?.label?.firstOrNull()?.uppercaseChar()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(Tokens.SidePill.LetterStripHeight)
                            .pointerInput(letters, trayApps) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    fun jump(x: Float) {
                                        if (size.width <= 0 || letters.isEmpty()) return
                                        val idx = ((x / size.width.toFloat()) * letters.size).toInt().coerceIn(0, letters.lastIndex)
                                        val letter = letters[idx]
                                        val targetIdx = trayApps.indexOfFirst { it.label.startsWith(letter, ignoreCase = true) }
                                        if (targetIdx >= 0) {
                                            scope.launch { trayGridState.scrollToItem(targetIdx) }
                                        }
                                    }
                                    down.consume()
                                    jump(down.position.x)
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        c.consume()
                                        if (!c.pressed) break
                                        jump(c.position.x)
                                    }
                                }
                            }
                            .testTag("side-panel-tray-letters"),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (letter in letters) {
                            val isCurrent = letter == activeFirstLetter
                            Text(
                                text = letter.toString(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = if (isCurrent) GlassPalette.PrimaryCyan else LivingPalette.Quiet,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .weight(1f)
                                    .semantics {
                                        contentDescription = "Letter $letter"
                                        onClick("Jump to $letter") {
                                            val targetIdx = trayApps.indexOfFirst { it.label.startsWith(letter, ignoreCase = true) }
                                            if (targetIdx >= 0) scope.launch { trayGridState.scrollToItem(targetIdx) }
                                            true
                                        }
                                    }
                                    .testTag("side-panel-tray-letter-$letter"),
                            )
                        }
                    }
                }
            }
        }

        // Floating dragged icon drawn above grid, ruler, and tray — follows finger exactly with zero tween.
        val liveDrag = activeDrag
        if (liveDrag != null && liveDrag.origin != null) {
            val topLeft = liveDrag.pointerInRoot - liveDrag.grabOffset
            FloatingDraggedIcon(
                origin = liveDrag.origin,
                byPkg = byPkg,
                modifier = Modifier
                    .zIndex(10f)
                    .offset { IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()) }
                    .graphicsLayer {
                        scaleX = 1.14f
                        scaleY = 1.14f
                    }
                    .shadow(12.dp, CircleShape, clip = false)
                    .testTag("side-panel-floating-drag-icon"),
            )
        } else {
            val glide = settling
            if (glide != null) {
                val p = settleAnim.value
                val x = glide.fromTopLeft.x + (glide.toTopLeft.x - glide.fromTopLeft.x) * p
                val y = glide.fromTopLeft.y + (glide.toTopLeft.y - glide.fromTopLeft.y) * p
                FloatingDraggedIcon(
                    origin = glide.origin,
                    byPkg = byPkg,
                    modifier = Modifier
                        .zIndex(10f)
                        .offset { IntOffset(x.roundToInt(), y.roundToInt()) },
                )
            }
        }
    }
}

@Composable
private fun rememberWaveOffset(
    key: String,
    currentIndex: Int,
    targetIndex: Int,
    active: Boolean,
    flows: Boolean,
    cols: Int,
): IntOffset {
    var prevIndex by remember(key) { mutableIntStateOf(currentIndex) }
    val offsetAnim = remember(key) { Animatable(Offset.Zero, Offset.VectorConverter) }
    val density = LocalDensity.current
    val cellW = with(density) { Tokens.SidePill.GridCellWidth.toPx() }
    val cellH = with(density) { Tokens.SidePill.GridCellHeight.toPx() }

    LaunchedEffect(currentIndex, active, flows) {
        val old = prevIndex
        prevIndex = currentIndex
        if (!active || !flows || old == currentIndex) {
            if (!active) offsetAnim.snapTo(Offset.Zero)
            return@LaunchedEffect
        }
        val oldCol = old % cols
        val oldRow = old / cols
        val newCol = currentIndex % cols
        val newRow = currentIndex / cols
        val delta = Offset((oldCol - newCol) * cellW, (oldRow - newRow) * cellH)
        offsetAnim.snapTo(delta)
        val distance = if (targetIndex >= 0) abs(currentIndex - targetIndex) else 1
        delay((distance * Tokens.SidePill.WAVE_STEP_MS).coerceAtMost(110).toLong())
        offsetAnim.animateTo(Offset.Zero, tween(Tokens.SidePill.WAVE_MOVE_MS, easing = FastOutSlowInEasing))
    }

    val v = offsetAnim.value
    return IntOffset(v.x.roundToInt(), v.y.roundToInt())
}

@Composable
private fun FloatingDraggedIcon(
    origin: EditDragOrigin,
    byPkg: Map<String, PinnedAppInfo>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(Tokens.SidePill.GridIcon)
            .clip(CircleShape)
            .background(PillPalette.ChoiceTrack, CircleShape)
            .border(Tokens.Stroke, PillPalette.HighlightEdge, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        when (origin) {
            is EditDragOrigin.Tray -> DrawAppIconContent(origin.app)
            is EditDragOrigin.Grid -> when (val e = origin.entry) {
                is SidePanelEntry.App -> byPkg[e.packageName]?.let { DrawAppIconContent(it) }
                is SidePanelEntry.Folder -> {
                    val preview = e.packages.mapNotNull { byPkg[it] }.take(4)
                    FolderMiniIconsGrid(preview)
                }
            }
        }
    }
}

@Composable
private fun DrawAppIconContent(app: PinnedAppInfo) {
    val bmp = app.iconBitmap
    if (bmp != null && !bmp.isRecycled) {
        Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
    } else {
        Text(
            text = app.label.take(1).uppercase(),
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun MinusBadgeButton(
    label: String,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(Tokens.TouchTarget)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(Tokens.SidePill.MinusBadge)
                .clip(CircleShape)
                .background(LivingPalette.Obsidian, CircleShape)
                .border(Tokens.Hairline, PillPalette.SpeakerWhite, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.Remove,
                contentDescription = null,
                tint = PillPalette.SpeakerWhite,
                modifier = Modifier.size(Tokens.SidePill.FolderMiniIcon),
            )
        }
    }
}
