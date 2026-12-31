package com.drivelift.app.feature.sidepanel

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Output
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsState
import com.drivelift.app.feature.cockpit.hardware.TorchUiState
import com.drivelift.app.feature.cockpit.ui.rememberLivingClock
import com.drivelift.app.feature.volumebubble.PanelStart
import com.drivelift.app.feature.volumebubble.PillCanvas
import com.drivelift.app.feature.volumebubble.PillSize
import com.drivelift.app.feature.volumebubble.PillVisualState
import com.drivelift.app.feature.volumebubble.SidePanelPage
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LiquidShape
import com.drivelift.app.ui.LivingChoice
import com.drivelift.app.ui.LivingFitText
import com.drivelift.app.ui.LivingLiquid
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingRuler
import com.drivelift.app.ui.LocalMotionLevel
import com.drivelift.app.ui.MotionKit
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.PillPalette
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.arrives
import com.drivelift.app.ui.liquidRuns
import com.drivelift.app.ui.livingBody
import com.drivelift.app.ui.livingBorderLight
import com.drivelift.app.ui.livingRamp
import com.drivelift.app.ui.livingSpringAt
import com.drivelift.app.ui.rememberAppHaptics
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Which sub-view of the side panel Settings flow is open. */
enum class SidePanelSettingsPageMode { NONE, MAIN, MORE }

/** Which cell was long-pressed so holding an app in Recent lights only that cell, not its grid twin. */
enum class HeldSource { RECENT, GRID, FOLDER, SEARCH }

internal data class HeldTarget(
    val packageName: String,
    val source: HeldSource,
    val folderId: String? = null,
    val rootIndex: Int? = null,
    val slotBoundsInPanel: Rect = Rect.Zero,
)

/** Singular-safe header subtitle counting every app (root + inside folders) and every folder. */
internal fun formatPanelSubtitle(appCount: Int, folderCount: Int): String {
    val appsPart = if (appCount == 1) "1 app" else "$appCount apps"
    if (folderCount <= 0) return appsPart
    val foldersPart = if (folderCount == 1) "1 folder" else "$folderCount folders"
    return "$appsPart, $foldersPart"
}

/**
 * Full side panel (PR B): Apps with folders, in-place folder sheet, beside-cell hold menu with
 * Split screen / Move or remove / App info, Edit mode with wave drag + tray + letter strip,
 * Tools page reusing Cockpit's 4 LivingSwitches + 12 tools, and Settings / More settings with a
 * live preview of the real pill.
 */
