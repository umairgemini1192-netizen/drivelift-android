package com.drivelift.app.feature.sidepanel

import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LivingFitText
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingRuler
import com.drivelift.app.ui.PillPalette
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.rememberAppHaptics
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Active in-memory drag state in Edit mode; cancelled drags discard this and change nothing. */
data class EditDragState(
    val sourceIndex: Int,
    val pointerInRoot: Offset,
    val hoverIndex: Int?,
    val hoverCreatesFolder: Boolean,
)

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
    onRemoveApp: (String) -> Unit,
    onRequestRemoveFolder: (SidePanelEntry.Folder) -> Unit,
    onAddApp: (String) -> Unit,
    confirmRemoveFolder: SidePanelEntry.Folder?,
    onConfirmRemoveFolder: (String) -> Unit,
    onCancelRemoveFolder: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberAppHaptics()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val gridScroll = rememberScrollState()
    val trayScroll = rememberScrollState()

    val slotRects = remember { mutableStateMapOf<Int, Rect>() }
    var gridBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    var draftEntries by remember(entries) { mutableStateOf(entries) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    val letterOffsets = remember { mutableStateMapOf<Char, Int>() }

    // Cancel drag safely whenever caller clears activeDrag (for example via Back).
    LaunchedEffect(activeDrag) {
        if (activeDrag == null) {
            draftEntries = entries
            dragDelta = Offset.Zero
        }
    }

    val edgePx = with(density) { Tokens.SidePill.EditDragEdge.toPx() }
    val latestDrag by rememberUpdatedState(activeDrag)
    val displayedEntries = if (activeDrag != null) draftEntries else entries

    Column(modifier.fillMaxSize().testTag("side-panel-edit-page")) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    gridBoundsInRoot = Rect(
                        coords.positionInRoot(),
                        Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                    )
                },
        ) {
            val totalCount = displayedEntries.size
            val rows = ((totalCount + cols - 1) / cols).coerceAtLeast(1)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(gridScroll),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                for (r in 0 until rows) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        for (c in 0 until cols) {
                            val idx = r * cols + c
                            if (idx < displayedEntries.size) {
                                val entry = displayedEntries[idx]
                                val isDragged = activeDrag?.sourceIndex == idx
                                val isFolderTarget = activeDrag?.hoverCreatesFolder == true && activeDrag.hoverIndex == idx
                                val shiftOffset by animateIntOffsetAsState(
                                    targetValue = if (isDragged) {
                                        IntOffset(dragDelta.x.roundToInt(), dragDelta.y.roundToInt())
                                    } else {
                                        IntOffset.Zero
                                    },
                                    animationSpec = tween(Tokens.Living.WORD_MS),
                                    label = "edit-wave",
                                )
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .zIndex(if (isDragged) 2f else 0f)
                                        .offset { shiftOffset }
                                        .onGloballyPositioned { coords ->
                                            val pos = coords.positionInRoot()
                                            slotRects[idx] = Rect(
                                                pos,
                                                Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                            )
                                        }
                                        .pointerInput(entries, idx) {
                                            detectDragGesturesAfterLongPress(
                                                onDragStart = { startOffset ->
                                                    val base = slotRects[idx] ?: Rect.Zero
                                                    draftEntries = entries
                                                    dragDelta = Offset.Zero
                                                    haptics.confirm()
                                                    onActiveDragChange(
                                                        EditDragState(
                                                            sourceIndex = idx,
                                                            pointerInRoot = base.topLeft + startOffset,
                                                            hoverIndex = null,
                                                            hoverCreatesFolder = false,
                                                        ),
                                                    )
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    dragDelta += dragAmount
                                                    val base = slotRects[idx] ?: return@detectDragGesturesAfterLongPress
                                                    val pointer = base.topLeft + change.position
                                                    // Auto-scroll near top or bottom edges while dragging.
                                                    if (gridBoundsInRoot != Rect.Zero) {
                                                        when {
                                                            pointer.y < gridBoundsInRoot.top + edgePx ->
                                                                scope.launch { gridScroll.scrollTo((gridScroll.value - 24).coerceAtLeast(0)) }
                                                            pointer.y > gridBoundsInRoot.bottom - edgePx ->
                                                                scope.launch { gridScroll.scrollTo((gridScroll.value + 24).coerceAtMost(gridScroll.maxValue)) }
                                                        }
                                                    }
                                                    val hit = slotRects.entries.firstOrNull { (slotIdx, rect) ->
                                                        slotIdx != idx && rect.contains(pointer)
                                                    }
                                                    val createsFolder = if (hit != null && draftEntries[idx] is SidePanelEntry.App) {
                                                        val rect = hit.value
                                                        val insetX = rect.width * 0.22f
                                                        val insetY = rect.height * 0.22f
                                                        pointer.x in (rect.left + insetX)..(rect.right - insetX) &&
                                                            pointer.y in (rect.top + insetY)..(rect.bottom - insetY)
                                                    } else {
                                                        false
                                                    }
                                                    onActiveDragChange(
                                                        EditDragState(
                                                            sourceIndex = idx,
                                                            pointerInRoot = pointer,
                                                            hoverIndex = hit?.key,
                                                            hoverCreatesFolder = createsFolder,
                                                        ),
                                                    )
                                                },
                                                onDragCancel = {
                                                    draftEntries = entries
                                                    dragDelta = Offset.Zero
                                                    onActiveDragChange(null)
                                                },
                                                onDragEnd = {
                                                    val drag = latestDrag
                                                    val target = drag?.hoverIndex
                                                    if (drag != null && target != null && target != drag.sourceIndex) {
                                                        if (drag.hoverCreatesFolder) {
                                                            onCreateOrAddFolder(drag.sourceIndex, target)
                                                        } else {
                                                            onReorder(drag.sourceIndex, target)
                                                        }
                                                    }
                                                    dragDelta = Offset.Zero
                                                    onActiveDragChange(null)
                                                },
                                            )
                                        }
                                        .then(
                                            if (isFolderTarget) {
                                                Modifier
                                                    .clip(Tokens.PanelShape)
                                                    .background(PillPalette.HighlightFill, Tokens.PanelShape)
                                                    .border(Tokens.Stroke, PillPalette.HighlightEdge, Tokens.PanelShape)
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
                                                    held = isDragged,
                                                    highlighted = false,
                                                    showLabel = showAppNames,
                                                    onTap = {},
                                                    onLongPress = {},
                                                    iconAlpha = { 1f },
                                                    tagPrefix = "side-panel-edit-app",
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                                MinusBadgeButton(
                                                    label = "Remove ${app.label}",
                                                    onClick = { onRemoveApp(app.packageName) },
                                                    tag = "side-panel-minus-${app.packageName}",
                                                    modifier = Modifier.align(Alignment.TopEnd),
                                                )
                                            }
                                        }
                                        is SidePanelEntry.Folder -> {
                                            FolderCell(
                                                folder = entry,
                                                byPkg = byPkg,
                                                held = isDragged,
                                                highlighted = isFolderTarget,
                                                showLabel = showAppNames,
                                                onTap = {},
                                                onLongPress = {},
                                                iconAlpha = { 1f },
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                            MinusBadgeButton(
                                                label = "Remove folder ${entry.name}",
                                                onClick = { onRequestRemoveFolder(entry) },
                                                tag = "side-panel-minus-folder-${entry.id}",
                                                modifier = Modifier.align(Alignment.TopEnd),
                                            )
                                        }
                                    }
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            if (confirmRemoveFolder != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(PillPalette.SpeakerScrim)
                        .clickable(onClick = onCancelRemoveFolder),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = Tokens.Medium)
                            .clip(Tokens.SidePill.PopupShape)
                            .background(PillPalette.MenuSurface, Tokens.SidePill.PopupShape)
                            .border(Tokens.Hairline, PillPalette.HighlightEdge.copy(alpha = 0.55f), Tokens.SidePill.PopupShape)
                            .padding(Tokens.Medium)
                            .testTag("side-panel-remove-folder-dialog"),
                    ) {
                        Text(
                            text = "Remove ${confirmRemoveFolder.name}?",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(Tokens.Tiny))
                        Text(
                            text = "Its apps will also leave the side panel.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LivingPalette.Quiet,
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(top = Tokens.Small),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Box(
                                Modifier
                                    .heightIn(min = Tokens.TouchTarget)
                                    .clip(Tokens.PillShape)
                                    .clickable(role = Role.Button, onClick = onCancelRemoveFolder)
                                    .padding(horizontal = Tokens.Medium),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Cancel", style = MaterialTheme.typography.labelLarge, color = LivingPalette.Quiet)
                            }
                            Box(
                                Modifier
                                    .heightIn(min = Tokens.TouchTarget)
                                    .clip(Tokens.PillShape)
                                    .clickable(role = Role.Button) { onConfirmRemoveFolder(confirmRemoveFolder.id) }
                                    .padding(horizontal = Tokens.Medium)
                                    .testTag("side-panel-confirm-remove-folder"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "Remove",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = GlassPalette.DestructiveRed,
                                )
                            }
                        }
                    }
                }
            }
        }

        LivingRuler(Modifier.padding(vertical = Tokens.Tiny))

        // Bottom "All apps" tray with search toggle and A-Z letter strip.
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

        Column(Modifier.fillMaxWidth().heightIn(max = Tokens.SidePill.TrayHeight)) {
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
                    text = "tap or drag up",
                    style = MaterialTheme.typography.labelSmall,
                    color = LivingPalette.Quiet,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(Tokens.TouchTarget)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClickLabel = "Filter tray apps") {
                            onTraySearchingChange(!traySearching)
                            if (traySearching) onTrayQueryChange("")
                        }
                        .testTag("side-panel-tray-search-toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Search, null, tint = GlassPalette.PrimaryCyan, modifier = Modifier.size(Tokens.IconSmall))
                }
            }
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
                Spacer(Modifier.height(Tokens.Tiny))
            }
            val trayRows = (trayApps.size + cols - 1) / cols
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(trayScroll),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                for (r in 0 until trayRows) {
                    val rowFirstChar = trayApps.getOrNull(r * cols)?.label?.firstOrNull()?.uppercaseChar()
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                if (rowFirstChar != null && rowFirstChar !in letterOffsets) {
                                    letterOffsets[rowFirstChar] = coords.positionInRoot().y.roundToInt()
                                }
                            },
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        for (c in 0 until cols) {
                            val idx = r * cols + c
                            if (idx < trayApps.size) {
                                val app = trayApps[idx]
                                AppCell(
                                    app = app,
                                    held = false,
                                    highlighted = false,
                                    showLabel = showAppNames,
                                    onTap = { onAddApp(app.packageName) },
                                    onLongPress = { onAddApp(app.packageName) },
                                    iconAlpha = { 1f },
                                    tagPrefix = "side-panel-tray-app",
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            if (letters.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(Tokens.SidePill.LetterStripHeight)
                        .testTag("side-panel-tray-letters"),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (letter in letters.take(18)) {
                        Text(
                            text = letter.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = LivingPalette.Quiet,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(role = Role.Button, onClickLabel = "Jump to $letter") {
                                    val targetIdx = trayApps.indexOfFirst { it.label.startsWith(letter, ignoreCase = true) }
                                    if (targetIdx >= 0 && trayRows > 1) {
                                        val row = targetIdx / cols
                                        val fraction = row.toFloat() / (trayRows - 1).coerceAtLeast(1)
                                        scope.launch { trayScroll.scrollTo((fraction * trayScroll.maxValue).roundToInt()) }
                                    }
                                },
                        )
                    }
                }
            }
        }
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
        contentAlignment = Alignment.TopEnd,
    ) {
        Box(
            Modifier
                .padding(Tokens.GridGap)
                .size(Tokens.SidePill.MinusBadge)
                .clip(CircleShape)
                .background(GlassPalette.DestructiveRed, CircleShape)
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
