package com.drivelift.app.feature.vault.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import com.drivelift.app.feature.vault.VaultBusy
import com.drivelift.app.feature.vault.VaultPhase
import com.drivelift.app.feature.vault.VaultUiState
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultOriginalsPlan
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.GlassLevel
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.GlassSurface
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.glassBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Everything the vault screen can ask for. Defaults do nothing, for previews and tests. */
data class VaultActions(
    val onUnlock: () -> Unit = {},
    val onOpenSecuritySettings: () -> Unit = {},
    /** Opens the vault on a phone with no screen lock and no fingerprint or face at all. */
    val onOpenWithoutLock: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onAdd: () -> Unit = {},
    val onOpen: (VaultEntry) -> Unit = {},
    val onCloseViewer: () -> Unit = {},
    val onExport: (VaultEntry) -> Unit = {},
    val onAskDelete: (VaultEntry) -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onCancelDelete: () -> Unit = {},
    val onTrashOriginals: () -> Unit = {},
    val onKeepOriginals: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    /** A long press on a file, or a tap while picking: picks or unpicks it. */
    val onToggleSelect: (VaultEntry) -> Unit = {},
    val onSelectAll: () -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onSendToDrive: () -> Unit = {},
    val onConfirmSend: () -> Unit = {},
    val onCancelSend: () -> Unit = {},
    val onMoveGallerySaves: () -> Unit = {},
    val onDismissGallerySaves: () -> Unit = {},
)

/** What the viewer's top bar can do for the file it shows. */
data class VaultViewerActions(
    val onClose: () -> Unit,
    val onExport: () -> Unit,
    val onDelete: () -> Unit,
)

/** Decrypts a vault thumbnail in memory. Nothing is written to disk. */
suspend fun loadVaultThumbnail(store: VaultStore, entry: VaultEntry): ImageBitmap? = withContext(Dispatchers.IO) {
    val bytes = runCatching { store.readThumbnail(entry) }.getOrNull() ?: return@withContext null
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}

@Composable
fun VaultScreen(
    state: VaultUiState,
    actions: VaultActions,
    loadThumbnail: suspend (VaultEntry) -> ImageBitmap? = { null },
    viewer: @Composable (VaultEntry, VaultViewerActions) -> Unit = { _, _ -> },
) {
    GlassBackdrop(modifier = Modifier.fillMaxSize().testTag("vault-root"), blurred = !state.unlocked) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            when {
                !state.unlocked && !state.canUnlock -> VaultGateCard(
                    title = "This phone has no screen lock",
                    body = "The vault opens with your fingerprint, face or phone screen lock, and this phone has none yet. " +
                        "You can open it now, but anyone holding the phone could too. Your encrypted files stay as they are.",
                    primaryLabel = "Open security settings",
                    onPrimary = actions.onOpenSecuritySettings,
                    secondaryLabel = "Open the vault anyway",
                    onSecondary = actions.onOpenWithoutLock,
                    onClose = actions.onClose,
                    tag = "vault-needs-screen-lock",
                )
                !state.unlocked -> VaultGateCard(
                    title = "Vault is locked",
                    body = "Files in the vault are encrypted on this phone. Unlock with your fingerprint, face or screen lock to see them.",
                    primaryLabel = "Unlock",
                    onPrimary = actions.onUnlock,
                    onClose = actions.onClose,
                    tag = "vault-locked",
                )
                else -> VaultOpen(state, actions, loadThumbnail)
            }
            state.busy?.let { VaultBusyCard(it, BUSY_IMPORT_NOTE) }
            val sending = state.sending
            if (sending != null && state.busy == null) VaultBusyCard(sending, BUSY_DRIVE_NOTE, tag = "vault-sending")
            if (state.unlocked) {
                if (state.selecting && state.viewing == null) BackHandler(onBack = actions.onClearSelection)
                state.confirmSend?.let { ids ->
                    VaultSendDialog(ids.size, actions.onConfirmSend, actions.onCancelSend)
                }
                state.originals?.let { plan ->
                    if (state.busy == null) VaultOriginalsDialog(plan, actions.onTrashOriginals, actions.onKeepOriginals)
                }
                state.confirmDelete?.let { entry ->
                    VaultDeleteDialog(entry, actions.onConfirmDelete, actions.onCancelDelete)
                }
                state.viewing?.let { entry ->
                    BackHandler(onBack = actions.onCloseViewer)
                    viewer(
                        entry,
                        VaultViewerActions(
                            onClose = actions.onCloseViewer,
                            onExport = { actions.onExport(entry) },
                            onDelete = { actions.onAskDelete(entry) },
                        ),
                    )
                }
            }
            val notice = state.notice
            if (notice != null && state.busy == null && state.originals == null) {
                VaultNotice(notice, actions.onDismissNotice)
            }
        }
    }
}

