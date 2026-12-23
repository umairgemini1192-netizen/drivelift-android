package com.drivelift.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag

/**
 * The bar that rises over a grid while files are selected: the count and size, then Clear, the
 * trash, any [tools], and Move to Drive, then any [extras] below. One bar for every grid that can
 * select files (the Phone folders and the vault), so a selection always looks and works the same.
 * Its buttons are at least 48 dp tall.
 */
@Composable
internal fun SelectionActionBar(
    count: Int,
    bytes: Long,
    onClear: () -> Unit,
    onMoveToDrive: () -> Unit,
    modifier: Modifier = Modifier,
    moveEnabled: Boolean = true,
    /** The trash button and what it says to a screen reader; no trash button when null. */
    onDelete: (() -> Unit)? = null,
    deleteEnabled: Boolean = true,
    deleteDescription: String = "Move selected to this phone's trash",
    /** Rename, shown beside the count when exactly one file is selected; no Rename when null. */
    onRename: (() -> Unit)? = null,
    tools: @Composable RowScope.() -> Unit = {},
    extras: @Composable ColumnScope.() -> Unit = {},
    /** The move button's words; the vault says Move, since its sheet offers phone folders too. */
    moveLabel: String = "Move to Drive",
) {
    val context = LocalContext.current
    Box(modifier.fillMaxWidth().glassBar().testTag("selection-action-bar")) {
        // The count and size sit on their own line above the actions, so they are never squeezed
        // at any size.
        val summary: @Composable () -> Unit = {
            Text("$count items", style = MaterialTheme.typography.titleMedium)
            Text(
                formatBytes(context, bytes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Medium)) {
            // Rename sits with the count when exactly one file is selected, so the action row
            // below keeps its width at every text size.
            SummaryWithRename(
                showRename = onRename != null && count == 1,
                onRename = { onRename?.invoke() },
            ) { summary() }
            Row(
                Modifier.fillMaxWidth().padding(top = Tokens.Small),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = onClear, modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("selection-clear")) { Text("Clear") }
                if (onDelete != null) {
                    IconButton(onClick = onDelete, enabled = deleteEnabled, modifier = Modifier.size(Tokens.TouchTarget).testTag("selection-delete")) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = deleteDescription,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                tools()
                Button(
                    onClick = onMoveToDrive,
                    enabled = moveEnabled,
                    modifier = Modifier.weight(1f).heightIn(min = Tokens.TouchTarget).testTag("selection-move-to-drive"),
                ) { Text(moveLabel) }
            }
            extras()
        }
    }
}
