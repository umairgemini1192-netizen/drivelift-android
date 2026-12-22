package com.drivelift.app.ui

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import java.util.Locale

/**
 * The player's three levels (player brief, stage 1, 20 December 2026: "Collapse the interface,
 * never the feature set"):
 *
 * - Cinema: the picture alone (the controls hidden, as a tap or the 3-second timer leaves them).
 * - Quick: the compact panel: transport, the seek bar and a row of shortcuts with Expand.
 * - Pro: the same transport and seek bar, then one tool page at a time behind six named tabs.
 *   Collapse, a swipe down on the handle or Back goes back to Quick. Pro does not time out.
 *
 * Every action keeps its permanent home in a Pro tab, also when it has a shortcut in Quick or the
 * More menu.
 */
internal enum class ProTab(val label: String) {
    PLAYBACK("Playback"),
    PRECISION("Precision"),
    EDITING("Editing"),
    DISPLAY("Display"),
    UTILITIES("Utilities"),
    FILE("File"),
}

/** One tool on a Pro page. [selected] marks a choice that is on now (a speed, Repeat). */
internal class ProAction(
    val tab: ProTab,
    val label: String,
    val tag: String,
    val icon: ImageVector? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/** Which way a drag on the panel's handle goes: up expands, down collapses, short does nothing. */
internal fun handleDragResult(totalDy: Float, thresholdPx: Float): Boolean? = when {
    totalDy <= -thresholdPx -> true
    totalDy >= thresholdPx -> false
    else -> null
}

/**
 * A time typed for Go to time: "75", "1:15", "1:02:03" or with a fraction of a second ("1:15.5").
 * Null when it is not a time or is negative.
 */
internal fun parsePlaybackTime(text: String): Long? {
    val t = text.trim()
    if (t.isEmpty()) return null
    val parts = t.split(':')
    if (parts.size > 3 || parts.any { it.isBlank() }) return null
    val seconds = parts.last().toDoubleOrNull() ?: return null
    val whole = parts.dropLast(1).map { it.toLongOrNull() ?: return null }
    if (seconds < 0 || whole.any { it < 0 }) return null
    if (parts.size > 1 && seconds >= 60) return null
    if (parts.size == 3 && whole[1] >= 60) return null
    val minutes = whole.foldIndexed(0L) { i, acc, v -> if (parts.size == 3 && i == 0) acc + v * 60 else acc + v }
    return Math.round((minutes * 60 + seconds) * 1000)
}

/** The grab bar at the top of the panel: a drag up opens Pro, a drag down goes back to Quick. */
@Composable
internal fun VideoPanelHandle(expanded: Boolean, onExpandedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val threshold = with(LocalDensity.current) { Tokens.Section.toPx() }
    var total by remember { mutableFloatStateOf(0f) }
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.Section)
            .pointerInput(expanded) {
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = { handleDragResult(total, threshold)?.let { if (it != expanded) onExpandedChange(it) } },
                    onVerticalDrag = { change, dy ->
                        change.consume()
                        total += dy
                    },
                )
            }
            .testTag("video-handle")
            .semantics { contentDescription = if (expanded) "Drag down for fewer controls" else "Drag up for all controls" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(Tokens.Section)
                .height(Tokens.Tiny)
                .background(MaterialTheme.colorScheme.onSurfaceVariant, Tokens.PillShape),
        )
    }
}

/**
 * Pro's tool pages: six tabs, one page at a time, scrolling inside a bounded height so the
 * transport and the seek bar above stay in reach.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun VideoProPages(
    tab: ProTab,
    onTab: (ProTab) -> Unit,
    actions: List<ProAction>,
    fileInfo: String,
    onCollapse: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("video-pro")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ScrollableTabRow(
                selectedTabIndex = tab.ordinal,
                edgePadding = Tokens.NoInset,
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                modifier = Modifier.weight(1f),
            ) {
                ProTab.entries.forEach { t ->
                    Tab(
                        selected = t == tab,
                        onClick = { onTab(t) },
                        text = { Text(t.label) },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-pro-tab-${t.name.lowercase(Locale.US)}"),
                    )
                }
            }
            TextButton(
                onClick = onCollapse,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-collapse"),
            ) { Text("Collapse") }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = Tokens.VideoProPageMax)
                .verticalScroll(rememberScrollState())
                .padding(top = Tokens.Small)
                .testTag("video-pro-page-${tab.name.lowercase(Locale.US)}"),
        ) {
            if (tab == ProTab.FILE && fileInfo.isNotBlank()) {
                // The whole name, never cut short (owner decision #32), with size and quality.
                Text(
                    fileInfo,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(bottom = Tokens.Small).testTag("video-pro-file-info"),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                actions.filter { it.tab == tab }.forEach { action ->
                    OutlinedButton(
                        onClick = action.onClick,
                        enabled = action.enabled,
                        border = if (action.selected) androidx.compose.foundation.BorderStroke(Tokens.Hairline, MaterialTheme.colorScheme.primary) else androidx.compose.material3.ButtonDefaults.outlinedButtonBorder(action.enabled),
                        modifier = Modifier
                            .heightIn(min = Tokens.TouchTarget)
                            .testTag(action.tag)
                            .semantics {
                                selected = action.selected
                                if (action.selected) stateDescription = "On"
                            },
                    ) {
                        action.icon?.let {
                            Icon(it, contentDescription = null, modifier = Modifier.size(Tokens.IconSmall))
                            Spacer(Modifier.width(Tokens.Small))
                        }
                        Text(action.label, color = if (action.selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
