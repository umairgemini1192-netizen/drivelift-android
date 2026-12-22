package com.drivelift.app.feature.vault.ui

import android.graphics.BitmapFactory
import com.drivelift.app.ui.shimmer
import com.drivelift.app.ui.DriveLiftLoader
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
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
import com.drivelift.app.feature.vault.VaultPhoneMoveAsk
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.drivelift.app.feature.vault.VaultMoveProgress
import com.drivelift.app.transfer.Destination
import com.drivelift.app.ui.RisingBar
import com.drivelift.app.ui.SelectionActionBar
import com.drivelift.app.feature.vault.VaultPhase
import com.drivelift.app.feature.vault.VaultUiState
import com.drivelift.app.feature.vault.engine.VaultDateFilter
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultFilterModel
import com.drivelift.app.feature.vault.engine.VaultFilterState
import com.drivelift.app.feature.vault.engine.VaultKind
import com.drivelift.app.feature.vault.engine.VaultMediaFilter
import com.drivelift.app.feature.vault.engine.VaultOriginalsPlan
import com.drivelift.app.feature.vault.engine.VaultSortOrder
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.ui.DashboardSortControl
import com.drivelift.app.ui.DashboardSortOption
import com.drivelift.app.ui.GlassBackdrop
import com.drivelift.app.ui.GlassLevel
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.GlassSurface
import com.drivelift.app.ui.GridDensity
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.glassBar
import com.drivelift.app.ui.pinchGridDensity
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
    /** Move to Drive on the selection bar: opens the app's destination sheet. */
    val onMoveToDrive: () -> Unit = {},
    val onCancelMove: () -> Unit = {},
    /** "Choose a Drive folder" in the sheet: opens the app's Drive folder picker. */
    val onBrowseFolders: () -> Unit = {},
    val onCloseFolders: () -> Unit = {},
    /** A destination was chosen: the files go into the app's Transfers queue. */
    val onMoveTo: (Destination) -> Unit = {},
    val onMoveGallerySaves: () -> Unit = {},
    val onDismissGallerySaves: () -> Unit = {},
    /** Move to a phone folder on the selection bar: opens the list of the phone's folders. */
    val onMoveToPhone: () -> Unit = {},
    val onCancelMoveToPhone: () -> Unit = {},
    /** A phone folder was picked from the list: its name, path and storage volume, shown for confirmation. */
    val onChoosePhoneFolder: (name: String, path: String, volume: String) -> Unit = { _, _, _ -> },
    val onConfirmMoveToPhone: () -> Unit = {},
    val onCancelPhoneMoveConfirm: () -> Unit = {},
)

/** What the viewer's top bar can do for the file it shows. */
data class VaultViewerActions(
    val onClose: () -> Unit,
    val onExport: () -> Unit,
    val onDelete: () -> Unit,
    /** Move to Drive for this one file, through the app's destination sheet and Transfers. */
    val onMoveToDrive: () -> Unit = {},
    /** Move this one file to a folder on the phone. */
    val onMoveToPhone: () -> Unit = {},
)

/**
 * The app's shared Move to Drive parts, handed in by the vault window (they need the app's view
 * model): the destination sheet and the Drive folder picker the Phone screen uses.
 */
