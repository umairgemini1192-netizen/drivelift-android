package com.drivelift.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import com.drivelift.app.feature.editor.EditorDetents
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Shared fine rotation wheel used by both the Editor Rotate tool and the Crop screen.
 * Moves in 0.1 degree steps, snaps near 0/90/180/270 (and negative equivalents) with one haptic
 * tick, supports exact angle typing with no snapping, and offers a one-tap Straighten reset.
 */
@Composable
internal fun EditorRotationWheel(
    degrees: Float,
    onDegreesChange: (Float) -> Unit,
    minDeg: Float = -180f,
    maxDeg: Float = 360f,
    enabled: Boolean = true,
    dialTag: String = "video-editor-rotation-wheel",
    angleTag: String = "video-editor-rotation-angle",
    inputTag: String = "video-editor-rotation-input",
    straightenTag: String = "video-editor-rotation-straighten",
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val cyan = GlassPalette.PrimaryCyan
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val stacked = density.fontScale >= Tokens.STACK_AT_FONT_SCALE
    val rounded = EditorDetents.roundTenth(degrees)
    val onDetent = EditorDetents.isRotationDetent(rounded)

    val currentDegrees by rememberUpdatedState(rounded)
    val currentEnabled by rememberUpdatedState(enabled)
    val currentMin by rememberUpdatedState(minDeg)
    val currentMax by rememberUpdatedState(maxDeg)
    val currentOnChange by rememberUpdatedState(onDegreesChange)

    var typed by remember { mutableStateOf(EditorDetents.formatDegrees(rounded).removeSuffix("°")) }
    LaunchedEffect(rounded, minDeg, maxDeg) {
        val parsed = EditorDetents.parseExactAngle(typed, minDeg, maxDeg)
        val trimmed = typed.trim()
        val editingPartial = trimmed == "-" || trimmed == "." || trimmed == "-." || trimmed.endsWith(".")
        if (!editingPartial && (parsed == null || abs(parsed - rounded) > 0.05f)) {
            typed = EditorDetents.formatDegrees(rounded).removeSuffix("°")
        }
    }

    val dragPxPerDeg = with(density) { Tokens.Small.toPx() }.coerceAtLeast(1f)
    var rawDrag by remember { mutableFloatStateOf(rounded) }
    var lastEmitted by remember { mutableFloatStateOf(rounded) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        val readout: @Composable () -> Unit = {
            Text(
                text = EditorDetents.formatDegrees(rounded),
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = TABULAR_DIGITS),
                color = if (onDetent) cyan else ink,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.testTag(angleTag),
            )
        }
        val input: @Composable () -> Unit = {
            OutlinedTextField(
                value = typed,
                onValueChange = { raw ->
                    typed = raw
                    EditorDetents.parseExactAngle(raw, minDeg, maxDeg)?.let(onDegreesChange)
                },
                enabled = enabled,
                singleLine = true,
                placeholder = { Text("0.0°") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = TABULAR_DIGITS),
                modifier = Modifier
                    .widthIn(min = Tokens.TouchTarget * 2, max = Tokens.ViewerProgressWidth / 2)
                    .heightIn(min = Tokens.TouchTarget)
                    .testTag(inputTag),
            )
        }
        val straighten: @Composable () -> Unit = {
            TextButton(
                onClick = {
                    typed = "0.0"
                    onDegreesChange(0f)
                },
                enabled = enabled,
                modifier = Modifier
                    .heightIn(min = Tokens.TouchTarget)
                    .testTag(straightenTag),
            ) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                Text("Straighten", modifier = Modifier.padding(start = Tokens.Tiny))
            }
        }
        // The wheel comes first, so it shows without scrolling the tool panel (owner ask: a wheel to rotate).
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(Tokens.TouchTarget)
                .testTag(dialTag)
                .semantics { contentDescription = "Rotation wheel, ${EditorDetents.formatDegrees(rounded)}" }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            rawDrag = currentDegrees
                            lastEmitted = currentDegrees
                        },
                    ) { change, dx ->
                        if (!currentEnabled) return@detectHorizontalDragGestures
                        change.consume()
                        rawDrag = (rawDrag - dx / dragPxPerDeg).coerceIn(currentMin, currentMax)
                        val tenth = EditorDetents.roundTenth(rawDrag)
                        val (snapped, entered) = EditorDetents.rotation(tenth, lastEmitted)
                        if (entered) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        lastEmitted = snapped
                        currentOnChange(snapped)
                    }
                },
        ) {
            val midX = size.width / 2f
            val pxPerDeg = size.width / 40f
            val startDeg = ceil(maxOf(minDeg, rounded - 22f)).toInt()
            val endDeg = floor(minOf(maxDeg, rounded + 22f)).toInt()
            for (deg in startDeg..endDeg) {
                val x = midX + (deg - rounded) * pxPerDeg
                if (x < 0f || x > size.width) continue
                val isDetent = deg % 90 == 0
                val major = deg % 15 == 0
                val mid = deg % 5 == 0
                val h = when {
                    isDetent -> Tokens.EditorTickMajor.toPx() * 1.4f
                    major -> Tokens.EditorTickMajor.toPx()
                    mid -> (Tokens.EditorTickMajor.toPx() + Tokens.EditorTick.toPx()) / 2f
                    else -> Tokens.EditorTick.toPx()
                }
                drawLine(
                    color = if (isDetent) cyan else if (major) ink else muted,
                    start = Offset(x, size.height - h),
                    end = Offset(x, size.height),
                    strokeWidth = if (isDetent) Tokens.EditorCutLine.toPx() else Tokens.SeekTickWidth.toPx(),
                )
            }
            drawLine(cyan, Offset(midX, 0f), Offset(midX, size.height), strokeWidth = Tokens.EditorCutLine.toPx())
        }
        if (stacked) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    readout()
                    straighten()
                }
                input()
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                readout()
                input()
                straighten()
            }
        }
    }
}

/** Live angle badge shown on the editor preview while twisting or adjusting rotation. */
@Composable
internal fun EditorRotationReadoutBadge(
    degrees: Float,
    modifier: Modifier = Modifier,
) {
    val rounded = EditorDetents.roundTenth(degrees)
    val onDetent = EditorDetents.isRotationDetent(rounded)
    Text(
        text = EditorDetents.formatDegrees(rounded),
        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_DIGITS),
        color = if (onDetent) GlassPalette.PrimaryCyan else GlassPalette.HudGaugeTextPrimary,
        modifier = modifier
            .background(GlassPalette.OledBlack.copy(alpha = 0.78f), Tokens.PillShape)
            .border(
                width = Tokens.Hairline,
                color = if (onDetent) GlassPalette.PrimaryCyan else GlassPalette.WellEdge,
                shape = Tokens.PillShape,
            )
            .padding(horizontal = Tokens.Medium, vertical = Tokens.Tiny)
            .testTag("video-editor-twist-angle-badge"),
    )
}
