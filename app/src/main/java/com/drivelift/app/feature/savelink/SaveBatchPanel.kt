package com.drivelift.app.feature.savelink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.drivelift.app.ui.GlassLevel
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.LightFillBar
import com.drivelift.app.ui.LightFillCard
import com.drivelift.app.ui.LightFillStatus
import com.drivelift.app.ui.Tokens

/**
 * The Downloader's progress panel, laid out like the Transfers screen: the LightFill card with the
 * percentage, what is happening now, the bytes saved of the known total with the speed and time
 * left, the counts, and each waiting, saving or failed file with its own size, speed and folder.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SaveBatchPanel(
    summary: SaveBatchModel.Summary,
    onCancel: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = Tokens.Edge).testTag("save-link-progress")) {
        val batchStatus = when {
            summary.moving -> LightFillStatus.RUNNING
            summary.failed > 0 && summary.saving == 0 && summary.waiting == 0 -> LightFillStatus.FAILED
            summary.waiting > 0 && summary.saving == 0 -> LightFillStatus.WAITING
            else -> LightFillStatus.DONE
        }
        LightFillCard(
            fraction = summary.fraction,
            label = "${(summary.fraction * 100).toInt()}%",
            status = batchStatus,
            level = GlassLevel.Hero,
            modifier = Modifier.padding(top = Tokens.Medium).testTag(if (summary.fileFraction != null) "progress-gauge-split" else "progress-gauge"),
            fileFraction = summary.fileFraction,
            active = summary.moving,
        )
        Text(
            summary.status,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = Tokens.Medium).testTag("save-link-progress-status"),
        )
        Text(
            summary.detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Tokens.Small).testTag("save-link-progress-detail"),
        )
        summary.unknownNote?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Tiny),
            )
        }
        GlassPanel(Modifier.fillMaxWidth().padding(top = Tokens.Gutter)) {
            FlowRow(
                modifier = Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium).testTag("save-link-progress-counts"),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Section),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                BatchStat("Waiting", summary.waiting)
                BatchStat("Saving", summary.saving)
                BatchStat("Done", summary.done)
                if (summary.failed > 0) BatchStat("Failed", summary.failed)
            }
        }
        Text(
            "Files",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = Tokens.Edge, bottom = Tokens.Tiny),
        )
        // The tiles below already list every file, so the panel shows the first few rows and opens the rest on a tap.
        var expanded by rememberSaveable { mutableStateOf(false) }
        val limit = if (expanded) SaveBatchModel.MAX_ROWS else SaveBatchModel.FOLDED_ROWS
        summary.rows.take(limit).forEach { row ->
            BatchRow(row = row, onCancel = { onCancel(row.id) }, onRetry = { onRetry(row.id) })
        }
        val hidden = summary.rows.size - limit
        if (!expanded && hidden > 0) {
            TextButton(
                onClick = { expanded = true },
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-progress-more"),
            ) { Text(if (hidden == 1) "Show 1 more file" else "Show $hidden more files") }
        } else if (expanded) {
            if (hidden > 0) {
                Text(
                    if (hidden == 1) "and 1 more file" else "and $hidden more files",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Tiny),
                )
            }
            if (summary.rows.size > SaveBatchModel.FOLDED_ROWS) {
                TextButton(
                    onClick = { expanded = false },
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-progress-less"),
                ) { Text("Show fewer") }
            }
        }
    }
}

@Composable
private fun BatchStat(label: String, value: Int) {
    Column {
        Text("$value", style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun BatchRow(row: SaveBatchModel.Row, onCancel: () -> Unit, onRetry: () -> Unit) {
    val icon: ImageVector
    var tint = MaterialTheme.colorScheme.onSurfaceVariant
    when (row.kind) {
        TileKind.SAVING -> { icon = Icons.Outlined.Download; tint = MaterialTheme.colorScheme.primary }
        TileKind.FAILED -> { icon = Icons.Outlined.ErrorOutline; tint = MaterialTheme.colorScheme.error }
        else -> icon = Icons.Outlined.Schedule
    }
    GlassPanel(Modifier.fillMaxWidth().padding(vertical = Tokens.Tiny).testTag("save-link-progress-row-${row.id}")) {
        Row(
            Modifier.fillMaxWidth().padding(start = Tokens.Gutter, end = Tokens.Tiny, top = Tokens.Medium, bottom = Tokens.Medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(Tokens.Icon))
            Column(Modifier.weight(1f).padding(start = Tokens.Gutter, end = Tokens.Small)) {
                Text(row.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    row.line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("save-link-progress-line-${row.id}"),
                )
                row.progress?.let { fraction ->
                    LightFillBar(
                        fraction = fraction,
                        status = when (row.kind) {
                            TileKind.FAILED -> LightFillStatus.FAILED
                            TileKind.WAITING -> LightFillStatus.WAITING
                            TileKind.SAVED -> LightFillStatus.DONE
                            else -> LightFillStatus.RUNNING
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = Tokens.Snug),
                    )
                }
                row.problem?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (row.kind == TileKind.FAILED) {
                IconButton(onClick = onRetry) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Retry ${row.name}")
                }
            } else {
                IconButton(onClick = onCancel) {
                    Icon(Icons.Outlined.Close, contentDescription = "Cancel ${row.name}")
                }
            }
        }
    }
}