class VaultDriveParts(
    val destinationSheet: @Composable (
        title: String,
        body: String,
        onDismiss: () -> Unit,
        onBrowse: () -> Unit,
        onChosen: (Destination) -> Unit,
        onChosenPhone: (name: String, path: String, volume: String) -> Unit,
    ) -> Unit = { _, _, _, _, _, _ -> },
    val folderPicker: @Composable (onClose: () -> Unit, onPick: (Destination) -> Unit) -> Unit = { _, _ -> },
    /** Legacy phone folder sheet slot kept for callers. */
    val phoneFolderSheet: @Composable (title: String, body: String, onDismiss: () -> Unit, onChosen: (name: String, path: String, volume: String) -> Unit) -> Unit =
        { _, _, _, _ -> },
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
    driveParts: VaultDriveParts = VaultDriveParts(),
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
            val moving = state.moveProgress
            if (moving != null && state.busy == null && state.unlocked && !state.selecting && state.viewing == null) {
                VaultMoveCard(moving)
            }
            if (state.unlocked) {
                if (state.selecting && state.viewing == null) BackHandler(onBack = actions.onClearSelection)
                state.askMove?.let { ids ->
                    val context = LocalContext.current
                    val bytes = state.entries.filter { it.id in ids }.sumOf { it.size }
                    if (state.pickingFolder) {
                        BackHandler(onBack = actions.onCloseFolders)
                        Box(Modifier.fillMaxSize().background(GlassPalette.OledBlack).testTag("vault-folder-picker")) {
                            driveParts.folderPicker(actions.onCloseFolders, actions.onMoveTo)
                        }
                    } else {
                        driveParts.destinationSheet(
                            if (ids.size == 1) "Move 1 item" else "Move ${ids.size} items",
                            "${formatBytes(context, bytes)}. $VAULT_UNIFIED_MOVE_WARNING",
                            actions.onCancelMove,
                            actions.onBrowseFolders,
                            actions.onMoveTo,
                            actions.onChoosePhoneFolder,
                        )
                    }
                }
                state.askPhoneMove?.let { ids ->
                    val context = LocalContext.current
                    val bytes = state.entries.filter { it.id in ids }.sumOf { it.size }
                    driveParts.phoneFolderSheet(
                        if (ids.size == 1) "Move 1 item to a phone folder" else "Move ${ids.size} items to a phone folder",
                        "${formatBytes(context, bytes)}. $VAULT_PHONE_MOVE_NOTE",
                        actions.onCancelMoveToPhone,
                        actions.onChoosePhoneFolder,
                    )
                }
                state.confirmPhoneMove?.let { ask ->
                    VaultPhoneMoveDialog(ask, actions.onConfirmMoveToPhone, actions.onCancelPhoneMoveConfirm)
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
                            onMoveToDrive = {
                                actions.onCloseViewer()
                                actions.onClearSelection()
                                actions.onToggleSelect(entry)
                                actions.onMoveToDrive()
                            },
                            onMoveToPhone = {
                                actions.onCloseViewer()
                                actions.onClearSelection()
                                actions.onToggleSelect(entry)
                                actions.onMoveToPhone()
                            },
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VaultOpen(
    state: VaultUiState,
    actions: VaultActions,
    loadThumbnail: suspend (VaultEntry) -> ImageBitmap?,
) {
    var filterState by remember { mutableStateOf(VaultFilterState()) }
    var gridDensity by rememberSaveable { mutableStateOf(GridDensity.MEDIUM) }
    var showFilterMenu by remember { mutableStateOf(false) }
    val availableSources = remember(state.entries) { VaultFilterModel.availableSources(state.entries) }
    val filteredEntries = remember(state.entries, filterState) { VaultFilterModel.apply(state.entries, filterState) }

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
                DriveLiftLoader()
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
                val activeCount = filterState.activeFilterCount
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Tokens.Medium, vertical = Tokens.Tiny),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                    ) {
                        Box {
                            OutlinedButton(
                                onClick = { showFilterMenu = true },
                                shape = Tokens.PillShape,
                                border = BorderStroke(
                                    if (activeCount > 0) Tokens.Dashboard.HighlightBorder else Tokens.Hairline,
                                    if (activeCount > 0) GlassPalette.PrimaryCyan else GlassPalette.WellEdge,
                                ),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (activeCount > 0) GlassPalette.HighlightWash else GlassPalette.Well,
                                    contentColor = if (activeCount > 0) GlassPalette.PrimaryCyan else MaterialTheme.colorScheme.onSurface,
                                ),
                                contentPadding = PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small),
                                modifier = Modifier
                                    .heightIn(min = Tokens.TouchTarget)
                                    .testTag("vault-filter-control"),
                            ) {
                                Icon(
                                    Icons.Outlined.FilterList,
                                    contentDescription = null,
                                    modifier = Modifier.size(Tokens.IconSmall),
                                )
                                Spacer(Modifier.width(Tokens.Tiny))
                                Text(
                                    text = if (activeCount > 0) "Filter ($activeCount)" else "Filter",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.width(Tokens.Tiny))
                                Icon(
                                    Icons.Outlined.KeyboardArrowDown,
                                    contentDescription = null,
                                    modifier = Modifier.size(Tokens.IconSmall),
                                )
                            }
                            DropdownMenu(
                                expanded = showFilterMenu,
                                onDismissRequest = { showFilterMenu = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                val mediaItems = listOf(
                                    VaultMediaFilter.ALL to "All media",
                                    VaultMediaFilter.PHOTOS to "Photos",
                                    VaultMediaFilter.VIDEOS to "Videos",
                                )
                                mediaItems.forEach { (kind, label) ->
                                    val isOn = filterState.media == kind
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        trailingIcon = {
                                            if (isOn) Icon(Icons.Outlined.Check, contentDescription = null, tint = GlassPalette.PrimaryCyan)
                                        },
                                        onClick = {
                                            showFilterMenu = false
                                            filterState = filterState.copy(media = kind)
                                        },
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                DropdownMenuItem(
                                    text = { Text("All sources") },
                                    trailingIcon = {
                                        if (filterState.sourceApp == null) Icon(Icons.Outlined.Check, contentDescription = null, tint = GlassPalette.PrimaryCyan)
                                    },
                                    onClick = {
                                        showFilterMenu = false
                                        filterState = filterState.copy(sourceApp = null)
                                    },
                                )
                                availableSources.forEach { source ->
                                    val isOn = filterState.sourceApp == source
                                    DropdownMenuItem(
                                        text = { Text(source) },
                                        trailingIcon = {
                                            if (isOn) Icon(Icons.Outlined.Check, contentDescription = null, tint = GlassPalette.PrimaryCyan)
                                        },
                                        onClick = {
                                            showFilterMenu = false
                                            filterState = filterState.copy(sourceApp = source)
                                        },
                                    )
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                VaultDateFilter.entries.forEach { option ->
                                    val isOn = filterState.date == option
                                    DropdownMenuItem(
                                        text = { Text(if (option == VaultDateFilter.ALL) "Any date" else option.label) },
                                        trailingIcon = {
                                            if (isOn) Icon(Icons.Outlined.Check, contentDescription = null, tint = GlassPalette.PrimaryCyan)
                                        },
                                        onClick = {
                                            showFilterMenu = false
                                            filterState = filterState.copy(date = option)
                                        },
                                    )
                                }
                                if (activeCount > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    DropdownMenuItem(
                                        text = { Text("Clear filters", color = GlassPalette.PrimaryCyan) },
                                        onClick = {
                                            showFilterMenu = false
                                            filterState = VaultFilterState(sort = filterState.sort)
                                        },
                                    )
                                }
                            }
                        }
                        DashboardSortControl(
                            options = VaultSortOrder.entries.map { DashboardSortOption(it.id, it.label) },
                            selectedId = filterState.sort.id,
                            onSelect = { id ->
                                VaultSortOrder.entries.firstOrNull { it.id == id }?.let { next ->
                                    filterState = filterState.copy(sort = next)
                                }
                            },
                            modifier = Modifier.testTag("vault-sort-control"),
                        )
                    }
                    IconButton(
                        onClick = { gridDensity = gridDensity.nextAccessible() },
                        modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-grid-density"),
                    ) {
                        Icon(
                            Icons.Outlined.PhotoSizeSelectLarge,
                            contentDescription = "Thumbnail size: ${gridDensity.label}",
                        )
                    }
                }
                if (filteredEntries.isEmpty()) {
                    VaultMessage(
                        icon = Icons.Outlined.Lock,
                        title = "No files match these filters",
                        body = "Try another filter or clear filters to show all encrypted files in your vault.",
                        tag = "vault-filtered-empty",
                        action = "Clear filters" to { filterState = VaultFilterState(sort = filterState.sort) },
                    )
                } else {
                    Box(Modifier.weight(1f)) {
                        VaultGrid(
                            entries = filteredEntries,
                            selected = state.selected,
                            moving = state.moving,
                            density = gridDensity,
                            onDensityChange = { gridDensity = it },
                            actions = actions,
                            loadThumbnail = loadThumbnail,
                        )
                    }
                }
            }
        }
        if (state.phase is VaultPhase.Ready && state.entries.isNotEmpty()) {
            val picked = state.entries.filter { it.id in state.selected }
            RisingBar(visible = state.selecting) {
                SelectionActionBar(
                    count = picked.size,
                    bytes = picked.sumOf { it.size },
                    onClear = actions.onClearSelection,
                    onMoveToDrive = actions.onMoveToDrive,
                    moveEnabled = picked.any { it.id !in state.moving },
                    moveLabel = "Move",
                    modifier = Modifier.navigationBarsPadding(),
                    extras = {
                        Text(
                            VAULT_UNIFIED_MOVE_WARNING,
                            style = MaterialTheme.typography.bodySmall,
                            color = GlassPalette.HudAmber,
                            modifier = Modifier.padding(top = Tokens.Tiny).testTag("vault-move-note"),
                        )
                    },
                )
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Text(
                    "Vault",
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    modifier = Modifier.semantics { heading() },
                )
                Row(
                    modifier = Modifier
                        .clip(Tokens.PillShape)
                        .background(GlassPalette.ChartBacking, Tokens.PillShape)
                        .border(Tokens.Hairline, GlassPalette.SuccessGreen, Tokens.PillShape)
                        .padding(horizontal = Tokens.Small, vertical = Tokens.Hairline),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                ) {
                    Box(Modifier.size(Tokens.StatusDot).clip(CircleShape).background(GlassPalette.SuccessGreen))
                    Text("Encrypted", style = MaterialTheme.typography.labelSmall, color = GlassPalette.SuccessGreen, maxLines = 1)
                }
            }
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
        if (state.phase is VaultPhase.Ready && state.entries.isNotEmpty()) {
            // The way into selecting (a long press on a file works too), for Move to Drive.
            IconButton(
                onClick = actions.onSelectAll,
                modifier = Modifier.size(Tokens.TouchTarget).testTag("vault-select"),
            ) {
                Icon(Icons.Outlined.SelectAll, contentDescription = "Select files")
            }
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
    moving: Set<String>,
    density: GridDensity,
    onDensityChange: (GridDensity) -> Unit,
    actions: VaultActions,
    loadThumbnail: suspend (VaultEntry) -> ImageBitmap?,
) {
    val selecting = selected.isNotEmpty()
    val gridState = rememberLazyGridState()
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = density.phoneMinCell),
        modifier = Modifier
            .fillMaxSize()
            .pinchGridDensity(
                gridState = gridState,
                density = density,
                onDensityChange = onDensityChange,
            )
            .testTag("vault-grid"),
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
                moving = entry.id in moving,
                onTap = { if (selecting) actions.onToggleSelect(entry) else actions.onOpen(entry) },
                onLongPress = { actions.onToggleSelect(entry) },
                selecting = selecting,
                loadThumbnail = loadThumbnail,
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }, key = "vault-keep-note") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(Tokens.Gutter),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
            ) {
                Text(
                    "Pinch to resize",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("vault-pinch-hint"),
                )
                Text(
                    VAULT_KEEP_NOTE,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("vault-keep-note"),
                )
            }
        }
    }
}