@Composable
private fun VaultGateCard(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    onClose: () -> Unit,
    tag: String,
    secondaryLabel: String? = null,
    onSecondary: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Tokens.Edge, vertical = Tokens.Gutter),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        GlassSurface(
            level = GlassLevel.Hero,
            modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth).testTag(tag),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Section),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Tokens.EmptyState),
                )
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Tokens.Gutter).semantics { heading() },
                )
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Tokens.Small, bottom = Tokens.Section),
                )
                Button(
                    onClick = onPrimary,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget).testTag("vault-gate-primary"),
                ) { Text(primaryLabel) }
                if (secondaryLabel != null) {
                    OutlinedButton(
                        onClick = onSecondary,
                        modifier = Modifier.padding(top = Tokens.Small).fillMaxWidth().heightIn(min = Tokens.TouchTarget)
                            .testTag("vault-gate-secondary"),
                    ) { Text(secondaryLabel) }
                }
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.padding(top = Tokens.Small).fillMaxWidth().heightIn(min = Tokens.TouchTarget).testTag("vault-gate-close"),
                ) { Text("Close") }
            }
        }
    }
}

@Composable
private fun VaultOpen(
    state: VaultUiState,
    actions: VaultActions,
    loadThumbnail: suspend (VaultEntry) -> ImageBitmap?,
) {
    Column(Modifier.fillMaxSize()) {
        if (state.selecting) VaultSelectionBar(state, actions) else VaultTopBar(state, actions)
        if (state.phase is VaultPhase.Ready && state.gallerySaves.isNotEmpty() && !state.selecting) {
            VaultGallerySavesCard(
                count = state.gallerySaves.size,
                busy = state.busy != null,
                onMove = actions.onMoveGallerySaves,
                onDismiss = actions.onDismissGallerySaves,
            )
        }
        when (val phase = state.phase) {
            VaultPhase.Loading -> Box(Modifier.fillMaxSize().testTag("vault-loading"), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            is VaultPhase.Problem -> VaultMessage(
                icon = Icons.Outlined.Lock,
                title = "The vault cannot be opened",
                body = phase.message.ifBlank { "The vault could not be read." } +
                    " Your encrypted files are still on this phone and nothing was changed.",
                tag = "vault-problem",
                action = null,
            )
            VaultPhase.Ready -> if (state.entries.isEmpty()) {
                VaultMessage(
                    icon = Icons.Outlined.Lock,
                    title = "Your vault is empty",
                    body = "Add photos, videos and documents. They are encrypted on this phone and open only here, after you unlock. " +
                        VAULT_KEEP_NOTE,
                    tag = "vault-empty",
                    action = "Add files" to actions.onAdd,
                )
            } else {
                VaultGrid(state.entries, state.selected, actions, loadThumbnail)
            }
        }
    }
}

@Composable
private fun VaultTopBar(state: VaultUiState, actions: VaultActions) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassBar(Tokens.PanelShape)
            .statusBarsPadding()
            .padding(horizontal = Tokens.Small, vertical = Tokens.Small)
            .testTag("vault-top-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions.onClose, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-close")) {
            Icon(Icons.Outlined.Close, contentDescription = "Close vault")
        }
        Column(Modifier.weight(1f).padding(horizontal = Tokens.Small)) {
            Text(
                "Vault",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                modifier = Modifier.semantics { heading() },
            )
            val total = state.entries.sumOf { it.size }
            val count = state.entries.size
            val subtitle = when {
                state.phase !is VaultPhase.Ready -> "Encrypted on this phone"
                count == 0 -> "Encrypted on this phone"
                else -> (if (count == 1) "1 file" else "$count files") + ", " + formatBytes(context, total) + ", encrypted"
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (state.phase is VaultPhase.Ready) {
            IconButton(
                onClick = actions.onAdd,
                enabled = state.busy == null,
                modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-add"),
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "Add files to the vault")
            }
        }
    }
}

@Composable
private fun VaultMessage(
    icon: ImageVector,
    title: String,
    body: String,
    tag: String,
    action: Pair<String, () -> Unit>?,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(Tokens.Edge)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        GlassPanel(modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth)) {
            Column(
                Modifier.fillMaxWidth().padding(Tokens.Edge),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(Tokens.EmptyState))
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Tokens.Medium),
                )
                Text(
                    body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Tokens.Small),
                )
                if (action != null) {
                    Button(
                        onClick = action.second,
                        modifier = Modifier
                            .padding(top = Tokens.Gutter)
                            .fillMaxWidth()
                            .heightIn(min = Tokens.TouchTarget)
                            .testTag("$tag-action"),
                    ) { Text(action.first) }
                }
            }
        }
    }
}

