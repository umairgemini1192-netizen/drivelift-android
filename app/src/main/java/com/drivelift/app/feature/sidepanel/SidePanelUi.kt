package com.drivelift.app.feature.sidepanel

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.ui.rememberLivingClock
import com.drivelift.app.feature.volumebubble.PanelStart
import com.drivelift.app.feature.volumebubble.PillCanvas
import com.drivelift.app.feature.volumebubble.PillSize
import com.drivelift.app.feature.volumebubble.PillVisualState
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LiquidShape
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

/**
 * Side panel Apps page (PR A): opens as living glass out of the two-part edge pill, sends six
 * small chevrons into the first six grid slots, and keeps all controls inside a left-to-right
 * layout on both screen edges.
 *
 * Tools, Edit, and Settings arrive in PR B; their buttons are not shown here.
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
    initialSearchQuery: String = "",
    initialHeldPackage: String? = null,
    initialAdding: Boolean = false,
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
        val rightSide = onRightEdge
        return Rect(
            mix(box.left, rest.left, if (rightSide) wide else min(wide, 1f)),
            mix(box.top, rest.top, tall),
            mix(box.right, rest.right, if (rightSide) min(wide, 1f) else wide),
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

    var searchQuery by remember { mutableStateOf(initialSearchQuery) }
    var searching by remember { mutableStateOf(initialSearchQuery.isNotEmpty()) }
    var heldPackage by remember { mutableStateOf(initialHeldPackage) }
    var adding by remember { mutableStateOf(initialAdding) }
    var addFilter by remember { mutableStateOf("") }

    // Back closes one layer at a time: hold menu -> Add -> search -> panel.
    BackHandler(enabled = heldPackage != null || adding || searching) {
        when {
            heldPackage != null -> heldPackage = null
            adding -> {
                adding = false
                addFilter = ""
            }
            searching -> {
                searchQuery = ""
                searching = false
            }
        }
    }

    val fontScale = density.fontScale
    val isLargeText = fontScale >= Tokens.STACK_AT_FONT_SCALE
    val targetPanelHeight = if (isLargeText) Tokens.SidePill.PanelHeightLarge else Tokens.SidePill.PanelHeight
    val dim = if (blursBehind) Tokens.Living.DIM_BLUR else Tokens.Living.DIM_NO_BLUR
    val cover = if (blursBehind) Tokens.Living.VOLUME_COVER else Tokens.Living.VOLUME_COVER_NO_BLUR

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
                    heldPackage != null -> heldPackage = null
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

        // Panel content positioned 12 dp from the pill's edge, vertically centered on the pill.
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = Tokens.SidePill.PanelEdgeGap, vertical = Tokens.Small),
            contentAlignment = if (onRightEdge) Alignment.TopEnd else Alignment.TopStart,
        ) {
            val panelWidth = minOf(Tokens.SidePill.PanelWidth, maxWidth)
            val cols = if (isLargeText || panelWidth < 296.dp) 3 else 4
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
                        if (heldPackage != null) heldPackage = null
                    }
                    .testTag("side-panel"),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(panelMaxHeight)
                        .padding(horizontal = Tokens.Medium, vertical = Tokens.Medium),
                ) {
                    // Header: NEW pill badge, "Side panel", app count (no Edit/Tools/Settings in PR A).
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .arrives(0f, opened),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                    ) {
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
                                    onRight = onRightEdge,
                                    volumeFraction = 0.56f,
                                ),
                                modifier = Modifier.size(width = 16.dp, height = 26.dp),
                                fitToBounds = true,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (adding) "Add apps" else "Side panel",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (adding) "Tap an app to add" else if (apps.size == 1) "1 app" else "${apps.size} apps",
                                style = MaterialTheme.typography.labelSmall,
                                color = LivingPalette.Quiet,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (adding) {
                            Box(
                                Modifier
                                    .heightIn(min = Tokens.TouchTarget)
                                    .clip(Tokens.PillShape)
                                    .clickable {
                                        adding = false
                                        addFilter = ""
                                    }
                                    .padding(horizontal = Tokens.Medium),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Done",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = GlassPalette.PrimaryCyan,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(Tokens.Small))

                    // Body content: Add picker, Search results, or Apps page.
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            adding -> {
                                val existingPkgs = remember(apps) { apps.mapTo(HashSet()) { it.packageName } }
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
                                        heldPackage = null,
                                        onTap = { onAddApp(it) },
                                        onLongPress = {},
                                        onAdd = {},
                                        iconAlpha = { 1f },
                                        onSlotPosition = { _, _ -> },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            searching -> {
                                val results = remember(searchQuery, allApps) {
                                    SidePanelStore.searchApps(searchQuery, allApps)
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
                                    if (results.isEmpty()) {
                                        Box(Modifier.fillMaxWidth().padding(Tokens.Section), contentAlignment = Alignment.Center) {
                                            Text("No matching apps", style = MaterialTheme.typography.bodySmall, color = LivingPalette.Quiet)
                                        }
                                    } else {
                                        Text(
                                            text = "Apps",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = LivingPalette.Quiet,
                                            modifier = Modifier.padding(bottom = Tokens.Tiny),
                                        )
                                        AppGrid(
                                            items = results,
                                            cols = cols,
                                            showAdd = false,
                                            heldPackage = null,
                                            highlightFirst = searchQuery.isNotBlank(),
                                            onTap = onLaunchApp,
                                            onLongPress = { heldPackage = it },
                                            onAdd = {},
                                            iconAlpha = { 1f },
                                            onSlotPosition = { _, _ -> },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                            else -> {
                                Column(Modifier.fillMaxSize()) {
                                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                                        if (recentApps.isNotEmpty()) {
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
                                                    AppCell(
                                                        app = recent,
                                                        held = heldPackage == recent.packageName,
                                                        highlighted = false,
                                                        onTap = { onLaunchApp(recent.packageName) },
                                                        onLongPress = { heldPackage = recent.packageName },
                                                        iconAlpha = { 1f },
                                                        tagPrefix = "side-panel-recent",
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                            }
                                            LivingRuler(
                                                Modifier.padding(vertical = Tokens.Small),
                                                shown = { livingRamp(opened(), 0.25f, 0.50f) },
                                            )
                                        }
                                        AppGrid(
                                            items = apps,
                                            cols = cols,
                                            showAdd = true,
                                            heldPackage = heldPackage,
                                            onTap = onLaunchApp,
                                            onLongPress = { heldPackage = it },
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
                                            scrollable = false,
                                            modifier = Modifier.fillMaxWidth(),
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
                                            Icon(
                                                imageVector = Icons.Outlined.Search,
                                                contentDescription = null,
                                                tint = LivingPalette.Quiet,
                                                modifier = Modifier.size(Tokens.IconSmall),
                                            )
                                            Text(
                                                text = "Search all apps",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = LivingPalette.Quiet,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Hold menu: App info and Remove (in-panel glass popup).
                        val heldApp = heldPackage?.let { pkg -> apps.firstOrNull { it.packageName == pkg } ?: allApps.firstOrNull { it.packageName == pkg } }
                        if (heldApp != null) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { heldPackage = null },
                                contentAlignment = Alignment.Center,
                            ) {
                                HoldMenu(
                                    app = heldApp,
                                    canRemove = apps.any { it.packageName == heldApp.packageName },
                                    onAppInfo = {
                                        heldPackage = null
                                        onAppInfo(heldApp.packageName)
                                    },
                                    onRemove = {
                                        heldPackage = null
                                        onRemoveApp(heldApp.packageName)
                                    },
                                )
                            }
                        }
                    }
                }

                // Six flying chevrons leaving the pill's chevron (1.92 R below its middle) and closing into circles.
                if (flows && !settled && gridSlotPositions.isNotEmpty() && rest != Rect.Zero) {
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
private fun AppGrid(
    items: List<PinnedAppInfo>,
    cols: Int,
    showAdd: Boolean,
    heldPackage: String?,
    onTap: (String) -> Unit,
    onLongPress: (String) -> Unit,
    onAdd: () -> Unit,
    iconAlpha: (Int) -> Float,
    onSlotPosition: (Int, Offset) -> Unit,
    modifier: Modifier = Modifier,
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
                            AppCell(
                                app = app,
                                held = heldPackage == app.packageName,
                                highlighted = highlightFirst && idx == 0,
                                onTap = { onTap(app.packageName) },
                                onLongPress = { onLongPress(app.packageName) },
                                iconAlpha = { iconAlpha(idx) },
                                modifier = Modifier
                                    .weight(1f)
                                    .onGloballyPositioned { coords ->
                                        val topLeft = coords.positionInRoot()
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
                            AddCell(onAdd = onAdd, modifier = Modifier.weight(1f))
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
private fun AppCell(
    app: PinnedAppInfo,
    held: Boolean,
    highlighted: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    iconAlpha: () -> Float,
    modifier: Modifier = Modifier,
    tagPrefix: String = "side-panel-app",
) {
    val haptics = rememberAppHaptics()
    Column(
        modifier
            .heightIn(min = Tokens.SidePill.GridCellHeight)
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
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                )
            } else {
                Text(
                    text = app.label.take(1).uppercase(),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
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

@Composable
private fun AddCell(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberAppHaptics()
    Column(
        modifier
            .heightIn(min = Tokens.SidePill.GridCellHeight)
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
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = null,
                tint = LivingPalette.Quiet,
                modifier = Modifier.size(Tokens.IconSmall),
            )
        }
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

@Composable
private fun SearchField(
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
    canRemove: Boolean,
    onAppInfo: () -> Unit,
    onRemove: () -> Unit,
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
        HoldMenuRow(
            icon = Icons.Outlined.Info,
            label = "App info",
            onClick = onAppInfo,
            tag = "side-panel-hold-info",
        )
        if (canRemove) {
            HoldMenuRow(
                icon = Icons.Outlined.DeleteOutline,
                label = "Remove",
                onClick = onRemove,
                tag = "side-panel-hold-remove",
            )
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
        )
    }
}
