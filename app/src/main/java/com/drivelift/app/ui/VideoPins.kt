package com.drivelift.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * Quick's shortcuts and the floating strip (player brief stage 5, 20 December 2026).
 *
 * - Quick keeps both speed buttons, More and Expand where they are. The four places after the
 *   speed buttons (Save frame, Full screen, Rotate and Turn at first) can hold any Pro action
 *   with an icon, in any order, chosen in Pro > Utilities > Quick shortcuts with check boxes and
 *   Up and Down buttons (no dragging needed). Reset puts the first four back. Every action keeps
 *   its permanent home on its Pro page, so nothing becomes unreachable by unpinning it.
 * - Floating controls put a compact strip (the five transport buttons) anywhere on the picture.
 *   Only its grip moves it. On release it settles inside the safe area and snaps to the nearest
 *   side or the middle when close. Its place is kept apart for portrait and landscape, as shares
 *   of the free space, so a rotation always finds it on screen. Dock puts the full panel back.
 */
internal const val MAX_PINS = 4

internal val DEFAULT_PINS = listOf("video-pro-capture", "video-pro-fullscreen", "video-pro-rotate", "video-pro-turn")

/** [pins] with [tag] added at the end (when there is room) or taken out. */
internal fun togglePin(pins: List<String>, tag: String, max: Int = MAX_PINS): List<String> = when {
    tag in pins -> pins - tag
    pins.size >= max -> pins
    else -> pins + tag
}

/** [pins] with [tag] moved [by] places (negative is earlier), kept inside the list. */
internal fun movePin(pins: List<String>, tag: String, by: Int): List<String> {
    val from = pins.indexOf(tag)
    if (from < 0) return pins
    val to = (from + by).coerceIn(0, pins.lastIndex)
    if (to == from) return pins
    return pins.toMutableList().apply { add(to, removeAt(from)) }
}

internal fun encodePins(pins: List<String>): String = pins.joinToString(",")

/** Saved pins; anything unreadable gives the first four back. An empty saved list stays empty. */
internal fun decodePins(raw: String?): List<String> {
    if (raw == null) return DEFAULT_PINS
    return raw.split(',').map { it.trim() }.filter { it.startsWith("video-pro-") }.distinct().take(MAX_PINS)
}

/** Where the floating strip sits: shares (0 to 1) of the free space across and down. */
internal data class FloatSpot(val x: Float, val y: Float)

internal val DEFAULT_FLOAT_SPOT = FloatSpot(0.5f, 1f)

/** How close (as a share) a release must be to a side or the middle to snap there. */
internal const val FLOAT_SNAP = 0.12f

/** Kept inside the free space, and snapped to a side or the middle across when close. */
internal fun settleFloat(spot: FloatSpot): FloatSpot {
    val x = spot.x.coerceIn(0f, 1f)
    val snapped = listOf(0f, 0.5f, 1f).firstOrNull { kotlin.math.abs(it - x) <= FLOAT_SNAP } ?: x
    return FloatSpot(snapped, spot.y.coerceIn(0f, 1f))
}

/** The spot for a strip moved to [px], [py] in a space [freeW] by [freeH] pixels wide and high. */
internal fun floatSpotFrom(px: Float, py: Float, freeW: Float, freeH: Float): FloatSpot =
    FloatSpot(if (freeW > 0f) px / freeW else 0.5f, if (freeH > 0f) py / freeH else 1f)

internal fun encodeFloat(spot: FloatSpot): String = "${spot.x},${spot.y}"

internal fun decodeFloat(raw: String?): FloatSpot {
    val parts = raw?.split(',')?.mapNotNull { it.trim().toFloatOrNull() } ?: return DEFAULT_FLOAT_SPOT
    if (parts.size != 2 || parts.any { it.isNaN() }) return DEFAULT_FLOAT_SPOT
    return settleFloat(FloatSpot(parts[0], parts[1]))
}

/** A readable name for a saved shortcut, from its tag, when the action itself isn't on offer. */
internal fun pinLabel(tag: String): String =
    tag.removePrefix("video-pro-").replace('-', ' ').replaceFirstChar { it.uppercase() }

/** Quick shortcuts: tick up to four Pro actions, order them with Up and Down, or Reset. */
@Composable
internal fun PinsDialog(
    choices: List<ProAction>,
    pins: List<String>,
    onChange: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quick shortcuts") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).testTag("video-pins"),
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                Text(
                    "Pick up to $MAX_PINS for the row under the controls. Every action stays on its page in All controls.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Pinned ones first, in their order, then the rest.
                val ordered = pins.mapNotNull { t -> choices.firstOrNull { it.tag == t } } + choices.filter { it.tag !in pins }
                ordered.forEach { action ->
                    val pinned = action.tag in pins
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = pinned,
                            onCheckedChange = { onChange(togglePin(pins, action.tag)) },
                            enabled = pinned || pins.size < MAX_PINS,
                            modifier = Modifier
                                .testTag("video-pin-option-${action.tag.removePrefix("video-pro-")}")
                                .semantics { contentDescription = action.label },
                        )
                        Text(action.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        if (pinned) {
                            IconButton(
                                onClick = { onChange(movePin(pins, action.tag, -1)) },
                                enabled = pins.indexOf(action.tag) > 0,
                                modifier = Modifier.testTag("video-pin-up-${action.tag.removePrefix("video-pro-")}"),
                            ) { Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = "Move ${action.label} earlier") }
                            IconButton(
                                onClick = { onChange(movePin(pins, action.tag, 1)) },
                                enabled = pins.indexOf(action.tag) < pins.lastIndex,
                                modifier = Modifier.testTag("video-pin-down-${action.tag.removePrefix("video-pro-")}"),
                            ) { Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = "Move ${action.label} later") }
                        }
                    }
                }
                // A saved shortcut this video can't offer (the vault hides some) still counts toward
                // the limit, so it is listed here and can be removed to make room.
                pins.filter { t -> choices.none { it.tag == t } }.forEach { tag ->
                    val name = tag.removePrefix("video-pro-")
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${pinLabel(tag)} (not offered for this video)",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { onChange(pins - tag) },
                            modifier = Modifier.testTag("video-pin-remove-$name"),
                        ) { Text("Remove") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("video-pins-done")) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = { onChange(DEFAULT_PINS) }, modifier = Modifier.testTag("video-pins-reset")) { Text("Reset") }
        },
    )
}