@Composable
private fun VaultGrid(
    entries: List<VaultEntry>,
    selected: Set<String>,
    actions: VaultActions,
    loadThumbnail: suspend (VaultEntry) -> ImageBitmap?,
) {
    val selecting = selected.isNotEmpty()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = Tokens.GridCell),
        modifier = Modifier.fillMaxSize().testTag("vault-grid"),
        contentPadding = PaddingValues(
            start = Tokens.Medium,
            end = Tokens.Medium,
            top = Tokens.Medium,
            bottom = Tokens.EmptyState,
        ),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        items(entries, key = { it.id }) { entry ->
            VaultTile(
                entry = entry,
                selected = entry.id in selected,
                onTap = { if (selecting) actions.onToggleSelect(entry) else actions.onOpen(entry) },
                onLongPress = { actions.onToggleSelect(entry) },
                selecting = selecting,
                loadThumbnail = loadThumbnail,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }, key = "vault-keep-note") {
            Text(
                VAULT_KEEP_NOTE,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(Tokens.Gutter).testTag("vault-keep-note"),
            )
        }
    }
}

@Composable
private fun VaultTile(
    entry: VaultEntry,
    selected: Boolean,
    selecting: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    loadThumbnail: suspend (VaultEntry) -> ImageBitmap?,
) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(initialValue = null, entry.id) {
        value = if (entry.hasThumbnail) loadThumbnail(entry) else null
    }
    GlassSurface(
        level = GlassLevel.Panel,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vault-tile-${entry.id}")
            .semantics {
                this.selected = selected
                if (entry.sentToDrive) stateDescription = if (selected) "Selected, on Drive" else "On Drive"
                else if (selected) stateDescription = "Selected"
            },
        shape = Tokens.ThumbShape,
        borderBrush = if (selected) SolidColor(MaterialTheme.colorScheme.primary) else null,
        onClick = onTap,
        onClickLabel = when {
            !selecting -> "Open"
            selected -> "Unselect"
            else -> "Select"
        },
        onLongClick = onLongPress,
        onLongClickLabel = if (selected) "Unselect" else "Select",
    ) {
        Column(Modifier.fillMaxWidth().padding(Tokens.Tiny)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(Tokens.ThumbShape)
                    .background(GlassPalette.Thumb),
                contentAlignment = Alignment.Center,
            ) {
                val bitmap = thumb
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        kindIcon(entry.kind),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(Tokens.Header),
                    )
                }
                if (entry.sentToDrive) {
                    // The done mark: this file was sent to Drive and the copy there was checked.
                    Icon(
                        Icons.Outlined.CloudDone,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(Tokens.Tiny)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                            .padding(Tokens.Hairline)
                            .size(Tokens.IconSmall)
                            .testTag("vault-on-drive-${entry.id}"),
                    )
                }
                if (selecting) {
                    Icon(
                        if (selected) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(Tokens.Tiny)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), CircleShape)
                            .size(Tokens.IconSmall)
                            .testTag("vault-check-${entry.id}"),
                    )
                }
                if (entry.kind == VaultKind.VIDEO && bitmap != null) {
                    Icon(
                        Icons.Outlined.Videocam,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(Tokens.Tiny)
                            .size(Tokens.IconSmall),
                    )
                }
            }
            Text(
                entry.name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Tokens.Tiny, start = Tokens.Tiny, end = Tokens.Tiny),
            )
            Text(
                formatBytes(context, entry.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.padding(start = Tokens.Tiny, end = Tokens.Tiny, bottom = Tokens.Tiny),
            )
        }
    }
}

