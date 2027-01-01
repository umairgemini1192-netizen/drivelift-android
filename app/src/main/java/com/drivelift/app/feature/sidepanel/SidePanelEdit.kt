package com.drivelift.app.feature.sidepanel

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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

/**
 * What an Edit drag has decided so far; cancelled drags discard this and change nothing. The finger's
 * position is kept beside it, so a moving finger redraws only the floating icon and not the panel.
 */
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

/** An icon on its way from the finger to its place. With no [fixedTo] it follows its own cell. */
private class SettlingIcon(
    val origin: EditDragOrigin,
    val itemKey: String,
    val from: Offset,
    val fixedTo: Offset?,
) {
    val progress = Animatable(0f)
}

/** Key of the dashed Add cell that closes the Edit grid. */
private const val EDIT_ADD_KEY = "add"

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
    currentDrag: () -> EditDragState? = { activeDrag },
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
    val minusCenterByKey = remember { mutableStateMapOf<String, Offset>() }
    val iconTopLeftByKey = remember { mutableStateMapOf<String, Offset>() }

    // The finger, read only while placing the floating icon and by the gesture itself.
    var dragPointer by remember { mutableStateOf(activeDrag?.pointerInRoot ?: Offset.Zero) }
    var draftEntries by remember { mutableStateOf(entries) }
    var lastDrag by remember { mutableStateOf<EditDragState?>(null) }
    // Resting over the middle of a cell lights a folder; resting anywhere else moves the others aside.
    var dwellCandidateKey by remember { mutableStateOf<String?>(null) }
    var dwellCandidateIndex by remember { mutableStateOf<Int?>(null) }
    var moveCandidateId by remember { mutableStateOf<String?>(null) }
    var moveCandidateIndex by remember { mutableStateOf<Int?>(null) }
    var lastMovedTargetIndex by remember { mutableIntStateOf(-1) }
    var settling by remember { mutableStateOf<SettlingIcon?>(null) }

    val edgePx = with(density) { Tokens.SidePill.EditDragEdge.toPx() }
    val iconSizePx = with(density) { Tokens.SidePill.GridIcon.toPx() }
    val minusNearPx = with(density) { Tokens.SidePill.MinusReachIn.toPx() }
    val minusFarPx = with(density) { Tokens.SidePill.MinusReachOut.toPx() }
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
    val latestOnRemoveApp by rememberUpdatedState(onRemoveApp)
    val latestOnRequestRemoveFolder by rememberUpdatedState(onRequestRemoveFolder)
    val latestTrayApps by rememberUpdatedState(trayApps)
    val latestGridBounds by rememberUpdatedState(gridBoundsInEdit)
    val latestTrayBounds by rememberUpdatedState(trayBoundsInEdit)
    val latestFlows by rememberUpdatedState(flows)

    // Keep draft synchronized with persisted entries when idle.
    LaunchedEffect(entries, activeDrag == null) {
        if (activeDrag == null) draftEntries = entries
    }

    fun clearCandidates() {
        dwellCandidateKey = null
        dwellCandidateIndex = null
        moveCandidateId = null
        moveCandidateIndex = null
    }

    /** Lets the floating icon glide from the finger to its place; it starts in this very frame. */
    fun settle(icon: SettlingIcon) {
        settling = icon
        scope.launch {
            if (latestFlows) {
                icon.progress.animateTo(1f, tween(Tokens.SidePill.DRAG_GLIDE_MS, easing = FastOutSlowInEasing))
            } else {
                icon.progress.snapTo(1f)
            }
            if (settling === icon) settling = null
        }
    }

    // Back or a gesture taken by the system ends the drag without a drop: the icon glides home.
    LaunchedEffect(activeDrag) {
        val prev = lastDrag
        if (activeDrag == null && prev != null) {
            clearCandidates()
            draftEntries = entries
            lastDrag = null
            val origin = prev.origin
            if (origin != null) {
                settle(
                    SettlingIcon(
                        origin = origin,
                        itemKey = prev.itemKey,
                        from = dragPointer - prev.grabOffset,
                        fixedTo = prev.originIconTopLeft.takeIf { origin is EditDragOrigin.Tray },
                    ),
                )
            }
        }
    }

    fun itemRectInContainer(info: LazyGridItemInfo, container: Rect): Rect = Rect(
        offset = container.topLeft + Offset(info.offset.x.toFloat(), info.offset.y.toFloat()),
        size = Size(info.size.width.toFloat(), info.size.height.toFloat()),
    )

    fun moveDraftEntry(drag: EditDragState, targetIndex: Int) {
        val current = draftEntries.toMutableList()
        val existingIdx = current.indexOfFirst { editEntryKey(it) == drag.itemKey }
        val origin = drag.origin
        val item = when {
            existingIdx >= 0 -> current[existingIdx]
            origin is EditDragOrigin.Tray -> SidePanelEntry.App(origin.app.packageName)
            else -> return
        }
        if (existingIdx >= 0) current.removeAt(existingIdx)
        val clamped = targetIndex.coerceIn(0, current.size)
        if (existingIdx == clamped) return
        current.add(clamped, item)
        // The grid would otherwise scroll along when its first visible cell is the one that moves.
        editGridState.requestScrollToItem(
            editGridState.firstVisibleItemIndex,
            editGridState.firstVisibleItemScrollOffset,
        )
        lastMovedTargetIndex = clamped
        draftEntries = current
    }

    fun removeTrayDraftIfPresent(drag: EditDragState) {
        if (drag.origin is EditDragOrigin.Tray && draftEntries.any { editEntryKey(it) == drag.itemKey }) {
            draftEntries = draftEntries.filterNot { editEntryKey(it) == drag.itemKey }
        }
    }

    fun publish(updated: EditDragState) {
        lastDrag = updated
        onActiveDragChange(updated)
    }

    /** Works out what the finger is over. It never revives a drag that Back has just ended. */
    fun updateHoverAt(pointer: Offset) {
        val drag = currentDrag() ?: return
        dragPointer = pointer
        val gridRect = latestGridBounds
        val fromTray = drag.origin is EditDragOrigin.Tray
        val isDraggedApp = fromTray || (drag.origin as? EditDragOrigin.Grid)?.entry is SidePanelEntry.App
        val nothing = drag.copy(hoverIndex = null, hoverCreatesFolder = false, folderTargetKey = null)

        // A tray app over the tray has no place in the grid yet, or gives it back.
        if (fromTray && pointer.y > gridRect.bottom + edgePx * 0.25f) {
            clearCandidates()
            removeTrayDraftIfPresent(drag)
            publish(nothing)
            return
        }

        fun offerMove(id: String, index: Int) {
            dwellCandidateKey = null
            dwellCandidateIndex = null
            if (draftEntries.indexOfFirst { editEntryKey(it) == drag.itemKey } == index) {
                moveCandidateId = null
                moveCandidateIndex = null
            } else if (moveCandidateId != id) {
                moveCandidateId = id
                moveCandidateIndex = index
            }
            publish(nothing.copy(hoverIndex = index))
        }

        val hit = editGridState.layoutInfo.visibleItemsInfo
            .firstOrNull { itemRectInContainer(it, gridRect).contains(pointer) }
        val hitKey = hit?.key as? String
        when {
            hit != null && hitKey == drag.itemKey -> {
                clearCandidates()
                publish(nothing.copy(hoverIndex = hit.index))
            }
            hit != null && hitKey != null && hitKey != EDIT_ADD_KEY -> {
                val rect = itemRectInContainer(hit, gridRect)
                val insetX = rect.width * 0.25f
                val insetY = rect.height * 0.22f
                val inCenter = pointer.x in (rect.left + insetX)..(rect.right - insetX) &&
                    pointer.y in (rect.top + insetY)..(rect.bottom - insetY)
                if (isDraggedApp && inCenter) {
                    moveCandidateId = null
                    moveCandidateIndex = null
                    if (dwellCandidateKey != hitKey) {
                        dwellCandidateKey = hitKey
                        dwellCandidateIndex = hit.index
                        publish(nothing.copy(hoverIndex = hit.index))
                    }
                } else {
                    offerMove("$hitKey@${hit.index}", hit.index)
                }
            }
            hit != null || gridRect.contains(pointer) -> {
                // The Add cell and the empty space after it both mean "at the end".
                val held = draftEntries.any { editEntryKey(it) == drag.itemKey }
                offerMove("end", if (held) draftEntries.lastIndex else draftEntries.size)
            }
            else -> {
                clearCandidates()
                publish(nothing)
            }
        }
    }

    // 300 ms over the middle of a cell lights it violet: a drop now makes or fills a folder.
    LaunchedEffect(activeDrag != null, dwellCandidateKey) {
        val candidate = dwellCandidateKey
        if (activeDrag == null || candidate == null) return@LaunchedEffect
        delay(Tokens.SidePill.FOLDER_HOVER_MS)
        val drag = currentDrag() ?: return@LaunchedEffect
        if (dwellCandidateKey == candidate && drag.folderTargetKey != candidate) {
            haptics.tick()
            publish(
                drag.copy(
                    hoverCreatesFolder = true,
                    folderTargetKey = candidate,
                    hoverIndex = dwellCandidateIndex,
                ),
            )
        }
    }

    // The others wait a moment before they make room, so that a slow finger can still cross the edge
    // of a cell and reach its middle.
    LaunchedEffect(activeDrag != null, moveCandidateId) {
        val candidate = moveCandidateId
        if (activeDrag == null || candidate == null) return@LaunchedEffect
        delay(Tokens.SidePill.MOVE_HOVER_MS)
        val drag = currentDrag() ?: return@LaunchedEffect
        val index = moveCandidateIndex
        if (moveCandidateId == candidate && index != null) {
            moveCandidateId = null
            moveCandidateIndex = null
            moveDraftEntry(drag, index)
        }
    }

    // The grid keeps scrolling while the finger rests near its top or bottom edge.
    LaunchedEffect(activeDrag != null) {
        if (activeDrag == null) return@LaunchedEffect
        var prevNs = 0L
        while (true) {
            val dt = withFrameNanos { ns ->
                val step = if (prevNs == 0L) 0f else ((ns - prevNs) / 1_000_000_000f).coerceIn(0f, 0.05f)
                prevNs = ns
                step
            }
            val drag = currentDrag() ?: break
            if (drag.origin == null || latestGridBounds == Rect.Zero) continue
            val y = dragPointer.y
            val top = latestGridBounds.top + edgePx
            val bottom = latestGridBounds.bottom - edgePx
            val overTray = drag.origin is EditDragOrigin.Tray && y > latestGridBounds.bottom + edgePx * 0.25f
            val speed = when {
                overTray -> 0f
                y < top && editGridState.canScrollBackward ->
                    -maxAutoScrollPxPerSec * ((top - y) / edgePx).coerceIn(0.25f, 1.5f)
                y > bottom && editGridState.canScrollForward ->
                    maxAutoScrollPxPerSec * ((y - bottom) / edgePx).coerceIn(0.25f, 1.5f)
                else -> 0f
            }
            if (speed != 0f && dt > 0f) {
                editGridState.dispatchRawDelta(speed * dt)
                updateHoverAt(dragPointer)
            }
        }
    }

    fun finishDrop(drag: EditDragState) {
        val origin = drag.origin ?: return
        val from = dragPointer - drag.grabOffset
        val targetFolderKey = drag.folderTargetKey
        val origEntries = latestEntries
        // Let go before the others have moved: the place under the finger counts all the same.
        val quickIdx = dwellCandidateIndex ?: moveCandidateIndex
        val draftIdx = draftEntries.indexOfFirst { editEntryKey(it) == drag.itemKey }
        var fixedTo: Offset? = null

        if (targetFolderKey != null) {
            fixedTo = iconTopLeftByKey[targetFolderKey] ?: from
            val targetOrigIdx = origEntries.indexOfFirst { editEntryKey(it) == targetFolderKey }
            if (targetOrigIdx >= 0) {
                when (origin) {
                    is EditDragOrigin.Grid -> onCreateOrAddFolder(origin.originalIndex, targetOrigIdx)
                    is EditDragOrigin.Tray -> onCreateOrAddFolderFromTray(origin.app.packageName, targetOrigIdx)
                }
            }
        } else {
            when (origin) {
                is EditDragOrigin.Grid -> {
                    val finalIdx = (quickIdx ?: draftIdx.takeIf { it >= 0 } ?: origin.originalIndex)
                        .coerceIn(0, origEntries.lastIndex.coerceAtLeast(0))
                    if (finalIdx != origin.originalIndex) onReorder(origin.originalIndex, finalIdx)
                }
                is EditDragOrigin.Tray -> {
                    val insertIdx = quickIdx ?: draftIdx
                    if (insertIdx >= 0) {
                        onInsertTrayAppAt(origin.app.packageName, insertIdx.coerceIn(0, origEntries.size))
                    } else {
                        fixedTo = drag.originIconTopLeft
                    }
                }
            }
        }

        // All in one step, so that no frame shows the icon twice or not at all.
        clearCandidates()
        lastDrag = null
        onActiveDragChange(null)
        settle(SettlingIcon(origin, drag.itemKey, from, fixedTo))
    }

    // Between Back and the next frame the drag is over, but its icon still stands under the finger.
    val shownDrag = activeDrag ?: lastDrag
    val displayedEntries = if (shownDrag != null) draftEntries else entries

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords -> editRootInWindow = coords.positionInRoot() }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A touch that only stops a scrolling grid is consumed and is no tap.
                    val mayTap = !down.isConsumed
                    val gridRect = latestGridBounds
                    val trayRect = latestTrayBounds
                    val onGrid = gridRect.contains(down.position)
                    val gridHit = if (onGrid) {
                        editGridState.layoutInfo.visibleItemsInfo.firstOrNull {
                            itemRectInContainer(it, gridRect).contains(down.position)
                        }
                    } else null
                    // The minus reaches outwards from the icon's corner and never over the icon's middle.
                    val minusKey = if (onGrid) {
                        editGridState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { info ->
                            val key = info.key as? String
                            val center = key?.let { minusCenterByKey[it] }
                            key?.takeIf {
                                center != null &&
                                    down.position.x - center.x in -minusNearPx..minusFarPx &&
                                    down.position.y - center.y in -minusFarPx..minusNearPx
                            }
                        }
                    } else null
                    val trayHit = if (!onGrid && trayRect.contains(down.position)) {
                        trayGridState.layoutInfo.visibleItemsInfo.firstOrNull {
                            itemRectInContainer(it, trayRect).contains(down.position)
                        }
                    } else null

                    val gridIdx = latestEntries.indexOfFirst { editEntryKey(it) == (minusKey ?: gridHit?.key) }
                    val trayApp = trayHit?.let { latestTrayApps.getOrNull(it.index) }
                    val hitOrigin: EditDragOrigin = when {
                        gridIdx >= 0 -> EditDragOrigin.Grid(gridIdx, latestEntries[gridIdx])
                        trayApp != null -> EditDragOrigin.Tray(trayApp)
                        else -> return@awaitEachGesture
                    }
                    val hitKey = when (hitOrigin) {
                        is EditDragOrigin.Grid -> editEntryKey(hitOrigin.entry)
                        is EditDragOrigin.Tray -> "app:${hitOrigin.app.packageName}"
                    }
                    val hitIconTopLeft = iconTopLeftByKey[hitKey]
                        ?: (down.position - Offset(iconSizePx / 2f, iconSizePx / 2f))

                    // Wait for long press on Main pass without consuming so normal grid scrolling works.
                    var lastPos = down.position
                    var aborted = false
                    var lifted = false
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val c = ev.changes.firstOrNull { it.id == down.id }
                            if (c == null || c.isConsumed) {
                                aborted = true
                                break
                            }
                            if (!c.pressed) {
                                lifted = true
                                break
                            }
                            lastPos = c.position
                            // The finger rested long enough before this first movement.
                            if (c.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                aborted = true
                                break
                            }
                        }
                    }
                    if (aborted) return@awaitEachGesture
                    if (lifted) {
                        if (!mayTap) return@awaitEachGesture
                        when {
                            hitOrigin is EditDragOrigin.Tray -> {
                                haptics.tick()
                                onAddApp(hitOrigin.app.packageName)
                            }
                            minusKey != null && hitOrigin is EditDragOrigin.Grid -> {
                                haptics.tick()
                                when (val entry = hitOrigin.entry) {
                                    is SidePanelEntry.App -> latestOnRemoveApp(entry.packageName)
                                    is SidePanelEntry.Folder -> latestOnRequestRemoveFolder(entry)
                                }
                            }
                        }
                        return@awaitEachGesture
                    }

                    // Long press confirmed: track on Initial pass so LazyVerticalGrid cannot cancel
                    // the gesture when the source cell scrolls out of view.
                    draftEntries = latestEntries
                    clearCandidates()
                    settling = null
                    lastMovedTargetIndex = -1
                    dragPointer = lastPos
                    val originalIndex = (hitOrigin as? EditDragOrigin.Grid)?.originalIndex
                    val startState = EditDragState(
                        sourceIndex = originalIndex ?: -1,
                        pointerInRoot = down.position,
                        hoverIndex = originalIndex,
                        origin = hitOrigin,
                        itemKey = hitKey,
                        originIconTopLeft = hitIconTopLeft,
                        grabOffset = down.position - hitIconTopLeft,
                    )
                    haptics.confirm()
                    publish(startState)
                    if ((lastPos - down.position).getDistance() > 1f) updateHoverAt(lastPos)

                    while (true) {
                        val ev = awaitPointerEvent(PointerEventPass.Initial)
                        val c = ev.changes.firstOrNull { it.id == down.id }
                        // The system takes a gesture away by sending the lift already consumed.
                        val taken = c == null || (!c.pressed && c.isConsumed)
                        ev.changes.forEach { it.consume() }
                        val drag = currentDrag()
                        if (drag == null) {
                            // Back ended this drag: the same finger does nothing more until it lifts.
                            if (taken || ev.changes.none { it.pressed }) break
                            continue
                        }
                        if (c == null || taken) {
                            onActiveDragChange(null)
                            break
                        }
                        if (!c.pressed) {
                            finishDrop(drag)
                            break
                        }
                        updateHoverAt(c.position)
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
                    val isDragged = shownDrag?.itemKey == key || settling?.itemKey == key
                    val isFolderTarget = activeDrag?.folderTargetKey == key
                    // The others give way as a wave that spreads from the place that opened up.
                    val waveDelay = if (shownDrag != null && lastMovedTargetIndex >= 0) {
                        (abs(idx - lastMovedTargetIndex) * Tokens.SidePill.WAVE_STEP_MS)
                            .coerceAtMost(Tokens.SidePill.WAVE_MAX_DELAY_MS)
                    } else {
                        0
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragged) 0f else 1f)
                            .animateItem(
                                fadeInSpec = null,
                                placementSpec = if (flows && !isDragged) {
                                    tween(Tokens.SidePill.WAVE_MOVE_MS, delayMillis = waveDelay, easing = FastOutSlowInEasing)
                                } else {
                                    null
                                },
                                fadeOutSpec = null,
                            )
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
                                        MinusBadge(
                                            label = "Remove ${app.label}",
                                            onRemove = { onRemoveApp(app.packageName) },
                                            tag = "side-panel-minus-${app.packageName}",
                                            modifier = Modifier
                                                .align(Alignment.TopCenter)
                                                .offset(x = 15.dp, y = (-11).dp)
                                                .onGloballyPositioned { coords ->
                                                    val pos = coords.positionInRoot() - editRootInWindow
                                                    minusCenterByKey[key] = Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f)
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
                                    MinusBadge(
                                        label = "Remove folder ${entry.name}",
                                        onRemove = { onRequestRemoveFolder(entry) },
                                        tag = "side-panel-minus-folder-${entry.id}",
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .offset(x = 15.dp, y = (-11).dp)
                                            .onGloballyPositioned { coords ->
                                                val pos = coords.positionInRoot() - editRootInWindow
                                                minusCenterByKey[key] = Offset(pos.x + coords.size.width / 2f, pos.y + coords.size.height / 2f)
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = EDIT_ADD_KEY) {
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
                        val isDraggedFromTray = shownDrag?.itemKey == key || settling?.itemKey == key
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

        // The held icon floats above grid, ruler and tray. Its place is read while placing, so it stays
        // exactly under the finger on every frame, then glides into its cell.
        val glide = settling.takeIf { shownDrag == null }
        val floating = shownDrag?.origin ?: glide?.origin
        if (floating != null) {
            FloatingDraggedIcon(
                origin = floating,
                byPkg = byPkg,
                modifier = Modifier
                    .zIndex(10f)
                    .offset {
                        val at = if (glide != null) {
                            val to = glide.fixedTo ?: iconTopLeftByKey[glide.itemKey] ?: glide.from
                            glide.from + (to - glide.from) * glide.progress.value
                        } else {
                            dragPointer - (shownDrag?.grabOffset ?: Offset.Zero)
                        }
                        IntOffset(at.x.roundToInt(), at.y.roundToInt())
                    }
                    .graphicsLayer {
                        val lift = Tokens.SidePill.DRAG_LIFT * (1f - (glide?.progress?.value ?: 0f))
                        scaleX = 1f + lift
                        scaleY = 1f + lift
                    }
                    .shadow(12.dp, CircleShape, clip = false)
                    .then(if (glide == null) Modifier.testTag("side-panel-floating-drag-icon") else Modifier),
            )
        }
    }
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

/** The drawn minus with its TalkBack action. The page's own gesture reads taps, so a drag can start here too. */
@Composable
private fun MinusBadge(
    label: String,
    onRemove: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(Tokens.TouchTarget)
            .semantics {
                role = Role.Button
                contentDescription = label
                onClick(label) {
                    onRemove()
                    true
                }
            }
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
