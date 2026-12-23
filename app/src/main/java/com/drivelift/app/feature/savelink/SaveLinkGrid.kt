package com.drivelift.app.feature.savelink

import android.content.ClipboardManager
import com.drivelift.app.ui.DriveLiftLoader
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.drivelift.app.data.FileSort
import com.drivelift.app.data.MediaItem
import com.drivelift.app.data.SortField
import com.drivelift.app.data.matchesQuery
import com.drivelift.app.data.sortedFiles
import com.drivelift.app.ui.DashboardStatTile
import com.drivelift.app.ui.DayHeader
import com.drivelift.app.ui.FolderFindBar
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.GridDensity
import com.drivelift.app.ui.LongPressGuard
import com.drivelift.app.ui.ThumbCell
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.dragSelect
import com.drivelift.app.ui.formatBytes
import com.drivelift.app.ui.formatDuration
import com.drivelift.app.ui.pinchGridDensity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM yyyy")

private sealed interface SaveEntry {
    data class Header(val key: String, val label: String, val ids: List<Long>) : SaveEntry
    data class Tile(val item: DownloadEntity) : SaveEntry
}

private val IdSetSaver = listSaver<Set<Long>, Long>(save = { it.toList() }, restore = { it.toSet() })

/**
 * The Save to DriveLift screen: the paste drop-down and list actions on top, then the saved and saving items in the same
 * thumbnail grid as the phone folders (day headers, search, sort, hold to select, pinch to resize).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SaveLinkContent(
    items: List<DownloadEntity>,
    progress: SaveProgress.State,
    message: String?,
    onBack: () -> Unit,
    onSave: (String) -> Unit,
    onCancel: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onRetryFailed: () -> Unit,
    onClearFinished: () -> Unit,
    onSignIn: () -> Unit = {},
    onSignInInstagram: () -> Unit = {},
    onSignInFacebook: () -> Unit = {},
    onOpen: ((DownloadEntity) -> Unit)? = null,
    media: List<MediaItem> = emptyList(),
    density: GridDensity? = null,
    onDensityChange: ((GridDensity) -> Unit)? = null,
    onSizeKnown: (id: Long, width: Int, height: Int) -> Unit = { _, _, _ -> },
    /**
     * The whole batch for the progress panel, read without the list's row limit (Codex review); null
     * counts from [items], which is enough when the queue is short (previews and tests).
     */
    batchItems: List<DownloadEntity>? = null,
) {
    val context = LocalContext.current
    // Never list files saved into the encrypted Vault here; they appear only inside the Vault.
    val visibleItems = remember(items) { items.filterNot(SaveVaultRule::isSavedInVault) }
    val phoneSavedItems = remember(visibleItems) { visibleItems.filter { it.status == DownloadStatus.SAVED.name } }
    val phoneSavedBytes = remember(phoneSavedItems) { phoneSavedItems.sumOf { it.bytes } }
    var text by rememberSaveable { mutableStateOf("") }
    var localDensity by rememberSaveable { mutableStateOf(GridDensity.MEDIUM) }
    val gridDensity = density ?: localDensity
    val changeDensity: (GridDensity) -> Unit = { next ->
        if (onDensityChange != null) onDensityChange(next) else localDensity = next
    }
    var query by rememberSaveable { mutableStateOf("") }
    // Codex review: the batch keeps its start while files finish one by one, so finished files stay in
    // Done and the totals, and the gauge never falls back between files. It resets once nothing waits.
    val batchStartHolder = rememberSaveable { longArrayOf(NO_BATCH) }
    val batchSource = batchItems ?: visibleItems
    val batchStart = SaveBatchModel.batchStart(batchSource, batchStartHolder[0].takeIf { it != NO_BATCH })
    batchStartHolder[0] = batchStart ?: NO_BATCH
    val batch = remember(batchSource, progress, batchStart) { SaveBatchModel.summary(batchSource, progress, batchStart) }
    var sort by rememberSaveable { mutableStateOf(FileSort.PHONE_DEFAULT) }
    var selected by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    var detailsId by rememberSaveable { mutableStateOf(-1L) }
    // The paste panel is a drop-down (owner requests, 14 December 2026): it starts closed as one slim
    // search-bar row, even on an empty list ("Header is not hidden taking substantial space"), and opens to
    // the field and the Paste and Save buttons only when tapped, or while a link is typed in it.
    var pasteOpenChoice by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val pasteOpen = pasteOpenChoice ?: text.isNotBlank()

    val shown = remember(visibleItems, query, sort) {
        sortedFiles(
            visibleItems.filter { matchesQuery(it.name, query) }, sort,
            name = { it.name }, id = { it.id.toString() }, date = { it.createdAt }, size = { it.bytes },
        )
    }
    val entries = remember(shown, sort) {
        val out = ArrayList<SaveEntry>(shown.size + 16)
        if (sort.field == SortField.DATE) {
            val zone = ZoneId.systemDefault()
            shown.groupBy { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
                .forEach { (day, list) ->
                    out += SaveEntry.Header("h$day", day.format(DAY_FORMAT), list.map { it.id })
                    list.forEach { out += SaveEntry.Tile(it) }
                }
        } else {
            shown.forEach { out += SaveEntry.Tile(it) }
        }
        out
    }
    val indexById = remember(shown) { HashMap<Long, Int>().apply { shown.forEachIndexed { i, m -> put(m.id, i) } } }
    val liveIds = remember(visibleItems) { visibleItems.map { it.id }.toSet() }
    val selection = remember(selected, liveIds) { selected.filter { it in liveIds }.toSet() }
    val selectionRef = remember { mutableStateOf(selection) }
    selectionRef.value = selection
    val details = remember(detailsId, visibleItems) { visibleItems.firstOrNull { it.id == detailsId } }
    val gridState = rememberLazyGridState()
    val longPress = remember { LongPressGuard() }
    val autoScroll = remember { mutableFloatStateOf(0f) }
    val pinchActive = remember { booleanArrayOf(false) }
    LaunchedEffect(autoScroll.floatValue) {
        if (autoScroll.floatValue != 0f) {
            while (true) {
                gridState.scrollBy(autoScroll.floatValue)
                kotlinx.coroutines.delay(10)
            }
        }
    }
    BackHandler {
        when {
            details != null -> detailsId = -1L
            selection.isNotEmpty() -> selected = emptySet()
            else -> onBack()
        }
    }

    fun tap(item: DownloadEntity) {
        if (longPress.consume(item.id)) return
        when (SaveTiles.tapAction(item, selection.isNotEmpty())) {
            TapAction.TOGGLE_SELECTION -> selected = if (item.id in selection) selection - item.id else selection + item.id
            TapAction.OPEN_VIEWER -> if (onOpen != null) onOpen(item) else openSaved(context, item)
            TapAction.SHOW_DETAILS -> detailsId = item.id
        }
    }

    Box(Modifier.fillMaxSize().testTag("save-link-screen")) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                title = {
                    Column {
                        Text(
                            if (selection.isEmpty()) "Save to DriveLift" else "${selection.size} selected",
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (visibleItems.isNotEmpty()) {
                            Text(
                                if (selection.isEmpty()) "Tap to open. Hold to select, or hold and drag for a range."
                                else "Remove them from this list, or tap more to add.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (selection.isEmpty()) {
                        IconButton(onClick = onBack, modifier = Modifier.size(Tokens.TouchTarget)) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                        }
                    } else {
                        IconButton(onClick = { selected = emptySet() }, modifier = Modifier.size(Tokens.TouchTarget)) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                        }
                    }
                },
                actions = {
                    if (visibleItems.isNotEmpty()) {
                        val all = shown.isNotEmpty() && shown.all { it.id in selection }
                        IconButton(
                            onClick = { changeDensity(gridDensity.nextAccessible()) },
                            modifier = Modifier.size(Tokens.TouchTarget),
                        ) {
                            Icon(Icons.Outlined.PhotoSizeSelectLarge, contentDescription = "Thumbnail size: ${gridDensity.label}")
                        }
                        TextButton(
                            onClick = {
                                val ids = shown.map { it.id }
                                selected = if (all) selection - ids.toSet() else selection + ids
                            },
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget),
                        ) { Text(if (all) "Select none" else "Select all") }
                    }
                },
            )
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = gridDensity.phoneMinCell),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(Tokens.GridGap),
                verticalArrangement = Arrangement.spacedBy(Tokens.GridGap),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("save-link-list")
                    .pinchGridDensity(
                        gridState = gridState,
                        density = gridDensity,
                        onDensityChange = changeDensity,
                        onPinchStateChange = { pinchActive[0] = it },
                    )
                    .dragSelect(
                        state = gridState,
                        isPinching = { pinchActive[0] },
                        autoScroll = { autoScroll.floatValue = it },
                        indexOfKey = { key -> (key as? Long)?.let(indexById::get) },
                        current = { selectionRef.value },
                        guard = longPress,
                        idAt = { shown[it].id },
                        onRange = { base, from, to ->
                            val range = if (from <= to) from..to else to..from
                            selected = base + range.map { shown[it].id }
                        },
                    ),
            ) {
                item(key = "paste", span = { GridItemSpan(maxLineSpan) }) {
                    PastePanel(
                        open = pasteOpen,
                        onOpenChange = { pasteOpenChoice = it },
                        text = text,
                        onTextChange = { text = it },
                        message = message,
                        onSave = {
                            onSave(text)
                            text = ""
                        },
                    )
                }
                // Owner request, 16 December 2026: the same progress view as Transfers while files are
                // waiting or saving: gauge, totals, counts and each file's size, speed and folder.
                if (batch != null) {
                    item(key = "progress", span = { GridItemSpan(maxLineSpan) }) {
                        SaveBatchPanel(summary = batch, onCancel = onCancel, onRetry = onRetry)
                    }
                }
                if (visibleItems.isEmpty()) {
                    item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            "Nothing saved to your phone yet. Files saved to the Vault appear only inside the Vault.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Tokens.Edge, vertical = Tokens.Medium).testTag("save-link-empty"),
                        )
                    }
                } else {
                    item(key = "actions", span = { GridItemSpan(maxLineSpan) }) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                        ) {
                            if (phoneSavedItems.isNotEmpty()) {
                                DashboardStatTile(
                                    value = if (phoneSavedItems.size == 1) {
                                        "1 file saved · ${formatBytes(context, phoneSavedBytes)}"
                                    } else {
                                        "${phoneSavedItems.size} files saved · ${formatBytes(context, phoneSavedBytes)}"
                                    },
                                    label = "On this phone",
                                    icon = Icons.Outlined.CheckCircle,
                                    iconTint = GlassPalette.SuccessGreen,
                                    modifier = Modifier.fillMaxWidth().testTag("save-link-phone-summary"),
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                            ) {
                                if (visibleItems.any { it.status == DownloadStatus.FAILED.name }) {
                                    TextButton(onClick = onRetryFailed, modifier = Modifier.heightIn(min = Tokens.TouchTarget)) {
                                        Text("Retry failed")
                                    }
                                }
                                if (visibleItems.any { it.status in SaveTiles.REMOVABLE }) {
                                    TextButton(onClick = onClearFinished, modifier = Modifier.heightIn(min = Tokens.TouchTarget)) {
                                        Text("Clear finished")
                                    }
                                }
                            }
                        }
                    }
                    item(key = "find", span = { GridItemSpan(maxLineSpan) }) {
                        FolderFindBar(query = query, onQueryChange = { query = it }, sort = sort, onSortChange = { sort = it })
                    }
                    if (shown.isEmpty()) {
                        item(key = "no-match", span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                "Nothing in this list matches “${query.trim()}”.",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(Tokens.Edge),
                            )
                        }
                    }
                    items(
                        entries,
                        key = { e -> when (e) { is SaveEntry.Header -> e.key; is SaveEntry.Tile -> e.item.id } },
                        span = { e -> if (e is SaveEntry.Header) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                        contentType = { e -> if (e is SaveEntry.Header) 0 else 1 },
                    ) { entry ->
                        when (entry) {
                            is SaveEntry.Header -> DayHeader(
                                label = entry.label,
                                count = entry.ids.size,
                                allSelected = entry.ids.all { it in selection },
                                onToggle = { all ->
                                    selected = if (all) selection - entry.ids.toSet() else selection + entry.ids
                                },
                            )
                            is SaveEntry.Tile -> SaveTile(
                                item = entry.item,
                                progress = progress,
                                media = remember(entry.item.savedUri, media) { savedMediaItem(entry.item.savedUri, media) },
                                selected = entry.item.id in selection,
                                selecting = selection.isNotEmpty(),
                                onTap = { tap(entry.item) },
                                onSelect = { selected = selection + entry.item.id },
                                onSizeKnown = onSizeKnown,
                            )
                        }
                    }
                }
            }
            if (selection.isNotEmpty()) {
                val removable = remember(selection, visibleItems) {
                    visibleItems.filter { it.id in selection && it.status in SaveTiles.REMOVABLE }.map { it.id }
                }
                GlassPanel(
                    Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Small)
                        .testTag("save-link-selection-bar"),
                ) {
                    FlowRow(
                        modifier = Modifier.padding(Tokens.Gutter),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                    ) {
                        OutlinedButton(onClick = { selected = emptySet() }, modifier = Modifier.heightIn(min = Tokens.TouchTarget)) {
                            Text("Clear")
                        }
                        Button(
                            onClick = {
                                removable.forEach(onRemove)
                                selected = emptySet()
                            },
                            enabled = removable.isNotEmpty(),
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-remove-selected"),
                        ) { Text("Remove from list (${removable.size})") }
                    }
                }
            }
        }
        details?.let { item ->
            DetailsCard(
                item = item,
                progress = progress,
                onDismiss = { detailsId = -1L },
                onCancel = onCancel,
                onRetry = {
                    onRetry(it)
                    detailsId = -1L
                },
                onRemove = {
                    onRemove(it)
                    detailsId = -1L
                },
                onSignIn = onSignIn,
                onSignInInstagram = onSignInInstagram,
                onSignInFacebook = onSignInFacebook,
            )
        }
    }
}

