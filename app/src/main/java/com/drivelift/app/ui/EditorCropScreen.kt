package com.drivelift.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.drivelift.app.feature.editor.ClipCrop
import com.drivelift.app.feature.editor.CropAspect
import com.drivelift.app.feature.editor.EditorDetents
import kotlin.math.roundToInt

/**
 * Full-screen CapCut-style Crop tool: rule-of-thirds grid over the frame, ruler-style rotate dial
 * (-45 to +45 deg with 0 deg haptic detent), aspect ratio tiles, Reset, X cancel, and Tick save.
 */
@Composable
internal fun EditorCropScreen(
    initialCrop: ClipCrop,
    sourceAspect: Float,
    previewContent: @Composable (Modifier) -> Unit,
    onConfirm: (ClipCrop) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var crop by remember(initialCrop) { mutableStateOf(initialCrop) }
    val haptic = LocalHapticFeedback.current
    val cyan = GlassPalette.PrimaryCyan
    val ink = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(GlassPalette.OledBlack)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("video-editor-crop-screen"),
    ) {
        // Top header: X cancel, title, Reset, Tick save.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Tokens.Small, vertical = Tokens.Tiny),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onCancel,
                modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-crop-cancel"),
            ) {
                Icon(Icons.Outlined.Close, contentDescription = "Cancel crop", tint = ink)
            }
            Text(
                "Crop",
                style = MaterialTheme.typography.titleMedium,
                color = ink,
                modifier = Modifier.weight(1f).padding(horizontal = Tokens.Small),
            )
            TextButton(
                onClick = { crop = ClipCrop.NONE },
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-editor-crop-reset"),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(Tokens.IconSmall))
                Text("Reset", modifier = Modifier.padding(start = Tokens.Tiny))
            }
            IconButton(
                onClick = { onConfirm(crop) },
                modifier = Modifier.size(Tokens.TouchTarget).testTag("video-editor-crop-apply"),
            ) {
                Icon(Icons.Outlined.Check, contentDescription = "Apply crop", tint = cyan)
            }
        }

        // Frame preview with interactive crop mask and rule-of-thirds grid overlay.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(Tokens.Medium),
            contentAlignment = Alignment.Center,
        ) {
            val coverScale = com.drivelift.app.feature.editor.EditorLayers.minCoverScale(crop.rotationDeg, sourceAspect)
            previewContent(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = coverScale
                        scaleY = coverScale
                        rotationZ = crop.rotationDeg
                    },
            )
            Canvas(Modifier.fillMaxSize().testTag("video-editor-crop-grid")) {
                val l = crop.left * size.width
                val t = crop.top * size.height
                val r = crop.right * size.width
                val b = crop.bottom * size.height
                val cw = (r - l).coerceAtLeast(1f)
                val ch = (b - t).coerceAtLeast(1f)
                val dim = GlassPalette.OledBlack.copy(alpha = 0.62f)
                // Dim outside crop region.
                drawRect(dim, Offset.Zero, Size(size.width, t))
                drawRect(dim, Offset(0f, b), Size(size.width, (size.height - b).coerceAtLeast(0f)))
                drawRect(dim, Offset(0f, t), Size(l, ch))
                drawRect(dim, Offset(r, t), Size((size.width - r).coerceAtLeast(0f), ch))
                // Border + rule-of-thirds lines.
                drawRect(ink, Offset(l, t), Size(cw, ch), style = Stroke(Tokens.EditorCutLine.toPx()))
                val thirdW = cw / 3f
                val thirdH = ch / 3f
                val gridColor = ink.copy(alpha = 0.55f)
                for (i in 1..2) {
                    drawLine(gridColor, Offset(l + thirdW * i, t), Offset(l + thirdW * i, b), strokeWidth = Tokens.Hairline.toPx())
                    drawLine(gridColor, Offset(l, t + thirdH * i), Offset(r, t + thirdH * i), strokeWidth = Tokens.Hairline.toPx())
                }
                // Corner L-brackets.
                val corner = Tokens.Medium.toPx().coerceAtMost(minOf(cw, ch) / 3f)
                val stroke = Tokens.EditorGripStroke.toPx()
                drawLine(cyan, Offset(l, t), Offset(l + corner, t), strokeWidth = stroke)
                drawLine(cyan, Offset(l, t), Offset(l, t + corner), strokeWidth = stroke)
                drawLine(cyan, Offset(r, t), Offset(r - corner, t), strokeWidth = stroke)
                drawLine(cyan, Offset(r, t), Offset(r, t + corner), strokeWidth = stroke)
                drawLine(cyan, Offset(l, b), Offset(l + corner, b), strokeWidth = stroke)
                drawLine(cyan, Offset(l, b), Offset(l, b - corner), strokeWidth = stroke)
                drawLine(cyan, Offset(r, b), Offset(r - corner, b), strokeWidth = stroke)
                drawLine(cyan, Offset(r, b), Offset(r, b - corner), strokeWidth = stroke)
            }
        }

        // Ruler-style horizontal rotate dial (-45 to +45 deg, magnetic 0 deg detent with vibration).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(GlassPalette.Well)
                .padding(horizontal = Tokens.Edge, vertical = Tokens.Small),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Text(
                "${crop.rotationDeg.roundToInt()}°",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = TABULAR_DIGITS),
                color = if (crop.rotationDeg == 0f) cyan else ink,
                modifier = Modifier.testTag("video-editor-crop-angle"),
            )
            var dragDeg by remember { mutableFloatStateOf(crop.rotationDeg) }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Tokens.TouchTarget)
                    .testTag("video-editor-crop-dial")
                    .semantics { contentDescription = "Rotate dial, ${crop.rotationDeg.roundToInt()} degrees" }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { dragDeg = crop.rotationDeg },
                        ) { change, dx ->
                            change.consume()
                            val raw = (dragDeg - dx / 6f).coerceIn(-45f, 45f)
                            val (snapped, entered) = EditorDetents.rotation(raw, crop.rotationDeg)
                            if (entered) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            dragDeg = raw
                            crop = crop.copy(rotationDeg = snapped)
                        }
                    },
            ) {
                val midX = size.width / 2f
                val pxPerDeg = size.width / 40f
                for (deg in -45..45) {
                    val x = midX + (deg - crop.rotationDeg) * pxPerDeg
                    if (x < 0f || x > size.width) continue
                    val major = deg % 15 == 0
                    val zero = deg == 0
                    val h = when {
                        zero -> Tokens.EditorTickMajor.toPx() * 1.4f
                        major -> Tokens.EditorTickMajor.toPx()
                        else -> Tokens.EditorTick.toPx()
                    }
                    drawLine(
                        color = if (zero) cyan else if (major) ink else muted,
                        start = Offset(x, size.height - h),
                        end = Offset(x, size.height),
                        strokeWidth = if (zero) Tokens.EditorCutLine.toPx() else Tokens.SeekTickWidth.toPx(),
                    )
                }
                // Fixed center indicator needle.
                drawLine(cyan, Offset(midX, 0f), Offset(midX, size.height), strokeWidth = Tokens.EditorCutLine.toPx())
            }

            // Aspect ratio tiles: Custom, 9:16, 16:9, 1:1, 4:3, 2:1.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("video-editor-crop-aspects"),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                CropAspect.entries.forEach { aspect ->
                    val active = crop.aspect == aspect
                    Box(
                        modifier = Modifier
                            .heightIn(min = Tokens.TouchTarget)
                            .clip(Tokens.PanelShape)
                            .background(if (active) MaterialTheme.colorScheme.primaryContainer else GlassPalette.OledBlack, Tokens.PanelShape)
                            .border(Tokens.Hairline, if (active) cyan else MaterialTheme.colorScheme.outline, Tokens.PanelShape)
                            .clickable {
                                crop = EditorDetents.cropForAspect(aspect, sourceAspect, crop.rotationDeg)
                            }
                            .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
                            .testTag("video-editor-crop-aspect-${aspect.name.lowercase()}")
                            .semantics { selected = active },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            aspect.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else ink,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
