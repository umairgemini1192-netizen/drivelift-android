package com.drivelift.app.feature.sidepanel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.volumebubble.FullScreenMode
import com.drivelift.app.feature.volumebubble.NO_LINE_SPARK
import com.drivelift.app.feature.volumebubble.PillCanvas
import com.drivelift.app.feature.volumebubble.PillSize
import com.drivelift.app.feature.volumebubble.PillVisualState
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.LivingChoice
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingRuler
import com.drivelift.app.ui.PillPalette
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.livingSlab
import kotlin.math.roundToInt

private const val PREVIEW_LINE_WIDEN = 3f

/** Snapshot of all side panel & edge pill settings shown in Settings and More settings. */
data class SidePanelSettingsState(
    val onRight: Boolean = true,
    val pillSize: PillSize = PillSize.MEDIUM,
    val restsAsLine: Boolean = true,
    val fullScreenMode: FullScreenMode = FullScreenMode.THIN_LINE,
    val seeThroughPercent: Int = 0,
    val showRecentApps: Boolean = true,
    val vibrateOnTouch: Boolean = true,
    val panelColumns: Int = 4,
    val showAppNames: Boolean = true,
    val excludedPackages: Set<String> = emptySet(),
)

/** Callbacks mutating [SidePanelSettingsState] live on disk and on the running pill window. */
data class SidePanelSettingsActions(
    val onEdgeChange: (Boolean) -> Unit = {},
    val onSizeChange: (PillSize) -> Unit = {},
    val onRestChange: (Boolean) -> Unit = {},
    val onFullScreenChange: (FullScreenMode) -> Unit = {},
    val onSeeThroughChange: (Int) -> Unit = {},
    val onShowRecentChange: (Boolean) -> Unit = {},
    val onVibrateChange: (Boolean) -> Unit = {},
    val onColumnsChange: (Int) -> Unit = {},
    val onShowNamesChange: (Boolean) -> Unit = {},
    val onToggleExcluded: (String) -> Unit = {},
    val onOpenMore: () -> Unit = {},
)