/** The paste panel as a drop-down: one "Paste a link" row that opens to the field and the Paste and Save buttons. */
@Composable
private fun PastePanel(
    open: Boolean,
    onOpenChange: (Boolean) -> Unit,
    text: String,
    onTextChange: (String) -> Unit,
    message: String?,
    onSave: () -> Unit,
) {
    val context = LocalContext.current
    if (!open) {
        // Closed: one slim row shaped like the search bar, so the list gets the screen.
        Column(Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .clip(MaterialTheme.shapes.extraLarge)
                    .border(Tokens.Hairline, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.extraLarge)
                    .clickable(onClickLabel = "Open") { onOpenChange(true) }
                    .semantics { stateDescription = "Closed" }
                    .padding(horizontal = Tokens.Medium)
                    .testTag("save-link-paste-toggle"),
            ) {
                Icon(
                    Icons.Outlined.Link,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                Text(
                    "Paste a link",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = Tokens.Small),
                )
                Icon(
                    Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (message != null) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Tiny).testTag("save-link-message"),
                )
            }
        }
        return
    }
    GlassPanel(Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Small)) {
        Column(Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Tiny)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .clickable(onClickLabel = if (open) "Close" else "Open") { onOpenChange(!open) }
                    .semantics { stateDescription = if (open) "Open" else "Closed" }
                    .testTag("save-link-paste-toggle"),
            ) {
                Icon(
                    Icons.Outlined.Link,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(Tokens.IconSmall),
                )
                Text(
                    "Paste a link",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).padding(start = Tokens.Small),
                )
                Icon(
                    if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (open) {
                PasteFields(
                    text = text,
                    onTextChange = onTextChange,
                    onPaste = { onTextChange(readClipboard(context)) },
                    onSave = onSave,
                )
            }
            if (message != null) {
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Tokens.Small).testTag("save-link-message"),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PasteFields(text: String, onTextChange: (String) -> Unit, onPaste: () -> Unit, onSave: () -> Unit) {
    Column(Modifier.padding(bottom = Tokens.Small), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
        Text(
            "Pictures and videos are saved at the largest quality the link gives. " +
                "Saves from X, Instagram and Facebook go into your Vault and show only there.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            label = { Text("Link to a picture or video") },
            singleLine = false,
            maxLines = 3,
            modifier = Modifier.fillMaxWidth().testTag("save-link-field"),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            OutlinedButton(
                onClick = onPaste,
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-paste"),
            ) { Text("Paste") }
            Button(
                onClick = onSave,
                enabled = text.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GlassPalette.PrimaryCyan,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = GlassPalette.HudTileDisabled,
                    disabledContentColor = MaterialTheme.colorScheme.outline,
                ),
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-save"),
            ) {
                // X, Instagram and Facebook links save into the Vault, so the button says where.
                val firstLink = text.trim().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                Text(if (SaveVaultRule.toVault(firstLink)) "Save to Vault" else "Save to phone")
            }
        }
    }
}