internal fun kindIcon(kind: VaultKind): ImageVector = when (kind) {
    VaultKind.IMAGE -> Icons.Outlined.Image
    VaultKind.VIDEO -> Icons.Outlined.Videocam
    VaultKind.AUDIO -> Icons.Outlined.MusicNote
    VaultKind.PDF -> Icons.Outlined.PictureAsPdf
    VaultKind.TEXT -> Icons.Outlined.Description
    VaultKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

@Composable
private fun VaultBusyCard(busy: VaultBusy, note: String, tag: String = "vault-busy") {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Tokens.Edge), contentAlignment = Alignment.BottomCenter) {
        GlassSurface(
            level = GlassLevel.Island,
            modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth).testTag(tag),
        ) {
            Column(Modifier.fillMaxWidth().padding(Tokens.Gutter)) {
                val label = if (busy.total > 1) "${busy.label} ${busy.done + 1} of ${busy.total}" else "${busy.label}..."
                Text(label, style = MaterialTheme.typography.titleSmall)
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Tiny, bottom = Tokens.Small),
                )
                if (busy.total > 1) {
                    LinearProgressIndicator(
                        progress = { busy.done.toFloat() / busy.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun VaultNotice(text: String, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Tokens.Edge), contentAlignment = Alignment.BottomCenter) {
        GlassSurface(
            level = GlassLevel.Island,
            modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth).testTag("vault-notice"),
        ) {
            Column(Modifier.fillMaxWidth().padding(start = Tokens.Gutter, end = Tokens.Small, top = Tokens.Medium, bottom = Tokens.Tiny)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End).heightIn(min = Tokens.TouchTarget).testTag("vault-notice-ok"),
                ) { Text("OK") }
            }
        }
    }
}

@Composable
private fun VaultDialogFrame(tag: String, content: @Composable () -> Unit) {
    // Dialogs sit on the solid surfaceContainer role (see Theme.kt) so the grid behind never shows through.
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = AlertDialogDefaults.shape,
        modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth).testTag(tag),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(Tokens.Edge),
        ) { content() }
    }
}

@Composable
private fun VaultDialogButtons(
    primaryLabel: String?,
    onPrimary: () -> Unit,
    primaryDanger: Boolean,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    tag: String,
) {
    val stacked = LocalDensity.current.fontScale >= Tokens.STACK_AT_FONT_SCALE ||
        LocalConfiguration.current.screenWidthDp < Tokens.COMPACT_WIDTH_DP
    val primary: @Composable (Modifier) -> Unit = { modifier ->
        if (primaryLabel != null) {
            Button(
                onClick = onPrimary,
                colors = if (primaryDanger) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = modifier.heightIn(min = Tokens.TouchTarget).testTag("$tag-primary"),
            ) { Text(primaryLabel, textAlign = TextAlign.Center) }
        }
    }
    val secondary: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedButton(
            onClick = onSecondary,
            modifier = modifier.heightIn(min = Tokens.TouchTarget).testTag("$tag-secondary"),
        ) { Text(secondaryLabel, textAlign = TextAlign.Center) }
    }
    Spacer(Modifier.padding(top = Tokens.Gutter))
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            primary(Modifier.fillMaxWidth())
            secondary(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Small, Alignment.End), modifier = Modifier.fillMaxWidth()) {
            secondary(Modifier)
            primary(Modifier)
        }
    }
}

@Composable
private fun VaultOriginalsDialog(plan: VaultOriginalsPlan, onTrash: () -> Unit, onKeep: () -> Unit) {
    Dialog(onDismissRequest = onKeep) {
        VaultDialogFrame("vault-originals") {
            val added = plan.eligible.size + plan.heldByTransfer.size + plan.notPhoneMedia.size
            Text(
                "Remove the originals?",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                (if (added == 1) "1 file is" else "$added files are") +
                    " now encrypted in the vault and matched byte for byte against the original. " +
                    "The originals are still on your phone, outside the vault.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Small),
            )
            if (plan.eligible.isNotEmpty()) {
                VaultFileGroup(
                    heading = if (plan.eligible.size == 1) "Can go to this phone's trash" else "${plan.eligible.size} can go to this phone's trash",
                    names = plan.eligible.map { it.name },
                    tag = "vault-originals-eligible",
                )
                Text(
                    "Android asks you to confirm. Until Android empties its trash, you can restore them from your Files or Photos app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Small),
                )
            }
            if (plan.heldByTransfer.isNotEmpty()) {
                VaultFileGroup(
                    heading = "Kept, a Drive upload still needs them",
                    names = plan.heldByTransfer.map { it.name },
                    tag = "vault-originals-held",
                )
            }
            if (plan.notPhoneMedia.isNotEmpty()) {
                VaultFileGroup(
                    heading = "Kept, DriveLift cannot remove these. Delete them yourself if you want",
                    names = plan.notPhoneMedia.map { it.name },
                    tag = "vault-originals-manual",
                )
            }
            VaultDialogButtons(
                primaryLabel = when (plan.eligible.size) {
                    0 -> null
                    1 -> "Move 1 to trash"
                    else -> "Move ${plan.eligible.size} to trash"
                },
                onPrimary = onTrash,
                primaryDanger = true,
                secondaryLabel = "Keep originals",
                onSecondary = onKeep,
                tag = "vault-originals",
            )
        }
    }
}