@Composable
fun SidePanel(
    apps: List<PinnedAppInfo>,
    recentApps: List<PinnedAppInfo>,
    allApps: List<PinnedAppInfo>,
    onRightEdge: Boolean,
    onLaunchApp: (String) -> Unit,
    onAddApp: (String) -> Unit,
    onRemoveApp: (String) -> Unit,
    onAppInfo: (String) -> Unit,
    onClose: () -> Unit,
    start: PanelStart? = null,
    leave: Boolean = false,
    blursBehind: Boolean = true,
    onMorph: (Float) -> Unit = {},
    entries: List<SidePanelEntry> = apps.map { SidePanelEntry.App(it.packageName) },
    onSplitScreenApp: (String) -> Unit = onLaunchApp,
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    onMoveEntryBy: (index: Int, delta: Int) -> Unit = { _, _ -> },
    onCreateOrAddFolder: (sourceIndex: Int, targetIndex: Int) -> Unit = { _, _ -> },
    onAddAppToFolder: (folderId: String, packageName: String) -> Unit = { _, _ -> },
    onTakeOutOfFolder: (folderId: String, packageName: String) -> Unit = { _, _ -> },
    onMoveAppInFolderBy: (folderId: String, packageName: String, delta: Int) -> Unit = { _, _, _ -> },
    onRenameFolder: (folderId: String, name: String) -> Unit = { _, _ -> },
    onRemoveFolder: (folderId: String) -> Unit = {},
    quickControls: CockpitQuickControlsState = CockpitQuickControlsState(),
    torchState: TorchUiState = TorchUiState(),
    accessibilityRunning: Boolean = false,
    switchActions: SidePanelSwitchActions = SidePanelSwitchActions(),
    onTapTool: (SidePanelTool) -> Unit = {},
    onOpenAccessibilitySettings: () -> Unit = {},
    settingsState: SidePanelSettingsState = SidePanelSettingsState(onRight = onRightEdge),
    settingsActions: SidePanelSettingsActions = SidePanelSettingsActions(),
    initialPage: SidePanelPage = settingsState.firstPage,
    initialSearchQuery: String = "",
    initialHeldPackage: String? = null,
    initialAdding: Boolean = false,
    initialOpenFolderId: String? = null,
    initialRenamingFolder: Boolean = false,
    initialEditing: Boolean = false,
    initialSettingsPage: SidePanelSettingsPageMode = SidePanelSettingsPageMode.NONE,
    initialHoldSubmenu: Boolean = false,
    initialActiveDrag: EditDragState? = null,
    initialHeldSource: HeldSource = HeldSource.GRID,
    initialHeldFolderId: String? = null,
) {
    val level = LocalMotionLevel.current
    val flows = MotionKit.playEntrances && level != MotionLevel.STILL
    val liquid = flows && level == MotionLevel.FULL && liquidRuns()
    val openMs = if (level == MotionLevel.CALM) Tokens.Living.CALM_MS * 2 else Tokens.Living.OPEN_MS
    val closeMs = if (level == MotionLevel.CALM) Tokens.Living.CALM_MS else Tokens.Living.CLOSE_MS

    var leaving by remember { mutableStateOf(false) }
    val goes = leaving || leave
    val time = remember { Animatable(if (flows) 0f else Tokens.Living.OPEN_SECONDS) }
    var closing by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)

    LaunchedEffect(goes) {
        if (goes) {
            if (flows) {
                closing = true
                time.snapTo(0f)
                time.animateTo(closeMs / 1_000f, tween(closeMs, easing = LinearEasing))
            }
            close()
        } else {
            if (closing) {
                closing = false
                time.snapTo(0f)
            }
            if (time.value < Tokens.Living.OPEN_SECONDS) {
                time.animateTo(Tokens.Living.OPEN_SECONDS, tween(openMs, easing = LinearEasing))
            }
        }
    }

    val settled by remember { derivedStateOf { !closing && time.value >= Tokens.Living.OPEN_SECONDS } }
    val report by rememberUpdatedState(onMorph)
    LaunchedEffect(Unit) {
        snapshotFlow {
            if (closing) 1f - livingRamp(time.value, 0.08f, 0.42f)
            else if (flows) livingRamp(time.value, 0.02f, 0.42f)
            else 1f
        }.collect { report(it) }
    }

    val density = LocalDensity.current
    val view = LocalView.current
    val clock = rememberLivingClock(0)
    var room by remember { mutableStateOf(Rect.Zero) }
    var rest by remember { mutableStateOf(Rect.Zero) }

    val from = remember(start, room, onRightEdge) {
        val at = IntArray(2).also(view::getLocationOnScreen)
        start?.movedBy(Offset(-at[0].toFloat(), -at[1].toFloat()))
            ?: run {
                val px = density.density
                val r = Tokens.SidePill.MEDIUM_R_DP * px
                val cx = if (onRightEdge) room.width - r else r
                PanelStart(Rect(cx - r, room.height / 3f, cx + r, room.height / 3f + Tokens.SidePill.MEDIUM_HEIGHT_DP * px), r)
            }
    }
    val radiusPx = with(density) { Tokens.SidePill.PanelRadius.toPx() }

    fun body(): Rect {
        if (settled) return rest
        val t = time.value
        val wide: Float
        val tall: Float
        if (closing) {
            wide = 1f - livingRamp(t, 0.05f, 0.45f)
            tall = 1f - livingRamp(t, 0f, 0.42f)
        } else {
            wide = livingSpringAt(t - 0.01f, Tokens.Living.SPREAD_WIDE_HZ, Tokens.Living.SPREAD_WIDE_DAMPING)
            tall = livingSpringAt(t - 0.07f, Tokens.Living.SPREAD_TALL_HZ, Tokens.Living.SPREAD_TALL_DAMPING)
        }
        fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
        val box = from.box
        return Rect(
            mix(box.left, rest.left, if (onRightEdge) wide else min(wide, 1f)),
            mix(box.top, rest.top, tall),
            mix(box.right, rest.right, if (onRightEdge) min(wide, 1f) else wide),
            mix(box.bottom, rest.bottom, tall),
        )
    }

    fun corner(): Float = if (settled) radiusPx else {
        val k = ((body().width - from.box.width) / (rest.width - from.box.width).coerceAtLeast(1f)).coerceIn(0f, 1f)
        from.corner + (radiusPx - from.corner) * k
    }

    fun clearAt(): Float = when {
        !flows || settled -> 1f
        !liquid -> if (closing) 1f - livingRamp(time.value, 0.36f, 0.20f) else livingRamp(time.value, 0f, 0.08f)
        closing -> 1f - livingRamp(time.value, 0f, 0.16f)
        else -> livingRamp(time.value, 0.32f, 0.34f)
    }

    val byPkg = remember(apps, allApps) {
        buildMap {
            for (a in allApps) put(a.packageName, a)
            for (a in apps) put(a.packageName, a)
        }
    }

    var page by remember { mutableStateOf(initialPage) }
    var searchQuery by remember { mutableStateOf(initialSearchQuery) }
    var searching by remember { mutableStateOf(initialSearchQuery.isNotEmpty()) }
    var heldTarget by remember {
        mutableStateOf(
            initialHeldPackage?.let { pkg ->
                val idx = if (initialHeldSource == HeldSource.GRID) {
                    entries.indexOfFirst { it is SidePanelEntry.App && it.packageName == pkg }.takeIf { it >= 0 }
                } else null
                HeldTarget(
                    packageName = pkg,
                    source = initialHeldSource,
                    folderId = initialHeldFolderId,
                    rootIndex = idx,
                )
            },
        )
    }
    var holdSubmenu by remember { mutableStateOf(initialHoldSubmenu) }
    var pickingFolderForPkg by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(initialAdding) }
    var addFilter by remember { mutableStateOf("") }
    var openFolderId by remember { mutableStateOf(initialOpenFolderId) }
    var renamingFolder by remember { mutableStateOf(initialRenamingFolder) }
    var renameDraft by remember { mutableStateOf("") }
    var addingToFolder by remember { mutableStateOf(false) }
    var addToFolderFilter by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(initialEditing) }
    var activeDrag by remember { mutableStateOf(initialActiveDrag) }
    var traySearching by remember { mutableStateOf(false) }
    var trayQuery by remember { mutableStateOf("") }
    var confirmRemoveFolder by remember { mutableStateOf<SidePanelEntry.Folder?>(null) }
    var settingsPage by remember { mutableStateOf(initialSettingsPage) }
    var toolNotice by remember { mutableStateOf<String?>(null) }

    val openFolder = remember(entries, openFolderId) {
        openFolderId?.let { id -> entries.filterIsInstance<SidePanelEntry.Folder>().firstOrNull { it.id == id } }
    }
    LaunchedEffect(openFolder) {
        if (openFolderId != null && openFolder == null) {
            openFolderId = null
            renamingFolder = false
            addingToFolder = false
        }
    }

    // Back closes strictly one layer at a time:
    // hold menu -> drag -> folder name -> folder -> tray/add -> Edit -> Settings -> search -> panel.
    val hasInnerLayer = heldTarget != null ||
        pickingFolderForPkg != null ||
        confirmRemoveFolder != null ||
        activeDrag != null ||
        renamingFolder ||
        addingToFolder ||
        openFolderId != null ||
        traySearching ||
        adding ||
        editing ||
        settingsPage != SidePanelSettingsPageMode.NONE ||
        toolNotice != null ||
        searching

    BackHandler(enabled = hasInnerLayer) {
        when {
            pickingFolderForPkg != null -> pickingFolderForPkg = null
            heldTarget != null -> {
                if (holdSubmenu) holdSubmenu = false else heldTarget = null
            }
            confirmRemoveFolder != null -> confirmRemoveFolder = null
            activeDrag != null -> activeDrag = null
            renamingFolder -> renamingFolder = false
            addingToFolder -> {
                addingToFolder = false
                addToFolderFilter = ""
            }
            openFolderId != null -> openFolderId = null
            traySearching -> {
                trayQuery = ""
                traySearching = false
            }
            adding -> {
                adding = false
                addFilter = ""
            }
            editing -> editing = false
            settingsPage == SidePanelSettingsPageMode.MORE -> settingsPage = SidePanelSettingsPageMode.MAIN
            settingsPage == SidePanelSettingsPageMode.MAIN -> settingsPage = SidePanelSettingsPageMode.NONE
            toolNotice != null -> toolNotice = null
            searching -> {
                searchQuery = ""
                searching = false
            }
        }
    }

    val totalAppCount = remember(entries) {
        entries.sumOf {
            when (it) {
                is SidePanelEntry.App -> 1
                is SidePanelEntry.Folder -> it.packages.size
            }
        }
    }
    val totalFolderCount = remember(entries) { entries.count { it is SidePanelEntry.Folder } }

    val fontScale = density.fontScale
    val isLargeText = fontScale >= Tokens.STACK_AT_FONT_SCALE
    val targetPanelHeight = if (isLargeText) Tokens.SidePill.PanelHeightLarge else Tokens.SidePill.PanelHeight
    val dim = if (blursBehind) Tokens.Living.DIM_BLUR else Tokens.Living.DIM_NO_BLUR
    val cover = if (blursBehind) Tokens.Living.VOLUME_COVER else Tokens.Living.VOLUME_COVER_NO_BLUR

    val folderSlotBounds = remember { mutableStateMapOf<String, Rect>() }
    val folderProgress = remember { Animatable(if (openFolderId != null) 1f else 0f) }
    LaunchedEffect(openFolderId) {
        if (openFolderId != null) {
            if (flows) {
                folderProgress.snapTo(0f)
                folderProgress.animateTo(1f, tween(Tokens.SidePill.FOLDER_OPEN_MS))
            } else {
                folderProgress.snapTo(1f)
            }
        } else {
            folderProgress.snapTo(0f)
        }
    }

    val outside = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { room = Rect(Offset.Zero, Size(it.size.width.toFloat(), it.size.height.toFloat())) }
            .drawWithContent {
                val shown = if (closing) 1f - livingRamp(time.value, 0.08f, 0.42f) else if (flows) livingRamp(time.value, 0.02f, 0.42f) else 1f
                drawRect(CockpitLivePalette.Oled, alpha = dim * shown)
                drawContent()
            }
            .clickable(interactionSource = outside, indication = null) {
                when {
                    pickingFolderForPkg != null -> pickingFolderForPkg = null
                    heldTarget != null -> {
                        holdSubmenu = false
                        heldTarget = null
                    }
                    confirmRemoveFolder != null -> confirmRemoveFolder = null
                    renamingFolder -> renamingFolder = false
                    openFolderId != null -> openFolderId = null
                    adding -> adding = false
                    else -> leaving = true
                }
            }
            .testTag("side-panel-scrim"),
    ) {
        if (liquid && !settled) {
            LivingLiquid(Modifier.fillMaxSize(), clock) {
                val t = time.value
                val glass = clearAt()
                val gone = if (closing) 1f - livingRamp(t, 0.42f, 0.14f) else 1f
                val rough = if (closing) livingRamp(t, 0.02f, 0.12f) * (1f - livingRamp(t, 0.36f, 0.20f))
                else (1f - livingRamp(t, 0.30f, 0.40f)) * livingRamp(t, 0f, 0.08f)
                val left = if (closing) 0f else 1f - livingRamp(t, 0.12f, 0.28f)
                if (rest == Rect.Zero) null else LiquidShape(
                    body = body(),
                    corner = corner(),
                    rough = rough,
                    alpha = (1f - glass * glass) * gone,
                    drop = from.box.takeIf { left > 0.01f }?.let { Rect(it.center, min(it.width, it.height) / 2f * left) },
                )
            }
        }

        // The panel glass sized and positioned by hand while morphing.
        Box(
            Modifier
                .layout { measurable, _ ->
                    val b = if (rest == Rect.Zero) Rect.Zero else body()
                    val placed = measurable.measure(
                        Constraints.fixed(
                            b.width.roundToInt().coerceAtLeast(0),
                            b.height.roundToInt().coerceAtLeast(0),
                        ),
                    )
                    layout(placed.width, placed.height) { placed.place(b.left.roundToInt(), b.top.roundToInt()) }
                }
                .graphicsLayer { alpha = clearAt() }
                .livingBorderLight(
                    progress = { if (closing || !flows) 1f else (time.value - 0.12f) / Tokens.Living.BORDER_LIGHT_S },
                    corner = Tokens.SidePill.PanelRadius,
                ) {
                    Offset(if (onRightEdge) it.width else 0f, (from.box.center.y - rest.top).coerceIn(0f, it.height))
                }
                .livingBody(Tokens.SidePill.PanelShape, cover, GlassPalette.SecondaryViolet, Offset(0.18f, 0.15f)),
        )

        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = Tokens.SidePill.PanelEdgeGap, vertical = Tokens.Small),
            contentAlignment = if (onRightEdge) Alignment.TopEnd else Alignment.TopStart,
        ) {
            val panelWidth = minOf(Tokens.SidePill.PanelWidth, maxWidth)
            val cols = if (isLargeText || panelWidth < 296.dp) {
                minOf(settingsState.panelColumns, 3)
            } else {
                settingsState.panelColumns.coerceIn(3, 5)
            }
            val panelMaxHeight = minOf(targetPanelHeight, maxHeight)
            val opened = { if (closing) Tokens.Living.OPEN_SECONDS else time.value }
            val gridSlotPositions = remember { mutableMapOf<Int, Offset>() }

            Box(
                Modifier
                    .width(panelWidth)
                    .layout { measurable, limits ->
                        val maxH = min(limits.maxHeight, panelMaxHeight.roundToPx())
                        val placed = measurable.measure(limits.copy(minHeight = 0, maxHeight = maxH))
                        val free = (limits.maxHeight - placed.height).coerceAtLeast(0)
                        layout(placed.width, limits.maxHeight) {
                            val above = coordinates?.positionInRoot()?.y ?: 0f
                            val desired = (from.box.center.y - above - placed.height / 2f).roundToInt().coerceIn(0, free)
                            placed.place(0, desired)
                        }
                    }
                    .heightIn(max = panelMaxHeight)
                    .onGloballyPositioned {
                        val at = it.positionInRoot()
                        rest = Rect(at, Size(it.size.width.toFloat(), it.size.height.toFloat()))
                    }
                    .drawWithContent {
                        if (settled) drawContent() else {
                            val b = body().translate(-rest.topLeft)
                            clipPath(Path().apply { addRoundRect(RoundRect(b, CornerRadius(corner()))) }) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                    .graphicsLayer { alpha = if (closing) 1f - livingRamp(time.value, 0f, 0.16f) else 1f }
                    .clip(Tokens.SidePill.PanelShape)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        if (heldTarget != null) {
                            holdSubmenu = false
                            heldTarget = null
                        }
                    }
                    .testTag("side-panel"),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(panelMaxHeight)
                        .padding(horizontal = Tokens.Medium, vertical = Tokens.Medium),
                ) {
                    // Header adapts to main panel, Edit, Settings, More settings, and Add.
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .arrives(0f, opened),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                    ) {
                        when {
                            settingsPage == SidePanelSettingsPageMode.MORE -> {
                                HeaderIconButton(
                                    icon = Icons.AutoMirrored.Outlined.ArrowBack,
                                    label = "Back to panel settings",
                                    onClick = { settingsPage = SidePanelSettingsPageMode.MAIN },
                                    tag = "side-panel-more-back",
                                )
                            }
                            settingsPage == SidePanelSettingsPageMode.MAIN -> {
                                Box(
                                    Modifier
                                        .size(Tokens.SidePill.HeaderPillBadge)
                                        .clip(CircleShape)
                                        .background(PillPalette.ChoiceTrack, CircleShape)
                                        .border(Tokens.Hairline, PillPalette.ChoiceDropEdge.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Settings, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(Tokens.SidePill.HeaderActionIcon))
                                }
                            }
                            editing -> {
                                Box(
                                    Modifier
                                        .size(Tokens.SidePill.HeaderPillBadge)
                                        .clip(CircleShape)
                                        .background(PillPalette.ChoiceTrack, CircleShape)
                                        .border(Tokens.Hairline, PillPalette.ChoiceDropEdge.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Outlined.Edit, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(Tokens.SidePill.HeaderActionIcon))
                                }
                            }
                            else -> {
                                // Real pill (drawPill) in the header badge, not older beads.
                                Box(
                                    Modifier
                                        .size(Tokens.SidePill.HeaderPillBadge)
                                        .clip(CircleShape)
                                        .background(PillPalette.ChoiceTrack, CircleShape)
                                        .border(Tokens.Hairline, PillPalette.ChoiceDropEdge.copy(alpha = 0.45f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    PillCanvas(
                                        state = PillVisualState(
                                            size = PillSize.MEDIUM,
                                            onRight = settingsState.onRight,
                                            volumeFraction = 0.56f,
                                        ),
                                        modifier = Modifier.size(width = 16.dp, height = 26.dp),
                                        fitToBounds = true,
                                    )
                                }
                            }
                        }

                        Column(Modifier.weight(1f)) {
                            val title = when {
                                settingsPage == SidePanelSettingsPageMode.MORE -> "More settings"
                                settingsPage == SidePanelSettingsPageMode.MAIN -> "Panel settings"
                                editing -> "Edit apps"
                                adding -> "Add apps"
                                else -> "Side panel"
                            }
                            val subtitle = when {
                                settingsPage == SidePanelSettingsPageMode.MORE -> "Layout and excluded apps"
                                settingsPage == SidePanelSettingsPageMode.MAIN -> "Changes show at once"
                                editing -> "Drop one on another for a folder"
                                adding -> "Tap an app to add"
                                else -> formatPanelSubtitle(totalAppCount, totalFolderCount)
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = LivingPalette.Quiet,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        when {
                            adding || editing || settingsPage != SidePanelSettingsPageMode.NONE -> {
                                Box(
                                    Modifier
                                        .heightIn(min = Tokens.TouchTarget)
                                        .clip(Tokens.PillShape)
                                        .clickable(role = Role.Button) {
                                            when {
                                                adding -> {
                                                    adding = false
                                                    addFilter = ""
                                                }
                                                editing -> {
                                                    activeDrag = null
                                                    traySearching = false
                                                    trayQuery = ""
                                                    editing = false
                                                }
                                                else -> settingsPage = SidePanelSettingsPageMode.NONE
                                            }
                                        }
                                        .padding(horizontal = Tokens.Medium)
                                        .testTag("side-panel-done-btn"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "Done",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = GlassPalette.PrimaryCyan,
                                    )
                                }
                            }
                            else -> {
                                HeaderIconButton(
                                    icon = Icons.Outlined.Edit,
                                    label = "Edit apps",
                                    onClick = {
                                        searching = false
                                        searchQuery = ""
                                        openFolderId = null
                                        heldTarget = null
                                        editing = true
                                    },
                                    tag = "side-panel-edit-btn",
                                )
                                HeaderIconButton(
                                    icon = Icons.Outlined.Settings,
                                    label = "Panel settings",
                                    onClick = {
                                        searching = false
                                        searchQuery = ""
                                        openFolderId = null
                                        heldTarget = null
                                        settingsPage = SidePanelSettingsPageMode.MAIN
                                    },
                                    tag = "side-panel-settings-btn",
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(Tokens.Small))

                    // Body switcher.
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            settingsPage == SidePanelSettingsPageMode.MORE -> {
                                SidePanelMoreSettingsPage(
                                    state = settingsState,
                                    allApps = allApps,
                                    actions = settingsActions,
                                )
                            }
                            settingsPage == SidePanelSettingsPageMode.MAIN -> {
                                SidePanelSettingsPage(
                                    state = settingsState,
                                    actions = settingsActions.copy(
                                        onOpenMore = { settingsPage = SidePanelSettingsPageMode.MORE },
                                    ),
                                )
                            }
                            editing -> {
                                SidePanelEditPage(
                                    entries = entries,
                                    byPkg = byPkg,
                                    allApps = allApps,
                                    cols = cols,
                                    showAppNames = settingsState.showAppNames,
                                    traySearching = traySearching,
                                    trayQuery = trayQuery,
                                    activeDrag = activeDrag,
                                    onActiveDragChange = { activeDrag = it },
                                    onTraySearchingChange = { traySearching = it },
                                    onTrayQueryChange = { trayQuery = it },
                                    onReorder = onReorder,
                                    onCreateOrAddFolder = onCreateOrAddFolder,
                                    onRemoveApp = onRemoveApp,
                                    onRequestRemoveFolder = { confirmRemoveFolder = it },
                                    onAddApp = onAddApp,
                                    confirmRemoveFolder = confirmRemoveFolder,
                                    onConfirmRemoveFolder = { id ->
                                        onRemoveFolder(id)
                                        confirmRemoveFolder = null
                                    },
                                    onCancelRemoveFolder = { confirmRemoveFolder = null },
                                )
                            }
                            adding -> {
                                val existingPkgs = remember(entries) {
                                    entries.flatMap {
                                        when (it) {
                                            is SidePanelEntry.App -> listOf(it.packageName)
                                            is SidePanelEntry.Folder -> it.packages
                                        }
                                    }.toHashSet()
                                }
                                val candidates = remember(allApps, existingPkgs, addFilter) {
                                    SidePanelStore.searchApps(addFilter, allApps.filterNot { it.packageName in existingPkgs })
                                }
                                Column(Modifier.fillMaxSize()) {
                                    SearchField(
                                        query = addFilter,
                                        placeholder = "Filter apps",
                                        onQueryChange = { addFilter = it },
                                        onClear = { addFilter = "" },
                                        tag = "side-panel-add-search",
                                        autoFocus = false,
                                    )
                                    Spacer(Modifier.height(Tokens.Small))
                                    AppGrid(
                                        items = candidates,
                                        cols = cols,
                                        showAdd = false,
                                        showLabels = settingsState.showAppNames,
                                        heldPackage = null,
                                        onTap = { onAddApp(it) },
                                        onLongPress = { _, _ -> },
                                        onAdd = {},
                                        iconAlpha = { 1f },
                                        onSlotPosition = { _, _ -> },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            searching -> {
                                val appResults = remember(searchQuery, allApps) {
                                    SidePanelStore.searchApps(searchQuery, allApps)
                                }
                                val toolResults = remember(searchQuery) {
                                    SidePanelTools.searchTools(searchQuery)
                                }
                                Column(Modifier.fillMaxSize()) {
                                    SearchField(
                                        query = searchQuery,
                                        placeholder = "Search all apps",
                                        onQueryChange = { searchQuery = it },
                                        onClear = {
                                            searchQuery = ""
                                            searching = false
                                        },
                                        tag = "side-panel-search-input",
                                        autoFocus = true,
                                    )
                                    Spacer(Modifier.height(Tokens.Small))
                                    if (appResults.isEmpty() && toolResults.isEmpty()) {
                                        Box(Modifier.fillMaxWidth().padding(Tokens.Section), contentAlignment = Alignment.Center) {
                                            Text("No matching apps or tools", style = MaterialTheme.typography.bodySmall, color = LivingPalette.Quiet)
                                        }
                                    } else {
                                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                            if (appResults.isNotEmpty()) {
                                                Text(
                                                    text = "Apps",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = LivingPalette.Quiet,
                                                    modifier = Modifier.padding(bottom = Tokens.Tiny).testTag("side-panel-search-apps-heading"),
                                                )
                                                AppGrid(
                                                    items = appResults,
                                                    cols = cols,
                                                    showAdd = false,
                                                    showLabels = settingsState.showAppNames,
                                                    heldPackage = heldTarget?.takeIf { it.source == HeldSource.SEARCH }?.packageName,
                                                    highlightFirst = searchQuery.isNotBlank(),
                                                    onTap = onLaunchApp,
                                                    onLongPress = { pkg, bounds ->
                                                        holdSubmenu = false
                                                        heldTarget = HeldTarget(
                                                            packageName = pkg,
                                                            source = HeldSource.SEARCH,
                                                            slotBoundsInPanel = bounds.translate(-rest.topLeft),
                                                        )
                                                    },
                                                    onAdd = {},
                                                    iconAlpha = { 1f },
                                                    onSlotPosition = { _, _ -> },
                                                    scrollable = false,
                                                )
                                            }
                                            if (toolResults.isNotEmpty()) {
                                                Spacer(Modifier.height(Tokens.Small))
                                                Text(
                                                    text = "Tools",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = LivingPalette.Quiet,
                                                    modifier = Modifier.padding(bottom = Tokens.Tiny).testTag("side-panel-search-tools-heading"),
                                                )
                                                ToolGrid(
                                                    tools = toolResults,
                                                    cols = cols.coerceIn(3, 4),
                                                    accessibilityRunning = accessibilityRunning,
                                                    onTapTool = { tool ->
                                                        if (tool.requiresAccessibility && !accessibilityRunning) {
                                                            toolNotice = "Turn on DriveLift Cockpit in Android's accessibility settings to use ${tool.label}."
                                                            searching = false
                                                            page = SidePanelPage.TOOLS
                                                        } else {
                                                            onTapTool(tool)
                                                        }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            else -> {
                                Column(Modifier.fillMaxSize()) {
                                    LivingChoice(
                                        options = listOf(SidePanelPage.APPS to "Apps", SidePanelPage.TOOLS to "Tools"),
                                        selected = page,
                                        onSelect = { page = it },
                                        optionTag = { "side-panel-tab-${it.name.lowercase()}" },
                                        modifier = Modifier.arrives(0.5f, opened),
                                    )
                                    Spacer(Modifier.height(Tokens.Tiny))
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        AnimatedContent(
                                            targetState = page,
                                            transitionSpec = {
                                                if (!flows) {
                                                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                                } else {
                                                    val forward = targetState == SidePanelPage.TOOLS
                                                    val dir = if (forward) 1 else -1
                                                    (slideInHorizontally(tween(Tokens.Living.SWITCH_MS)) { dir * it / 5 } + fadeIn(tween(Tokens.Living.SWITCH_MS))) togetherWith
                                                        (slideOutHorizontally(tween(Tokens.Living.SWITCH_MS)) { -dir * it / 5 } + fadeOut(tween(Tokens.Living.WORD_MS)))
                                                }
                                            },
                                            label = "side-panel-page",
                                            modifier = Modifier.fillMaxSize(),
                                        ) { currentPage ->
                                            when (currentPage) {
                                                SidePanelPage.APPS -> {
                                                    Column(Modifier.fillMaxSize()) {
                                                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                                            if (settingsState.showRecentApps && recentApps.isNotEmpty()) {
                                                                Text(
                                                                    text = "Recent",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    color = LivingPalette.Quiet,
                                                                    modifier = Modifier
                                                                        .padding(bottom = Tokens.Tiny)
                                                                        .arrives(1f, opened),
                                                                )
                                                                Row(
                                                                    Modifier
                                                                        .fillMaxWidth()
                                                                        .arrives(1.5f, opened),
                                                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                                                ) {
                                                                    for (recent in recentApps.take(cols)) {
                                                                        val isHeldRecent = heldTarget?.source == HeldSource.RECENT &&
                                                                            heldTarget?.packageName == recent.packageName
                                                                        var cellBounds by remember { mutableStateOf(Rect.Zero) }
                                                                        AppCell(
                                                                            app = recent,
                                                                            held = isHeldRecent,
                                                                            highlighted = false,
                                                                            showLabel = settingsState.showAppNames,
                                                                            onTap = { onLaunchApp(recent.packageName) },
                                                                            onLongPress = {
                                                                                holdSubmenu = false
                                                                                heldTarget = HeldTarget(
                                                                                    packageName = recent.packageName,
                                                                                    source = HeldSource.RECENT,
                                                                                    slotBoundsInPanel = cellBounds.translate(-rest.topLeft),
                                                                                )
                                                                            },
                                                                            iconAlpha = { 1f },
                                                                            tagPrefix = "side-panel-recent",
                                                                            modifier = Modifier
                                                                                .weight(1f)
                                                                                .onGloballyPositioned { coords ->
                                                                                    cellBounds = Rect(
                                                                                        coords.positionInRoot(),
                                                                                        Size(coords.size.width.toFloat(), coords.size.height.toFloat()),
                                                                                    )
                                                                                },
                                                                        )
                                                                    }
                                                                }
                                                                LivingRuler(
                                                                    Modifier.padding(vertical = Tokens.Small),
                                                                    shown = { livingRamp(opened(), 0.25f, 0.50f) },
                                                                )
                                                            }
                                                            EntryGrid(
                                                                entries = entries,
                                                                byPkg = byPkg,
                                                                cols = cols,
                                                                showAdd = true,
                                                                showLabels = settingsState.showAppNames,
                                                                heldPackage = heldTarget?.takeIf { it.source == HeldSource.GRID }?.packageName,
                                                                onTapApp = onLaunchApp,
                                                                onTapFolder = { folder ->
                                                                    openFolderId = folder.id
                                                                    renamingFolder = false
                                                                    addingToFolder = false
                                                                },
                                                                onLongPressApp = { pkg, rootIdx, bounds ->
                                                                    holdSubmenu = false
                                                                    heldTarget = HeldTarget(
                                                                        packageName = pkg,
                                                                        source = HeldSource.GRID,
                                                                        rootIndex = rootIdx,
                                                                        slotBoundsInPanel = bounds.translate(-rest.topLeft),
                                                                    )
                                                                },
                                                                onAdd = { adding = true },
                                                                iconAlpha = { index ->
                                                                    if (!flows || settled || index >= Tokens.SidePill.BURST_COUNT) {
                                                                        1f
                                                                    } else {
                                                                        val startS = index * (Tokens.SidePill.BURST_STEP_MS / 1_000f)
                                                                        val durS = Tokens.SidePill.BURST_MS / 1_000f
                                                                        if (closing) {
                                                                            val closeDur = durS / Tokens.SidePill.BURST_CLOSE_FACTOR
                                                                            1f - livingRamp(time.value, 0f, closeDur * 0.45f)
                                                                        } else {
                                                                            livingRamp(time.value, startS + durS * 0.75f, durS * 0.25f)
                                                                        }
                                                                    }
                                                                },
                                                                onSlotPosition = { idx, pos ->
                                                                    if (idx < Tokens.SidePill.BURST_COUNT) gridSlotPositions[idx] = pos
                                                                },
                                                                onFolderBounds = { id, bounds -> folderSlotBounds[id] = bounds },
                                                            )
                                                        }
                                                        Spacer(Modifier.height(Tokens.Tiny))
                                                        // "Search all apps" bar: 34 dp drawn inside a 48 dp touch target.
                                                        Box(
                                                            Modifier
                                                                .fillMaxWidth()
                                                                .height(Tokens.SidePill.SearchTouchHeight)
                                                                .clickable(role = Role.Button) { searching = true }
                                                                .testTag("side-panel-search-bar")
                                                                .arrives(3f, opened),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Row(
                                                                Modifier
                                                                    .fillMaxWidth()
                                                                    .height(Tokens.SidePill.SearchDrawnHeight)
                                                                    .clip(Tokens.PillShape)
                                                                    .background(PillPalette.SearchFill, Tokens.PillShape)
                                                                    .border(Tokens.Hairline, PillPalette.SearchBorder, Tokens.PillShape)
                                                                    .padding(horizontal = Tokens.Medium),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                                                            ) {
                                                                Icon(Icons.Outlined.Search, null, tint = LivingPalette.Quiet, modifier = Modifier.size(Tokens.IconSmall))
                                                                Text("Search all apps", style = MaterialTheme.typography.bodySmall, color = LivingPalette.Quiet, maxLines = 1)
                                                            }
                                                        }
                                                    }
                                                }
                                                SidePanelPage.TOOLS -> {
                                                    SidePanelToolsPage(
                                                        quickControls = quickControls,
                                                        torchState = torchState,
                                                        clock = clock,
                                                        opened = opened,
                                                        cols = if (isLargeText) 3 else 4,
                                                        accessibilityRunning = accessibilityRunning,
                                                        switchActions = switchActions,
                                                        onTapTool = { tool ->
                                                            if (tool.requiresAccessibility && !accessibilityRunning) {
                                                                toolNotice = "Turn on DriveLift Cockpit in Android's accessibility settings to use ${tool.label}."
                                                            } else {
                                                                toolNotice = null
                                                                onTapTool(tool)
                                                            }
                                                        },
                                                        noticeText = toolNotice,
                                                        onOpenAccessibilitySettings = {
                                                            toolNotice = null
                                                            onOpenAccessibilitySettings()
                                                        },
                                                        onDismissNotice = { toolNotice = null },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // In-place open folder sheet animating from its folder ball over 0.5 s.
                        if (openFolder != null && settingsPage == SidePanelSettingsPageMode.NONE && !editing) {
                            val folder = openFolder
                            val p = folderProgress.value
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(CockpitLivePalette.Oled.copy(alpha = 0.62f * p))
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                        if (renamingFolder) renamingFolder = false
                                        else if (addingToFolder) addingToFolder = false
                                        else openFolderId = null
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                val folderApps = folder.packages.mapNotNull { byPkg[it] }
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            val s = 0.78f + 0.22f * p
                                            scaleX = s
                                            scaleY = s
                                            alpha = p.coerceIn(0f, 1f)
                                        }
                                        .clip(Tokens.SidePill.FolderShape)
                                        .background(PillPalette.MenuSurface, Tokens.SidePill.FolderShape)
                                        .border(Tokens.Hairline, PillPalette.HighlightEdge.copy(alpha = 0.55f), Tokens.SidePill.FolderShape)
                                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                                        .padding(Tokens.Medium)
                                        .testTag("side-panel-folder-sheet"),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                                    ) {
                                        if (renamingFolder) {
                                            BasicTextField(
                                                value = renameDraft,
                                                onValueChange = { renameDraft = it },
                                                singleLine = true,
                                                textStyle = MaterialTheme.typography.titleSmall.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                ),
                                                cursorBrush = SolidColor(GlassPalette.PrimaryCyan),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = Tokens.TouchTarget)
                                                    .clip(Tokens.PillShape)
                                                    .background(PillPalette.SearchFill, Tokens.PillShape)
                                                    .border(Tokens.Hairline, PillPalette.ChevronCyan, Tokens.PillShape)
                                                    .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
                                                    .testTag("side-panel-folder-rename-input"),
                                            )
                                            Box(
                                                Modifier
                                                    .heightIn(min = Tokens.TouchTarget)
                                                    .clip(Tokens.PillShape)
                                                    .clickable(role = Role.Button) {
                                                        onRenameFolder(folder.id, renameDraft)
                                                        renamingFolder = false
                                                    }
                                                    .padding(horizontal = Tokens.Small)
                                                    .testTag("side-panel-folder-rename-done"),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text("Done", style = MaterialTheme.typography.labelLarge, color = GlassPalette.PrimaryCyan)
                                            }
                                        } else {
                                            Text(
                                                text = folder.name,
                                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = if (folderApps.size == 1) "1 app" else "${folderApps.size} apps",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = LivingPalette.Quiet,
                                                modifier = Modifier.weight(1f),
                                            )
                                            HeaderIconButton(
                                                icon = Icons.Outlined.Edit,
                                                label = "Rename folder",
                                                onClick = {
                                                    renameDraft = folder.name
                                                    renamingFolder = true
                                                },
                                                tag = "side-panel-folder-rename-btn",
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(Tokens.Small))
                                    if (addingToFolder) {
                                        val inFolder = folder.packages.toHashSet()
                                        val candidates = SidePanelStore.searchApps(addToFolderFilter, allApps.filterNot { it.packageName in inFolder })
                                        SearchField(
                                            query = addToFolderFilter,
                                            placeholder = "Filter apps",
                                            onQueryChange = { addToFolderFilter = it },
                                            onClear = { addToFolderFilter = "" },
                                            tag = "side-panel-folder-add-search",
                                            autoFocus = false,
                                        )
                                        Spacer(Modifier.height(Tokens.Tiny))
                                        AppGrid(
                                            items = candidates,
                                            cols = cols,
                                            showAdd = false,
                                            showLabels = settingsState.showAppNames,
                                            heldPackage = null,
                                            onTap = { pkg ->
                                                onAddAppToFolder(folder.id, pkg)
                                                addingToFolder = false
                                                addToFolderFilter = ""
                                            },
                                            onLongPress = { _, _ -> },
                                            onAdd = {},
                                            iconAlpha = { 1f },
                                            onSlotPosition = { _, _ -> },
                                            modifier = Modifier.heightIn(max = 220.dp),
                                        )
                                    } else {
                                        AppGrid(
                                            items = folderApps,
                                            cols = cols,
                                            showAdd = true,
                                            showLabels = settingsState.showAppNames,
                                            heldPackage = heldTarget?.takeIf { it.source == HeldSource.FOLDER && it.folderId == folder.id }?.packageName,
                                            onTap = onLaunchApp,
                                            onLongPress = { pkg, bounds ->
                                                holdSubmenu = false
                                                heldTarget = HeldTarget(
                                                    packageName = pkg,
                                                    source = HeldSource.FOLDER,
                                                    folderId = folder.id,
                                                    slotBoundsInPanel = bounds.translate(-rest.topLeft),
                                                )
                                            },
                                            onAdd = { addingToFolder = true },
                                            iconAlpha = { 1f },
                                            onSlotPosition = { _, _ -> },
                                            scrollable = false,
                                        )
                                    }
                                }
                            }
                        }

                        // Hold menu: dimmed background, menu anchored beside the held app.
                        val activeHold = heldTarget
                        val heldApp = activeHold?.let { byPkg[it.packageName] }
                        if (activeHold != null && heldApp != null) {
                            BoxWithConstraints(
                                Modifier
                                    .fillMaxSize()
                                    .background(CockpitLivePalette.Oled.copy(alpha = 0.56f))
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                        if (pickingFolderForPkg != null) pickingFolderForPkg = null
                                        else {
                                            holdSubmenu = false
                                            heldTarget = null
                                        }
                                    },
                            ) {
                                val menuW = with(density) { Tokens.SidePill.PopupWidth.toPx() }
                                val boxW = constraints.maxWidth.toFloat()
                                val boxH = constraints.maxHeight.toFloat()
                                val slot = activeHold.slotBoundsInPanel
                                val anchorX = if (slot == Rect.Zero) {
                                    ((boxW - menuW) / 2f).roundToInt()
                                } else {
                                    val rightCandidate = slot.right + with(density) { Tokens.Small.toPx() }
                                    val leftCandidate = slot.left - menuW - with(density) { Tokens.Small.toPx() }
                                    val chosen = if (rightCandidate + menuW <= boxW) rightCandidate else leftCandidate
                                    chosen.coerceIn(0f, (boxW - menuW).coerceAtLeast(0f)).roundToInt()
                                }
                                val anchorY = if (slot == Rect.Zero) {
                                    (boxH * 0.25f).roundToInt()
                                } else {
                                    slot.top.coerceIn(0f, (boxH - with(density) { 180.dp.toPx() }).coerceAtLeast(0f)).roundToInt()
                                }
                                Box(Modifier.offset { IntOffset(anchorX, anchorY) }) {
                                    if (pickingFolderForPkg != null) {
                                        AddToFolderPicker(
                                            sourcePkg = heldApp.packageName,
                                            entries = entries,
                                            byPkg = byPkg,
                                            onPickFolder = { folderId ->
                                                onAddAppToFolder(folderId, heldApp.packageName)
                                                pickingFolderForPkg = null
                                                holdSubmenu = false
                                                heldTarget = null
                                            },
                                            onPairWithApp = { targetIdx ->
                                                val srcIdx = activeHold.rootIndex
                                                if (srcIdx != null && srcIdx != targetIdx) {
                                                    onCreateOrAddFolder(srcIdx, targetIdx)
                                                }
                                                pickingFolderForPkg = null
                                                holdSubmenu = false
                                                heldTarget = null
                                            },
                                        )
                                    } else {
                                        HoldMenu(
                                            app = heldApp,
                                            target = activeHold,
                                            expanded = holdSubmenu,
                                            canRemove = entries.any {
                                                when (it) {
                                                    is SidePanelEntry.App -> it.packageName == heldApp.packageName
                                                    is SidePanelEntry.Folder -> heldApp.packageName in it.packages
                                                }
                                            },
                                            onSplitScreen = {
                                                holdSubmenu = false
                                                heldTarget = null
                                                onSplitScreenApp(heldApp.packageName)
                                            },
                                            onToggleMoveOrRemove = { holdSubmenu = !holdSubmenu },
                                            onAppInfo = {
                                                holdSubmenu = false
                                                heldTarget = null
                                                onAppInfo(heldApp.packageName)
                                            },
                                            onMoveLeft = {
                                                when (activeHold.source) {
                                                    HeldSource.GRID -> activeHold.rootIndex?.let { onMoveEntryBy(it, -1) }
                                                    HeldSource.FOLDER -> activeHold.folderId?.let { onMoveAppInFolderBy(it, heldApp.packageName, -1) }
                                                    else -> {}
                                                }
                                                holdSubmenu = false
                                                heldTarget = null
                                            },
                                            onMoveRight = {
                                                when (activeHold.source) {
                                                    HeldSource.GRID -> activeHold.rootIndex?.let { onMoveEntryBy(it, +1) }
                                                    HeldSource.FOLDER -> activeHold.folderId?.let { onMoveAppInFolderBy(it, heldApp.packageName, +1) }
                                                    else -> {}
                                                }
                                                holdSubmenu = false
                                                heldTarget = null
                                            },
                                            onAddToFolder = { pickingFolderForPkg = heldApp.packageName },
                                            onTakeOutOfFolder = {
                                                activeHold.folderId?.let { onTakeOutOfFolder(it, heldApp.packageName) }
                                                holdSubmenu = false
                                                heldTarget = null
                                            },
                                            onRemove = {
                                                holdSubmenu = false
                                                heldTarget = null
                                                onRemoveApp(heldApp.packageName)
                                            },
                                            onOpenEdit = {
                                                holdSubmenu = false
                                                heldTarget = null
                                                editing = true
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Six flying chevrons leaving the pill's chevron (1.92 R below its middle) and closing into circles.
                if (flows && !settled && gridSlotPositions.isNotEmpty() && rest != Rect.Zero && page == SidePanelPage.APPS) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawBurstChevrons(
                            timeSec = time.value,
                            closing = closing,
                            origin = Offset(
                                x = if (onRightEdge) size.width else 0f,
                                y = (from.box.center.y + 1.92f * from.corner - rest.top).coerceIn(0f, size.height),
                            ),
                            slots = gridSlotPositions,
                            restTopLeft = rest.topLeft,
                            onRightEdge = onRightEdge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tag: String,
) {
    Box(
        Modifier
            .size(Tokens.SidePill.HeaderActionSize)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(Tokens.SidePill.HeaderPillBadge)
                .clip(CircleShape)
                .background(PillPalette.ChoiceTrack, CircleShape)
                .border(Tokens.Hairline, PillPalette.SearchBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(Tokens.SidePill.HeaderActionIcon),
            )
        }
    }
}

private const val MORPH_POINTS = 60

private val SMALL_CHEVRON_POLY: List<Offset> = listOf(
    Offset(-0.62f, -1f),
    Offset(-0.30f, -1f),
    Offset(0.62f, 0f),
    Offset(-0.30f, 1f),
    Offset(-0.62f, 1f),
    Offset(0.24f, 0f),
)

private val MORPH_CHEVRON_SAMPLES: List<Offset> = sampleClosedPolygon(SMALL_CHEVRON_POLY, MORPH_POINTS)
private val MORPH_CIRCLE_SAMPLES: List<Offset> = List(MORPH_POINTS) { i ->
    val startAngle = atan2(MORPH_CHEVRON_SAMPLES[0].y, MORPH_CHEVRON_SAMPLES[0].x)
    val a = startAngle + 2f * PI.toFloat() * i / MORPH_POINTS
    Offset(cos(a), sin(a))
}

private fun sampleClosedPolygon(poly: List<Offset>, count: Int): List<Offset> {
    val lens = FloatArray(poly.size)
    var total = 0f
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        val seg = hypot(b.x - a.x, b.y - a.y)
        lens[i] = seg
        total += seg
    }
    return List(count) { idx ->
        var target = total * idx / count
        for (i in poly.indices) {
            if (target <= lens[i] || i == poly.lastIndex) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                val t = if (lens[i] > 0f) (target / lens[i]).coerceIn(0f, 1f) else 0f
                return@List Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
            target -= lens[i]
        }
        poly[0]
    }
}

private fun DrawScope.drawBurstChevrons(
    timeSec: Float,
    closing: Boolean,
    origin: Offset,
    slots: Map<Int, Offset>,
    restTopLeft: Offset,
    onRightEdge: Boolean,
) {
    val startSize = Tokens.SidePill.BurstStartSize.toPx()
    val endSize = Tokens.SidePill.BurstEndSize.toPx()
    val strokeW = Tokens.SidePill.BurstStroke.toPx()
    val durS = Tokens.SidePill.BURST_MS / 1_000f
    val stepS = Tokens.SidePill.BURST_STEP_MS / 1_000f
    val echoes = listOf(0f to 1f, -0.06f to 0.34f, -0.12f to 0.16f)
    val dir = if (onRightEdge) -1f else 1f

    for (index in 0 until Tokens.SidePill.BURST_COUNT) {
        val rawTarget = slots[index] ?: continue
        val target = rawTarget - restTopLeft
        val raw = if (closing) {
            val closeDur = durS / Tokens.SidePill.BURST_CLOSE_FACTOR
            1f - ((timeSec - index * (stepS / Tokens.SidePill.BURST_CLOSE_FACTOR)) / closeDur)
        } else {
            (timeSec - index * stepS) / durS
        }
        for ((lag, alphaMul) in echoes) {
            val u = (raw + lag).coerceIn(0f, 1f)
            if (u <= 0f || u >= 1f) continue
            val eased = u * u * (3f - 2f * u)
            val morph = livingRamp(u, 0.34f, 0.46f)
            val cx = origin.x + (target.x - origin.x) * eased
            val cy = origin.y + (target.y - origin.y) * eased
            val halfH = startSize + (endSize - startSize) * eased
            val fade = alphaMul * (1f - livingRamp(u, 0.80f, 0.20f))

            val path = Path()
            for (i in 0 until MORPH_POINTS) {
                val c = MORPH_CHEVRON_SAMPLES[i]
                val o = MORPH_CIRCLE_SAMPLES[i]
                val px = cx + dir * (c.x + (o.x - c.x) * morph) * halfH
                val py = cy + (c.y + (o.y - c.y) * morph) * halfH
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()

            val brush = Brush.linearGradient(
                colors = listOf(PillPalette.ChevronViolet, PillPalette.ChevronCyan),
                start = Offset(cx - dir * halfH, cy + halfH),
                end = Offset(cx + dir * halfH, cy - halfH),
            )
            drawPath(
                path = path,
                brush = brush,
                alpha = fade,
                style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

@Composable
private fun EntryGrid(
    entries: List<SidePanelEntry>,
    byPkg: Map<String, PinnedAppInfo>,
    cols: Int,
    showAdd: Boolean,
    showLabels: Boolean,
    heldPackage: String?,
    onTapApp: (String) -> Unit,
    onTapFolder: (SidePanelEntry.Folder) -> Unit,
    onLongPressApp: (packageName: String, rootIndex: Int, boundsInRoot: Rect) -> Unit,
    onAdd: () -> Unit,
    iconAlpha: (Int) -> Float,
    onSlotPosition: (Int, Offset) -> Unit,
    onFolderBounds: (String, Rect) -> Unit,
) {
    val totalCount = entries.size + if (showAdd) 1 else 0
    val rows = (totalCount + cols - 1) / cols
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    when {
                        idx < entries.size -> {
                            when (val entry = entries[idx]) {
                                is SidePanelEntry.App -> {
                                    val app = byPkg[entry.packageName]
                                    if (app != null) {
                                        var bounds by remember { mutableStateOf(Rect.Zero) }
                                        AppCell(
                                            app = app,
                                            held = heldPackage == app.packageName,
                                            highlighted = false,
                                            showLabel = showLabels,
                                            onTap = { onTapApp(app.packageName) },
                                            onLongPress = { onLongPressApp(app.packageName, idx, bounds) },
                                            iconAlpha = { iconAlpha(idx) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .onGloballyPositioned { coords ->
                                                    val topLeft = coords.positionInRoot()
                                                    bounds = Rect(topLeft, Size(coords.size.width.toFloat(), coords.size.height.toFloat()))
                                                    onSlotPosition(
                                                        idx,
                                                        Offset(
                                                            topLeft.x + coords.size.width / 2f,
                                                            topLeft.y + coords.size.height * 0.36f,
                                                        ),
                                                    )
                                                },
                                        )
                                    } else {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                                is SidePanelEntry.Folder -> {
                                    FolderCell(
                                        folder = entry,
                                        byPkg = byPkg,
                                        held = false,
                                        highlighted = false,
                                        showLabel = showLabels,
                                        onTap = { onTapFolder(entry) },
                                        onLongPress = { onTapFolder(entry) },
                                        iconAlpha = { iconAlpha(idx) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .onGloballyPositioned { coords ->
                                                val topLeft = coords.positionInRoot()
                                                onFolderBounds(entry.id, Rect(topLeft, Size(coords.size.width.toFloat(), coords.size.height.toFloat())))
                                                onSlotPosition(
                                                    idx,
                                                    Offset(
                                                        topLeft.x + coords.size.width / 2f,
                                                        topLeft.y + coords.size.height * 0.36f,
                                                    ),
                                                )
                                            },
                                    )
                                }
                            }
                        }
                        idx == entries.size && showAdd -> {
                            AddCell(onAdd = onAdd, showLabel = showLabels, modifier = Modifier.weight(1f))
                        }
                        else -> Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppGrid(
    items: List<PinnedAppInfo>,
    cols: Int,
    showAdd: Boolean,
    heldPackage: String?,
    onTap: (String) -> Unit,
    onLongPress: (String, Rect) -> Unit,
    onAdd: () -> Unit,
    iconAlpha: (Int) -> Float,
    onSlotPosition: (Int, Offset) -> Unit,
    modifier: Modifier = Modifier,
    showLabels: Boolean = true,
    highlightFirst: Boolean = false,
    scrollable: Boolean = true,
) {
    val totalCount = items.size + if (showAdd) 1 else 0
    val rows = (totalCount + cols - 1) / cols
    Column(
        modifier
            .fillMaxWidth()
            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    when {
                        idx < items.size -> {
                            val app = items[idx]
                            var bounds by remember { mutableStateOf(Rect.Zero) }
                            AppCell(
                                app = app,
                                held = heldPackage == app.packageName,
                                highlighted = highlightFirst && idx == 0,
                                showLabel = showLabels,
                                onTap = { onTap(app.packageName) },
                                onLongPress = { onLongPress(app.packageName, bounds) },
                                iconAlpha = { iconAlpha(idx) },
                                modifier = Modifier
                                    .weight(1f)
                                    .onGloballyPositioned { coords ->
                                        val topLeft = coords.positionInRoot()
                                        bounds = Rect(topLeft, Size(coords.size.width.toFloat(), coords.size.height.toFloat()))
                                        onSlotPosition(
                                            idx,
                                            Offset(
                                                topLeft.x + coords.size.width / 2f,
                                                topLeft.y + coords.size.height * 0.36f,
                                            ),
                                        )
                                    },
                            )
                        }
                        idx == items.size && showAdd -> {
                            AddCell(onAdd = onAdd, showLabel = showLabels, modifier = Modifier.weight(1f))
                        }
                        else -> Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderCell(
    folder: SidePanelEntry.Folder,
    byPkg: Map<String, PinnedAppInfo>,
    held: Boolean,
    highlighted: Boolean,
    showLabel: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    iconAlpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberAppHaptics()
    val preview = folder.packages.mapNotNull { byPkg[it] }.take(4)
    Column(
        modifier
            .heightIn(min = if (showLabel) Tokens.SidePill.GridCellHeight else Tokens.TouchTarget)
            .clip(Tokens.PanelShape)
            .then(
                if (highlighted) {
                    Modifier
                        .background(PillPalette.HighlightFill, Tokens.PanelShape)
                        .border(Tokens.Hairline, PillPalette.HighlightEdge, Tokens.PanelShape)
                } else {
                    Modifier
                },
            )
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "Open folder ${folder.name}",
                onLongClickLabel = "Options for folder ${folder.name}",
                onClick = {
                    haptics.tick()
                    onTap()
                },
                onLongClick = {
                    haptics.confirm()
                    onLongPress()
                },
            )
            .semantics(mergeDescendants = true) { contentDescription = "${folder.name} folder, ${folder.packages.size} apps" }
            .padding(vertical = Tokens.Tiny, horizontal = Tokens.GridGap)
            .testTag("side-panel-folder-${folder.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(Tokens.SidePill.GridIcon)
                .graphicsLayer { alpha = iconAlpha() }
                .clip(CircleShape)
                .background(PillPalette.ChoiceTrack, CircleShape)
                .border(
                    width = if (held || highlighted) Tokens.Stroke else Tokens.Hairline,
                    color = if (highlighted) PillPalette.HighlightEdge else if (held) PillPalette.ChevronCyan else PillPalette.IconRing,
                    shape = CircleShape,
                )
                .padding(5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                for (r in 0..1) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        for (c in 0..1) {
                            val app = preview.getOrNull(r * 2 + c)
                            if (app != null) {
                                val bmp = app.iconBitmap
                                Box(
                                    Modifier.size(Tokens.SidePill.FolderMiniIcon).clip(CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (bmp != null && !bmp.isRecycled) {
                                        Image(bitmap = bmp.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
                                    } else {
                                        Box(Modifier.fillMaxSize().background(PillPalette.HighlightFill, CircleShape), contentAlignment = Alignment.Center) {
                                            Text(app.label.take(1).uppercase(), style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp), color = MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            } else {
                                Spacer(Modifier.size(Tokens.SidePill.FolderMiniIcon))
                            }
                        }
                    }
                }
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(Tokens.Tiny))
            LivingFitText(
                text = folder.name,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = iconAlpha() },
                align = TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AppCell(
    app: PinnedAppInfo,
    held: Boolean,
    highlighted: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    iconAlpha: () -> Float,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
    tagPrefix: String = "side-panel-app",
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier
            .heightIn(min = if (showLabel) Tokens.SidePill.GridCellHeight else Tokens.TouchTarget)
            .clip(Tokens.PanelShape)
            .then(
                if (highlighted) {
                    Modifier
                        .background(PillPalette.HighlightFill, Tokens.PanelShape)
                        .border(Tokens.Hairline, PillPalette.HighlightEdge, Tokens.PanelShape)
                } else {
                    Modifier
                },
            )
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "Open ${app.label}",
                onLongClickLabel = "Options for ${app.label}",
                onClick = {
                    haptics.tick()
                    onTap()
                },
                onLongClick = {
                    haptics.confirm()
                    onLongPress()
                },
            )
            .semantics(mergeDescendants = true) { contentDescription = app.label }
            .padding(vertical = Tokens.Tiny, horizontal = Tokens.GridGap)
            .testTag("$tagPrefix-${app.packageName}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(Tokens.SidePill.GridIcon)
                .graphicsLayer { alpha = iconAlpha() }
                .clip(CircleShape)
                .background(PillPalette.ChoiceTrack, CircleShape)
                .border(
                    width = if (held) Tokens.Stroke else Tokens.Hairline,
                    color = if (held) PillPalette.ChevronCyan else PillPalette.IconRing,
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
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
        if (showLabel) {
            Spacer(Modifier.height(Tokens.Tiny))
            LivingFitText(
                text = app.label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = iconAlpha() },
                align = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun AddCell(
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier
            .heightIn(min = if (showLabel) Tokens.SidePill.GridCellHeight else Tokens.TouchTarget)
            .clip(Tokens.PanelShape)
            .clickable(role = Role.Button, onClickLabel = "Add app") {
                haptics.tick()
                onAdd()
            }
            .testTag("side-panel-add"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(Tokens.SidePill.GridIcon), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    color = PillPalette.AddDashed,
                    style = Stroke(
                        width = Tokens.Hairline.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                    ),
                )
            }
            Icon(Icons.Outlined.Add, null, tint = LivingPalette.Quiet, modifier = Modifier.size(Tokens.IconSmall))
        }
        if (showLabel) {
            Spacer(Modifier.height(Tokens.Tiny))
            LivingFitText(
                text = "Add",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = LivingPalette.Quiet,
                modifier = Modifier.fillMaxWidth(),
                align = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun SearchField(
    query: String,
    placeholder: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    tag: String,
    autoFocus: Boolean = false,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(Tokens.TouchTarget)
            .clip(Tokens.PillShape)
            .background(PillPalette.SearchFill, Tokens.PillShape)
            .border(Tokens.Hairline, PillPalette.ChevronCyan.copy(alpha = 0.6f), Tokens.PillShape)
            .padding(horizontal = Tokens.Medium)
            .testTag("$tag-row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Icon(Icons.Outlined.Search, null, tint = GlassPalette.PrimaryCyan, modifier = Modifier.size(Tokens.IconSmall))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(placeholder, style = MaterialTheme.typography.bodySmall, color = LivingPalette.Quiet)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(GlassPalette.PrimaryCyan),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).testTag(tag),
            )
        }
        Box(
            Modifier
                .size(Tokens.TouchTarget)
                .clickable(role = Role.Button, onClickLabel = "Clear search", onClick = onClear),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Close, null, tint = LivingPalette.Quiet, modifier = Modifier.size(Tokens.IconSmall))
        }
    }
}

@Composable
private fun HoldMenu(
    app: PinnedAppInfo,
    target: HeldTarget,
    expanded: Boolean,
    canRemove: Boolean,
    onSplitScreen: () -> Unit,
    onToggleMoveOrRemove: () -> Unit,
    onAppInfo: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveRight: () -> Unit,
    onAddToFolder: () -> Unit,
    onTakeOutOfFolder: () -> Unit,
    onRemove: () -> Unit,
    onOpenEdit: () -> Unit,
) {
    Column(
        Modifier
            .width(Tokens.SidePill.PopupWidth)
            .clip(Tokens.SidePill.PopupShape)
            .background(PillPalette.MenuSurface, Tokens.SidePill.PopupShape)
            .border(Tokens.Hairline, PillPalette.HighlightEdge.copy(alpha = 0.55f), Tokens.SidePill.PopupShape)
            .padding(vertical = Tokens.Tiny)
            .testTag("side-panel-hold-menu"),
    ) {
        if (!expanded) {
            HoldMenuRow(Icons.Outlined.Splitscreen, "Split screen", onSplitScreen, "side-panel-hold-split")
            HoldMenuRow(Icons.Outlined.Edit, "Move or remove", onToggleMoveOrRemove, "side-panel-hold-move-remove")
            HoldMenuRow(Icons.Outlined.Info, "App info", onAppInfo, "side-panel-hold-info")
        } else {
            if (target.source == HeldSource.GRID || target.source == HeldSource.FOLDER) {
                HoldMenuRow(Icons.Outlined.ChevronLeft, "Move left", onMoveLeft, "side-panel-hold-move-left")
                HoldMenuRow(Icons.Outlined.ChevronRight, "Move right", onMoveRight, "side-panel-hold-move-right")
            }
            if (target.source == HeldSource.GRID) {
                HoldMenuRow(Icons.Outlined.CreateNewFolder, "Add to folder", onAddToFolder, "side-panel-hold-add-folder")
            }
            if (target.source == HeldSource.FOLDER) {
                HoldMenuRow(Icons.Outlined.Output, "Take out of folder", onTakeOutOfFolder, "side-panel-hold-take-out")
            }
            if (canRemove) {
                HoldMenuRow(Icons.Outlined.DeleteOutline, "Remove", onRemove, "side-panel-hold-remove")
            }
            HoldMenuRow(Icons.Outlined.Edit, "Edit apps", onOpenEdit, "side-panel-hold-open-edit")
        }
    }
}

@Composable
private fun AddToFolderPicker(
    sourcePkg: String,
    entries: List<SidePanelEntry>,
    byPkg: Map<String, PinnedAppInfo>,
    onPickFolder: (String) -> Unit,
    onPairWithApp: (Int) -> Unit,
) {
    Column(
        Modifier
            .width(Tokens.SidePill.PopupWidth)
            .heightIn(max = 260.dp)
            .verticalScroll(rememberScrollState())
            .clip(Tokens.SidePill.PopupShape)
            .background(PillPalette.MenuSurface, Tokens.SidePill.PopupShape)
            .border(Tokens.Hairline, PillPalette.HighlightEdge.copy(alpha = 0.55f), Tokens.SidePill.PopupShape)
            .padding(vertical = Tokens.Tiny)
            .testTag("side-panel-folder-picker"),
    ) {
        Text(
            text = "Choose folder or app",
            style = MaterialTheme.typography.labelSmall,
            color = LivingPalette.Quiet,
            modifier = Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny),
        )
        entries.forEachIndexed { idx, entry ->
            when (entry) {
                is SidePanelEntry.Folder -> {
                    HoldMenuRow(
                        icon = Icons.Outlined.CreateNewFolder,
                        label = entry.name,
                        onClick = { onPickFolder(entry.id) },
                        tag = "side-panel-pick-folder-${entry.id}",
                    )
                }
                is SidePanelEntry.App -> {
                    if (entry.packageName != sourcePkg) {
                        val other = byPkg[entry.packageName]
                        if (other != null) {
                            HoldMenuRow(
                                icon = Icons.Outlined.Add,
                                label = other.label,
                                onClick = { onPairWithApp(idx) },
                                tag = "side-panel-pair-app-${other.packageName}",
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    tag: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.TouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Tokens.Gutter)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(Tokens.IconSmall))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