/** One tile of the Save to DriveLift grid, drawn with the same thumbnail cell the folder screen uses. */
@Composable
private fun SaveTile(
    item: DownloadEntity,
    progress: SaveProgress.State,
    media: MediaItem?,
    selected: Boolean,
    selecting: Boolean,
    onTap: () -> Unit,
    onSelect: () -> Unit,
    onSizeKnown: (Long, Int, Int) -> Unit,
) {
    val context = LocalContext.current
    // An older saved video has no stored size: read it from the file once and keep it on the row.
    LaunchedEffect(item.id, item.status, item.width, item.height) {
        val uri = item.savedUri
        val needs = item.status == DownloadStatus.SAVED.name && uri != null && !SaveVaultRule.isVaultUri(uri) &&
            (item.width <= 0 || item.height <= 0) && (media?.isVideo ?: SaveTiles.isVideo(item))
        if (needs && uri != null) {
            SaveTiles.readVideoSize(context, uri)?.let { onSizeKnown(item.id, it.first, it.second) }
        }
    }
    val tile = SaveTiles.content(item, progress, media)
    ThumbCell(
        model = tile.thumbnail,
        contentDescription = tile.description,
        selected = selected,
        selecting = selecting,
        onTap = onTap,
        onSelect = onSelect,
        modifier = Modifier.testTag("save-link-row-${item.id}"),
        clickLabel = if (tile.kind == TileKind.SAVED) "Open" else "Show details",
    ) {
        if (tile.kind != TileKind.SAVED) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.45f)))
            Text(
                item.name,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.TopStart).padding(Tokens.Snug),
            )
        }
        when (tile.kind) {
            TileKind.SAVING, TileKind.WAITING -> {
                val ring = Modifier.align(Alignment.Center).size(Tokens.TouchTarget)
                val color = MaterialTheme.colorScheme.inverseOnSurface
                val fraction = tile.progress
                if (tile.kind == TileKind.SAVING && fraction != null) {
                    com.drivelift.app.ui.LightFillBar(
                        fraction = fraction,
                        status = com.drivelift.app.ui.LightFillStatus.RUNNING,
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = Tokens.Medium),
                    )
                } else if (tile.kind == TileKind.SAVING) {
                    DriveLiftLoader(modifier = ring, color = color)
                } else {
                    Text("Waiting", style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.align(Alignment.Center))
                }
                // The live speed in the corner opposite the resolution, so both fit on a small tile.
                tile.speedText?.let { TileTag(it, Modifier.align(Alignment.BottomEnd).testTag("save-link-speed-${item.id}")) }
            }
            TileKind.FAILED, TileKind.CANCELLED -> ErrorBadge(cancelled = tile.kind == TileKind.CANCELLED)
            TileKind.SAVED -> if (tile.inVault) {
                // Nothing of a vault file shows outside the vault: a lock, and a tap opens the vault.
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.align(Alignment.Center).size(Tokens.TouchTarget)
                        .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.6f), CircleShape)
                        .padding(Tokens.Small)
                        .testTag("save-link-vault-${item.id}"),
                )
                TileTag(VaultSaveSink.FOLDER_LABEL, Modifier.align(Alignment.TopStart))
            } else if (tile.isVideo) {
                Icon(
                    Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.align(Alignment.Center).size(Tokens.TouchTarget)
                        .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.6f), CircleShape)
                        .padding(Tokens.Small),
                )
                if (tile.durationMs > 0) TileTag(formatDuration(tile.durationMs), Modifier.align(Alignment.BottomEnd))
            }
        }
        val resolution = tile.resolution
        if (tile.isVideo && resolution != null) {
            TileTag(resolution, Modifier.align(Alignment.BottomStart).testTag("save-link-resolution-${item.id}"))
        }
    }
}