@Composable
private fun VaultFileGroup(heading: String, names: List<String>, tag: String) {
    Column(Modifier.padding(top = Tokens.Gutter).testTag(tag)) {
        Text(heading, style = MaterialTheme.typography.titleSmall)
        val shown = names.take(MAX_LISTED)
        shown.forEach { name ->
            Text(
                name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Tokens.Tiny),
            )
        }
        if (names.size > shown.size) {
            Text(
                "and ${names.size - shown.size} more",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Tiny),
            )
        }
    }
}

@Composable
private fun VaultDeleteDialog(entry: VaultEntry, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Dialog(onDismissRequest = onCancel) {
        VaultDialogFrame("vault-delete") {
            Text(
                "Delete from the vault?",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "${entry.name} will be deleted for good. It does not go to any trash and cannot be recovered. " +
                    "Export it first if you want to keep a copy.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Small),
            )
            VaultDialogButtons(
                primaryLabel = "Delete for good",
                onPrimary = onConfirm,
                primaryDanger = true,
                secondaryLabel = "Cancel",
                onSecondary = onCancel,
                tag = "vault-delete",
            )
        }
    }
}

@Composable
private fun VaultSelectionBar(state: VaultUiState, actions: VaultActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassBar(Tokens.PanelShape)
            .statusBarsPadding()
            .padding(horizontal = Tokens.Small, vertical = Tokens.Small)
            .testTag("vault-selection-bar"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = actions.onClearSelection, modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-selection-clear")) {
            Icon(Icons.Outlined.Close, contentDescription = "Stop selecting")
        }
        val count = state.selected.size
        Text(
            if (count == 1) "1 selected" else "$count selected",
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            modifier = Modifier.weight(1f).padding(horizontal = Tokens.Small).semantics { heading() },
        )
        IconButton(
            onClick = actions.onSelectAll,
            enabled = count < state.entries.size,
            modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-select-all"),
        ) {
            Icon(Icons.Outlined.SelectAll, contentDescription = "Select all")
        }
        Button(
            onClick = actions.onSendToDrive,
            enabled = state.sending == null,
            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("vault-send-to-drive"),
        ) {
            Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(Tokens.IconSmall))
            Text("Send to Drive", modifier = Modifier.padding(start = Tokens.Tiny), maxLines = 1)
        }
    }
}

/** Earlier X, Instagram and Facebook saves still in the Gallery, offered for a move. Nothing moves unasked. */
@Composable
private fun VaultGallerySavesCard(count: Int, busy: Boolean, onMove: () -> Unit, onDismiss: () -> Unit) {
    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Tokens.Medium, end = Tokens.Medium, top = Tokens.Medium)
            .testTag("vault-gallery-saves"),
    ) {
        Column(Modifier.fillMaxWidth().padding(Tokens.Gutter)) {
            Text(
                if (count == 1) "1 earlier save is still in your Gallery" else "$count earlier saves are still in your Gallery",
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "These came from X, Instagram or Facebook before saves went to the vault. " +
                    "They are in Pictures/DriveLift or Movies/DriveLift, where Google Photos can see them. " +
                    "Moving them encrypts and checks each one; you then choose whether the originals go to the trash.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Tiny),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small, Alignment.End),
                modifier = Modifier.fillMaxWidth().padding(top = Tokens.Small),
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("vault-gallery-saves-later"),
                ) { Text("Not now") }
                Button(
                    onClick = onMove,
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("vault-gallery-saves-move"),
                ) { Text("Move into the vault") }
            }
        }
    }
}

@Composable
private fun VaultSendDialog(count: Int, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Dialog(onDismissRequest = onCancel) {
        VaultDialogFrame("vault-send") {
            Text(
                if (count == 1) "Send 1 file to Drive?" else "Send $count files to Drive?",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                "They upload to My Drive, in DriveLift Backup, Vault. On Drive they are normal files, not encrypted. " +
                    "Each one is checked against the vault copy and then marked as on Drive. The vault copies stay here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Small),
            )
            VaultDialogButtons(
                primaryLabel = "Send to Drive",
                onPrimary = onConfirm,
                primaryDanger = false,
                secondaryLabel = "Cancel",
                onSecondary = onCancel,
                tag = "vault-send",
            )
        }
    }
}

internal const val BUSY_IMPORT_NOTE = "Each file is checked against its original before it is listed."
internal const val BUSY_DRIVE_NOTE = "Each file is checked against the vault copy before it is marked as on Drive. You can leave the vault meanwhile."

internal const val VAULT_KEEP_NOTE =
    "The vault is not backed up. Uninstalling DriveLift, clearing its storage or resetting the phone deletes it for good, so export anything you want to keep elsewhere."

private const val MAX_LISTED = 5