@Composable
internal fun SidePanelSettingsPage(
    state: SidePanelSettingsState,
    actions: SidePanelSettingsActions,
    modifier: Modifier = Modifier,
) {
    val isLargeText = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("side-panel-settings-page"),
        verticalArrangement = Arrangement.spacedBy(Tokens.GridGap),
    ) {
        // Live preview card using the real pill (drawPill), as it rests on normal screens.
        val previewShape = if (state.restsAsLine) Tokens.ThumbShape else Tokens.PanelShape
        val previewSize = state.pillSize.heightDp / PillSize.LARGE.heightDp
        Row(
            Modifier
                .fillMaxWidth()
                .livingSlab(GlassPalette.PrimaryCyan.copy(alpha = 0.55f), Tokens.SidePill.PopupShape)
                .padding(horizontal = Tokens.Medium, vertical = Tokens.Snug),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
        ) {
            Box(
                Modifier
                    .size(width = 32.dp, height = 52.dp)
                    .clip(previewShape)
                    .background(PillPalette.BodyBase, previewShape)
                    .border(Tokens.Hairline, PillPalette.SearchBorder, previewShape)
                    .testTag(if (state.restsAsLine) "settings-preview-line" else "settings-preview-pill"),
                contentAlignment = if (state.onRight) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                PillCanvas(
                    state = PillVisualState(
                        size = state.pillSize,
                        onRight = state.onRight,
                        volumeFraction = 0.58f,
                        see = (1f - state.seeThroughPercent / 100f).coerceIn(0.4f, 1f),
                        thin = if (state.restsAsLine) 1f else 0f,
                        lineSpark = NO_LINE_SPARK,
                    ),
                    modifier = if (state.restsAsLine) {
                        // At a quarter of its size the line would be a hair; it stays slim and can be seen.
                        // The canvas has the pill's own proportions, so the line stands at the little screen's edge.
                        Modifier
                            .size(
                                width = 40.dp * previewSize * (state.pillSize.widthDp / state.pillSize.heightDp),
                                height = 40.dp * previewSize,
                            )
                            .graphicsLayer {
                                scaleX = PREVIEW_LINE_WIDEN
                                transformOrigin = TransformOrigin(if (state.onRight) 1f else 0f, 0.5f)
                            }
                    } else {
                        Modifier.size(width = 22.dp * previewSize, height = 46.dp * previewSize)
                    },
                    fitToBounds = true,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${state.pillSize.label}, ${if (state.onRight) "right" else "left"} edge",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = "Upper half: Volume",
                    style = MaterialTheme.typography.labelSmall,
                    color = GlassPalette.PrimaryCyan,
                    maxLines = 1,
                )
                Text(
                    text = "Lower half: side panel",
                    style = MaterialTheme.typography.labelSmall,
                    color = LivingPalette.Quiet,
                    maxLines = 1,
                )
            }
        }

        SettingsChoiceRow(
            label = "Edge",
            options = listOf(false to "Left", true to "Right"),
            selected = state.onRight,
            onSelect = actions.onEdgeChange,
            optionTag = { if (it) "settings-edge-right" else "settings-edge-left" },
            isLargeText = isLargeText,
        )
        SettingsChoiceRow(
            label = "Size",
            options = PillSize.entries.map { it to it.label },
            selected = state.pillSize,
            onSelect = actions.onSizeChange,
            optionTag = { "settings-size-${it.name.lowercase()}" },
            isLargeText = isLargeText,
        )
        SettingsChoiceRow(
            label = "Normal screens",
            options = listOf(false to "Pill", true to "Thin line"),
            selected = state.restsAsLine,
            onSelect = actions.onRestChange,
            optionTag = { if (it) "settings-normal-line" else "settings-normal-pill" },
            isLargeText = isLargeText,
        )
        SettingsChoiceRow(
            label = "Full-screen apps",
            options = FullScreenMode.entries.map { it to it.label },
            selected = state.fullScreenMode,
            onSelect = actions.onFullScreenChange,
            optionTag = { "settings-fullscreen-${it.name.lowercase()}" },
            isLargeText = isLargeText,
        )

        // See-through slider (0%..60%): one line at normal text, stacked at large text.
        val sliderColors = SliderDefaults.colors(
            thumbColor = CockpitLivePalette.White,
            activeTrackColor = PillPalette.ChoiceDrop,
            inactiveTrackColor = PillPalette.ChoiceTrack,
        )
        if (isLargeText) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "See-through",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${state.seeThroughPercent}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = LivingPalette.Quiet,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Slider(
                    value = state.seeThroughPercent.toFloat(),
                    onValueChange = { actions.onSeeThroughChange(it.roundToInt().coerceIn(0, 60)) },
                    valueRange = 0f..60f,
                    colors = sliderColors,
                    modifier = Modifier.fillMaxWidth().testTag("settings-see-through-slider"),
                )
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "See-through",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    softWrap = false,
                )
                Slider(
                    value = state.seeThroughPercent.toFloat(),
                    onValueChange = { actions.onSeeThroughChange(it.roundToInt().coerceIn(0, 60)) },
                    valueRange = 0f..60f,
                    colors = sliderColors,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = Tokens.Small)
                        .testTag("settings-see-through-slider"),
                )
                Text(
                    text = "${state.seeThroughPercent}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = LivingPalette.Quiet,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        SettingsSwitchRow(
            label = "Recent apps",
            checked = state.showRecentApps,
            onCheckedChange = actions.onShowRecentChange,
            tag = "settings-recent-apps",
        )
        SettingsSwitchRow(
            label = "Vibrate on touch",
            checked = state.vibrateOnTouch,
            onCheckedChange = actions.onVibrateChange,
            tag = "settings-vibrate-touch",
        )

        LivingRuler(Modifier.padding(vertical = Tokens.GridGap))

        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Tokens.TouchTarget)
                .clip(Tokens.PanelShape)
                .clickable(role = Role.Button, onClick = actions.onOpenMore)
                .padding(horizontal = Tokens.Tiny)
                .testTag("settings-more-row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "More settings",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = "Columns, app names, apps to stay out of",
                    style = MaterialTheme.typography.labelSmall,
                    color = LivingPalette.Quiet,
                    maxLines = 2,
                )
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = LivingPalette.Quiet, modifier = Modifier.size(Tokens.IconSmall))
        }
    }
}