@Composable
private fun VaultTile(
    entry: VaultEntry,
    selected: Boolean,
    moving: Boolean,
    selecting: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    loadThumbnail: suspend (VaultEntry) -> ImageBitmap?,
) {
    val context = LocalContext.current
    // Shimmers while the thumbnail is decrypted; one that cannot be read ends on its kind icon.
    var thumbDone by remember(entry.id) { mutableStateOf(!entry.hasThumbnail) }
    val thumb by produceState<ImageBitmap?>(initialValue = null, entry.id) {
        value = if (entry.hasThumbnail) loadThumbnail(entry) else null
        thumbDone = true
    }
    GlassSurface(
        level = GlassLevel.Panel,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("vault-tile-${entry.id}")
            .semantics {
                this.selected = selected
                val parts = buildList {
                    if (selected) add("Selected")
                    if (moving) add("Moving to Drive")
                    else if (entry.sentToDrive) add("On Drive")
                }
                if (parts.isNotEmpty()) stateDescription = parts.joinToString(", ")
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
                    .background(GlassPalette.Thumb)
                    .shimmer(active = !thumbDone),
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
                if (moving) {
                    // In the app's Transfers queue: it leaves the vault once its Drive copy is checked.
                    Icon(
                        Icons.Outlined.CloudUpload,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(Tokens.Tiny)
                            .background(MaterialTheme.colorScheme.tertiary, CircleShape)
                            .padding(Tokens.Hairline)
                            .size(Tokens.IconSmall)
                            .testTag("vault-moving-${entry.id}"),
                    )
                } else if (entry.sentToDrive) {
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
                val fraction = if (busy.total > 1) (busy.done.toFloat() / busy.total).coerceIn(0f, 1f) else 0f
                val percentLabel = if (busy.total > 1) "${(fraction * 100).toInt()}%" else "..."
                com.drivelift.app.ui.DotArcGauge(
                    fraction = fraction,
                    label = percentLabel,
                    active = true,
                    indeterminate = busy.total <= 1,
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("$tag-gauge"),
                )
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
private fun VaultPhoneMoveDialog(ask: VaultPhoneMoveAsk, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onCancel) {
        VaultDialogFrame("vault-phone-move") {
            Text(
                if (ask.names.size == 1) "Move 1 file to ${ask.folder.name}?" else "Move ${ask.names.size} files to ${ask.folder.name}?",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                buildString {
                    append("${ask.folder.relativePath.trimEnd('/')}  ·  ${formatBytes(context, ask.names.sumOf { it.second })}. ")
                    append("On the phone they are normal files, not encrypted. Each one leaves the vault only after its copy is checked.")
                    if (ask.other > 0) append(if (ask.other == 1) " 1 file is not a photo or video and stays in the vault." else " ${ask.other} files are not photos or videos and stay in the vault.")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Small),
            )
            ask.names.take(PHONE_MOVE_NAMES_SHOWN).forEach { (name, size) ->
                Text(
                    "$name  ·  ${formatBytes(context, size)}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Tokens.Tiny),
                )
            }
            if (ask.names.size > PHONE_MOVE_NAMES_SHOWN) {
                Text(
                    "and ${ask.names.size - PHONE_MOVE_NAMES_SHOWN} more",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Tiny),
                )
            }
            VaultDialogButtons(
                primaryLabel = "Move",
                onPrimary = onConfirm,
                primaryDanger = false,
                secondaryLabel = "Cancel",
                onSecondary = onCancel,
                tag = "vault-phone-move",
            )
        }
    }
}

/** How many file names the move confirmation lists before "and N more". */
private const val PHONE_MOVE_NAMES_SHOWN = 5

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

/** What Transfers is doing with a vault file now: uploading it, or checking its Drive copy. */
@Composable
private fun VaultMoveCard(progress: VaultMoveProgress) {
    val context = LocalContext.current
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Tokens.Edge), contentAlignment = Alignment.BottomCenter) {
        GlassSurface(
            level = GlassLevel.Island,
            modifier = Modifier.fillMaxWidth().widthIn(max = Tokens.ReadableWidth).testTag("vault-moving"),
        ) {
            Column(Modifier.fillMaxWidth().padding(Tokens.Gutter)) {
                // The same dotted gauge as Transfers and the Downloader: outer arcs for the run,
                // inner arcs for this file (owner report, 20 December 2026: "its not uniform").
                com.drivelift.app.ui.DotArcGauge(
                    fraction = progress.fraction,
                    label = "${(progress.fraction * 100).toInt()}%",
                    modifier = Modifier.align(Alignment.CenterHorizontally).testTag("vault-moving-gauge"),
                    fileFraction = progress.fileFraction,
                    active = !progress.checking,
                )
                Text(
                    (if (progress.checking) "Checking the Drive copy of " else "Moving to Drive: ") + progress.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = buildString {
                    if (progress.total > 0) append("${formatBytes(context, progress.sent)} of ${formatBytes(context, progress.total)}")
                    if (!progress.checking && progress.bytesPerSec > 0) append("  ·  ${formatBytes(context, progress.bytesPerSec)}/s")
                    append(if (progress.left == 1) "  ·  1 file left" else "  ·  ${progress.left} files left")
                }
                Text(
                    detail.removePrefix("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Tiny),
                )
            }
        }
    }
}

internal const val BUSY_IMPORT_NOTE = "Each file is checked against its original before it is listed."
internal const val VAULT_UNIFIED_MOVE_WARNING =
    "Files will leave Vault encryption. Copies on this phone or Google Drive are not encrypted; " +
        "each file leaves the vault only after its copy is checked."

internal const val VAULT_PHONE_MOVE_NOTE =
    "Photos and videos go into the folder you pick as normal files, not encrypted. " +
        "Each one leaves the vault only after its copy is checked."

internal const val VAULT_MOVE_NOTE =
    "Files go through Transfers like any Move to Drive. On Drive they are normal files, not encrypted. " +
        "Each one leaves the vault only after its Drive copy is checked."

internal const val VAULT_KEEP_NOTE =
    "The vault is not backed up. Uninstalling DriveLift, clearing its storage or resetting the phone deletes it for good, so export anything you want to keep elsewhere."

private const val MAX_LISTED = 5