@Composable
private fun BoxScope.ErrorBadge(cancelled: Boolean) {
    Icon(
        if (cancelled) Icons.Outlined.Cancel else Icons.Outlined.ErrorOutline,
        contentDescription = null,
        tint = if (cancelled) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.align(Alignment.Center).size(Tokens.TouchTarget),
    )
}

@Composable
private fun TileTag(label: String, modifier: Modifier) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.inverseOnSurface,
        modifier = modifier.padding(Tokens.Snug)
            .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.8f), Tokens.TagShape)
            .padding(horizontal = Tokens.TagPaddingHorizontal, vertical = Tokens.Hairline),
    )
}

/**
 * Details for a tile that is not finished: the status line (with its diagnostic code), the size when known,
 * and the actions that fit its state. A card over a scrim inside the screen, so it is captured with the screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.DetailsCard(
    item: DownloadEntity,
    progress: SaveProgress.State,
    onDismiss: () -> Unit,
    onCancel: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onSignIn: () -> Unit,
    onSignInInstagram: () -> Unit = {},
    onSignInFacebook: () -> Unit = {},
) {
    val context = LocalContext.current
    val failed = item.status == DownloadStatus.FAILED.name
    val needsX = failed && XModel.asksForSignIn(item.lastError)
    val needsInstagram = failed && IgModel.asksForSignIn(item.lastError)
    val needsFacebook = failed && FbModel.asksForSignIn(item.lastError)
    Box(
        Modifier.matchParentSize()
            .background(Color.Black.copy(alpha = 0.5f))
            .clickable(onClickLabel = "Close details", onClick = onDismiss)
            .testTag("save-link-details-scrim"),
    )
    GlassPanel(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(Tokens.Edge).testTag("save-link-details-${item.id}"),
    ) {
        Column(
            Modifier.padding(Tokens.Gutter).heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                if (SaveVaultRule.isSharedFileSource(item.source)) "Shared from another app" else SaveLinkModel.displayHost(item.source),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            SaveTiles.sizeDetail(item)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("save-link-size-detail"))
            }
            if (item.status == DownloadStatus.DOWNLOADING.name) {
                val total = if (progress.id == item.id && progress.total > 0) progress.total else item.total
                val bytes = if (progress.id == item.id) progress.bytes else item.bytes
                if (total > 0) {
                    com.drivelift.app.ui.LightFillBar(fraction = (bytes.toFloat() / total).coerceIn(0f, 1f), modifier = Modifier.fillMaxWidth())
                } else {
                    com.drivelift.app.ui.LightFillBar(fraction = null, modifier = Modifier.fillMaxWidth())
                }
            }
            Text(
                downloadStatusLine(context, item, progress),
                style = MaterialTheme.typography.bodyMedium,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("save-link-status-line"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                when (item.status) {
                    DownloadStatus.QUEUED.name, DownloadStatus.DOWNLOADING.name ->
                        TextButton(
                            onClick = { onCancel(item.id) },
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-cancel-${item.id}"),
                        ) { Text("Cancel") }
                    DownloadStatus.FAILED.name, DownloadStatus.CANCELLED.name -> {
                        if (needsX) {
                            TextButton(
                                onClick = onSignIn,
                                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-sign-in-${item.id}"),
                            ) { Text("Sign in to X") }
                        }
                        if (needsInstagram) {
                            TextButton(
                                onClick = onSignInInstagram,
                                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-ig-sign-in-${item.id}"),
                            ) { Text("Sign in to Instagram") }
                        }
                        if (needsFacebook) {
                            TextButton(
                                onClick = onSignInFacebook,
                                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-fb-sign-in-${item.id}"),
                            ) { Text("Sign in to Facebook") }
                        }
                        TextButton(
                            onClick = { onRetry(item.id) },
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-retry-${item.id}"),
                        ) { Text("Retry") }
                        TextButton(
                            onClick = { onRemove(item.id) },
                            modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("save-link-remove-${item.id}"),
                        ) { Text("Remove") }
                    }
                    else -> TextButton(onClick = { onRemove(item.id) }, modifier = Modifier.heightIn(min = Tokens.TouchTarget)) {
                        Text("Remove from list")
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Tokens.TouchTarget)) { Text("Close") }
            }
        }
    }
}

private fun readClipboard(context: Context): String {
    val manager = context.getSystemService(ClipboardManager::class.java) ?: return ""
    val clip = manager.primaryClip ?: return ""
    if (clip.itemCount == 0) return ""
    return clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
}

private const val NO_BATCH = Long.MIN_VALUE