@Composable
internal fun SidePanelMoreSettingsPage(
    state: SidePanelSettingsState,
    allApps: List<PinnedAppInfo>,
    actions: SidePanelSettingsActions,
    modifier: Modifier = Modifier,
) {
    val isLargeText = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE
    var filter by remember { mutableStateOf("") }
    val filteredApps = remember(allApps, filter) {
        SidePanelStore.searchApps(filter, allApps)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("side-panel-more-settings-page"),
        verticalArrangement = Arrangement.spacedBy(Tokens.GridGap),
    ) {
        item(key = "controls") {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.GridGap)) {
                SettingsChoiceRow(
                    label = "Columns",
                    options = listOf(3 to "3", 4 to "4", 5 to "5"),
                    selected = state.panelColumns,
                    onSelect = actions.onColumnsChange,
                    optionTag = { "settings-columns-$it" },
                    isLargeText = isLargeText,
                )
                SettingsSwitchRow(
                    label = "App names",
                    checked = state.showAppNames,
                    onCheckedChange = actions.onShowNamesChange,
                    tag = "settings-show-names",
                )

                LivingRuler(Modifier.padding(vertical = Tokens.Tiny))

                val excludedCount = state.excludedPackages.size
                Text(
                    text = when (excludedCount) {
                        0 -> "Apps to stay out of (none)"
                        1 -> "Apps to stay out of (1 app)"
                        else -> "Apps to stay out of ($excludedCount apps)"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                SearchField(
                    query = filter,
                    placeholder = "Filter apps",
                    onQueryChange = { filter = it },
                    onClear = { filter = "" },
                    tag = "settings-excluded-search",
                    autoFocus = false,
                )
                Spacer(Modifier.height(Tokens.GridGap))
            }
        }
        items(filteredApps, key = { it.packageName }) { app ->
            val excluded = app.packageName in state.excludedPackages
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .toggleable(
                        value = excluded,
                        role = Role.Checkbox,
                        onValueChange = { actions.onToggleExcluded(app.packageName) },
                    )
                    .padding(horizontal = Tokens.Tiny)
                    .testTag("settings-excluded-${app.packageName}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Checkbox(checked = excluded, onCheckedChange = null)
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun <T> SettingsChoiceRow(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    optionTag: (T) -> String,
    isLargeText: Boolean,
) {
    if (isLargeText) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
            )
            LivingChoice(
                options = options,
                selected = selected,
                onSelect = onSelect,
                optionTag = optionTag,
            )
        }
    } else {
        val choiceWidth = if (options.size <= 2) {
            Tokens.SidePill.SettingsChoiceCompactWidth
        } else {
            Tokens.SidePill.SettingsChoiceWideWidth
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Tokens.TouchTarget),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            LivingChoice(
                options = options,
                selected = selected,
                onSelect = onSelect,
                optionTag = optionTag,
                modifier = Modifier.width(choiceWidth),
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.TouchTarget)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (checked) "On" else "Off",
            style = MaterialTheme.typography.labelSmall,
            color = if (checked) MaterialTheme.colorScheme.onSurface else LivingPalette.Quiet,
            modifier = Modifier.padding(end = Tokens.Small),
        )
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = CockpitLivePalette.White,
                checkedTrackColor = PillPalette.ChoiceDrop,
                checkedBorderColor = PillPalette.ChoiceDropEdge,
                uncheckedThumbColor = LivingPalette.Quiet,
                uncheckedTrackColor = PillPalette.ChoiceTrack,
                uncheckedBorderColor = PillPalette.SearchBorder,
            ),
        )
    }
}
