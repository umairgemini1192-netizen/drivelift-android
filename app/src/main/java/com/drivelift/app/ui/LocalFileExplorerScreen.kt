package com.drivelift.app.ui

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.heightIn
import java.io.File
import com.drivelift.app.data.LocalFileActions
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.data.LocalFileCategory
import com.drivelift.app.data.LocalFileOpener
import com.drivelift.app.data.LocalFileType
import com.drivelift.app.data.resolveLocalMimeType
import com.drivelift.app.data.LocalFsEntry
import com.drivelift.app.data.buildBreadcrumbs
import com.drivelift.app.data.localFileTypeLabel
import com.drivelift.app.data.matchesQuery
import com.drivelift.app.transfer.describeError
import kotlinx.coroutines.CancellationException

/**
 * Full All-Files Local Explorer (`/storage/emulated/0`) with MANAGE_EXTERNAL_STORAGE prompt,
 * quick category filters (Documents, Downloads, APKs & ZIPs, Photos, Videos), clickable folder
 * breadcrumbs, crisp file-type icons, and native tap-to-open via FileProvider.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalFileExplorerScreen(
    vm: AppViewModel,
    initialCategory: LocalFileCategory = LocalFileCategory.ALL,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val explorer = vm.localExplorer
    val rootPath = remember(explorer) { explorer.rootPath() }

    var hasAccess by remember(explorer) { mutableStateOf(explorer.hasAllFilesAccess()) }
    var categoryName by rememberSaveable(initialCategory) { mutableStateOf(initialCategory.name) }
    val selectedCategory = remember(categoryName) {
        LocalFileCategory.entries.firstOrNull { it.name == categoryName } ?: LocalFileCategory.ALL
    }
    var currentPath by rememberSaveable(rootPath) { mutableStateOf(rootPath) }
    var query by rememberSaveable { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<LocalFsEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    // Thumbnails by default, like the Drive browser; the list stays one tap away.
    var gridView by rememberSaveable { mutableStateOf(true) }
    var detailsFor by remember { mutableStateOf<LocalFsEntry?>(null) }
    val gridDensity by vm.gridDensity.collectAsStateWithLifecycle()
    // The file open in DriveLift's own viewer (photos, videos, PDFs, text, audio, ZIPs), if any.
    var viewingPath by rememberSaveable { mutableStateOf<String?>(null) }
    // Files picked for the app's shared file actions (a long press starts picking), by path.
    var selected by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Files waiting to be moved into another folder on this phone: open it, then Move here.
    var heldForMove by rememberSaveable { mutableStateOf(listOf<String>()) }
    // The files the action that is open acts on: the selection, or one file from its details sheet.
    var acting by remember { mutableStateOf<List<LocalFsEntry>>(emptyList()) }
    var showDestination by remember { mutableStateOf(false) }
    // DriveLift's own trash confirmation, when Android would not show one (see trash()).
    var trashAsk by remember { mutableStateOf<TrashAsk?>(null) }
    // Files only deletion can remove (Android's trash does not take them), waiting for confirmation.
    var deleteAsk by remember { mutableStateOf<List<LocalFsEntry>?>(null) }
    // Move here, waiting for confirmation: the files and the folder they go to.
    var moveAsk by remember { mutableStateOf<Pair<List<String>, String>?>(null) }
    var pickingDriveFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<LocalFsEntry?>(null) }
    var whatsApp by remember { mutableStateOf<com.drivelift.app.feature.whatsappsender.model.WhatsAppSendPayload?>(null) }
    val scope = rememberCoroutineScope()
    // Android's trash dialog and its answer belong to PhoneTrashHost, outside the lock gate, so a
    // rotation or the app locking never loses the reservation; the list reloads once it answers.
    val trashAnswers by vm.trashAnswers.collectAsStateWithLifecycle()
    LaunchedEffect(trashAnswers) {
        if (trashAnswers > 0) {
            selected = emptyList()
            reload++
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val updated = explorer.hasAllFilesAccess()
        if (updated != hasAccess) {
            hasAccess = updated
            if (updated) reload++
        }
    }

    val breadcrumbs = remember(rootPath, currentPath) { buildBreadcrumbs(rootPath, currentPath) }
    val canStepUp = hasAccess && selectedCategory == LocalFileCategory.ALL && breadcrumbs.size > 1

    fun navigateUp() {
        if (canStepUp) {
            currentPath = breadcrumbs[breadcrumbs.size - 2].path
        } else {
            onBack()
        }
    }

    BackHandler(enabled = canStepUp && viewingPath == null) { navigateUp() }
    // Back clears a selection first.
    BackHandler(enabled = selected.isNotEmpty() && viewingPath == null) { selected = emptyList() }
    viewingPath?.let { path ->
        FullScreenOverlay {
            LocalFileViewer(vm = vm, path = path, onClose = { viewingPath = null })
        }
    }

    LaunchedEffect(hasAccess, selectedCategory, currentPath, reload) {
        if (!hasAccess) {
            entries = null
            error = null
            return@LaunchedEffect
        }
        entries = null
        error = null
        try {
            entries = if (selectedCategory == LocalFileCategory.ALL) {
                explorer.listDirectory(currentPath)
            } else {
                explorer.listCategory(selectedCategory)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describeError(e)
        }
    }

    val shown = remember(entries, query) {
        entries?.filter { matchesQuery(it.name, query) }
    }

    fun toggle(entry: LocalFsEntry) {
        selected = if (entry.path in selected) selected - entry.path else selected + entry.path
    }

    // The shared actions, for the files in [acting].
    fun startMoveToDrive(files: List<LocalFsEntry>) {
        acting = files
        showDestination = true
    }

    fun moveToDrive(dest: com.drivelift.app.transfer.Destination) {
        val files = acting
        showDestination = false
        pickingDriveFolder = false
        scope.launch {
            val found = files.mapNotNull { e -> LocalFileActions.mediaUriFor(context, e.path)?.let { e to it } }
            // A file already in a transfer (also when queued from the Phone screen) is not queued twice.
            val held = vm.filesHeldByTransfers(found.map { it.second })
            val rows = found.filter { it.second !in held }.map { (e, uri) -> LocalFileActions.transferRow(e, uri, dest) }
            vm.startFileTransfer(rows, unreachable = files.size - rows.size)
            selected = emptyList()
        }
    }

    fun launchTrash(uris: List<android.net.Uri>) {
        // Checked against transfers and reserved in one step, held until Android answers; the
        // files stay in Android's trash for 30 days.
        scope.launch { vm.requestBrowserTrash(uris) }
    }

    fun trash(files: List<LocalFsEntry>) {
        scope.launch {
            val found = files.mapNotNull { e -> LocalFileActions.mediaUriFor(context, e.path)?.let { e to it } }
            // A transfer still needs these, so they stay until it has checked them, as on the Phone screen.
            val held = vm.filesHeldByTransfers(found.map { it.second })
            val notHeld = found.filter { it.second !in held }
            val kept = found.filter { it.second in held }
            // Android's trash takes photos, videos and audio only; other files are deleted for good,
            // after a confirmation that says so.
            val others = notHeld.filter { !LocalFileActions.trashable(it.second) }
            val going = notHeld.filter { LocalFileActions.trashable(it.second) }
            if (others.isNotEmpty() && going.isNotEmpty()) {
                vm.messages.tryEmit("Photos, videos and audio go to Android's trash; other files are deleted for good. Pick each kind on its own.")
                return@launch
            }
            if (others.isNotEmpty()) {
                deleteAsk = others.map { it.first }
                return@launch
            }
            if (going.isEmpty()) {
                vm.messages.tryEmit(
                    if (kept.isEmpty()) "Android could not find these files to move them to the trash."
                    else "${kept.size} kept: a transfer still needs ${if (kept.size == 1) "it" else "them"}.",
                )
                return@launch
            }
            // With Media management, Android trashes without its own prompt, so DriveLift's own
            // confirmation names the files first (invariant 3), as on the Phone screen. Otherwise
            // Android's prompt is the confirmation.
            if (vm.textOnlyRemoval() || kept.isNotEmpty()) {
                trashAsk = TrashAsk(
                    uris = going.map { it.second },
                    names = going.map { (e, _) -> e.name to e.sizeBytes },
                    held = kept.map { (e, _) -> e.name to e.sizeBytes },
                )
            } else {
                launchTrash(going.map { it.second })
            }
        }
    }

    fun sendToVault(files: List<LocalFsEntry>) {
        scope.launch {
            val uris = files.mapNotNull { LocalFileActions.mediaUriFor(context, it.path) }
            if (uris.isNotEmpty()) com.drivelift.app.feature.vault.ui.VaultActivity.launchMoving(context, uris)
            selected = emptyList()
        }
    }

    fun sendToWhatsApp(files: List<LocalFsEntry>) {
        whatsApp = com.drivelift.app.feature.whatsappsender.model.WhatsAppSendPayload(
            title = if (files.size == 1) files.first().name else "${files.size} files",
            items = files.map(LocalFileActions::sendItem),
            isFolderSource = false,
        )
    }

    fun holdForMove(files: List<LocalFsEntry>) {
        heldForMove = files.map { it.path }
        selected = emptyList()
        vm.messages.tryEmit(
            "Open the folder to move ${if (files.size == 1) "it" else "them"} into, then tap Move here.",
        )
    }

    fun openEntry(entry: LocalFsEntry) {
        if (entry.isDirectory) {
            categoryName = LocalFileCategory.ALL.name
            currentPath = entry.path
            query = ""
        } else if (localInAppKind(entry.name, entry.mimeType.ifBlank { resolveLocalMimeType(entry.name) }) != null) {
            viewingPath = entry.path
        } else {
            LocalFileOpener.openEntry(context, entry)?.let { msg ->
                vm.messages.tryEmit(msg)
            }
        }
    }

    Column(Modifier.fillMaxSize().testTag("local-explorer-screen")) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
            title = {
                Column {
                    Text(
                        if (selectedCategory == LocalFileCategory.ALL) breadcrumbs.last().label else selectedCategory.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            !hasAccess -> "All-Files access needed"
                            selectedCategory == LocalFileCategory.ALL -> currentPath
                            else -> shown?.let { "${it.size} files" } ?: "Scanning storage"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            },
            navigationIcon = {
                IconButton(onClick = ::navigateUp) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = if (canStepUp) "Up one folder" else "Back to phone",
                    )
                }
            },
            actions = {
                if (hasAccess) {
                    IconButton(onClick = { gridView = !gridView }, modifier = Modifier.testTag("explorer-view-toggle")) {
                        Icon(
                            if (gridView) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                            contentDescription = if (gridView) "Show as list" else "Show as grid",
                        )
                    }
                    if (gridView) {
                        IconButton(onClick = vm::cycleGridDensity, modifier = Modifier.size(Tokens.TouchTarget)) {
                            Icon(
                                Icons.Outlined.PhotoSizeSelectLarge,
                                contentDescription = "Thumbnail size: ${gridDensity.label}",
                            )
                        }
                    }
                    IconButton(onClick = { reload++ }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Reload files")
                    }
                }
            },
        )

        if (!hasAccess) {
            AllFilesPermissionPrompt(
                onGrant = {
                    LocalFileOpener.openAllFilesPermissionSettings(context)?.let { vm.messages.tryEmit(it) }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(Tokens.Edge),
            )
            return@Column
        }

        // Quick category filter strip.
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("explorer-category-row"),
            contentPadding = PaddingValues(horizontal = Tokens.Edge, vertical = Tokens.Tiny),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            items(LocalFileCategory.entries, key = { it.name }) { category ->
                val isSelected = category == selectedCategory
                ExplorerCategoryChip(
                    label = category.label,
                    selected = isSelected,
                    onClick = {
                        categoryName = category.name
                        if (category == LocalFileCategory.ALL && currentPath.isBlank()) {
                            currentPath = rootPath
                        }
                    },
                    modifier = Modifier.testTag("explorer-cat-${category.name.lowercase()}"),
                )
            }
        }

        // Live name search bar.
        ExplorerSearchBar(
            query = query,
            onQueryChange = { query = it },
            modifier = Modifier.padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny),
        )

        // Clickable breadcrumbs for folder-tree browsing.
        if (selectedCategory == LocalFileCategory.ALL) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("explorer-breadcrumbs"),
                contentPadding = PaddingValues(horizontal = Tokens.Edge, vertical = Tokens.Tiny),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(breadcrumbs, key = { _, crumb -> crumb.path }) { index, crumb ->
                    val isLast = index == breadcrumbs.lastIndex
                    if (index > 0) {
                        Icon(
                            Icons.Outlined.ChevronRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(Tokens.IconSmall),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = Tokens.TouchTarget)
                            .clip(Tokens.PillShape)
                            .clickable(enabled = !isLast, role = Role.Button) { currentPath = crumb.path }
                            .padding(horizontal = Tokens.Small),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            crumb.label,
                            style = if (isLast) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                            color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val list = shown
            when {
                error != null -> Column(Modifier.padding(Tokens.Edge)) {
                    Text("Could not read this folder", style = MaterialTheme.typography.titleMedium)
                    Text(
                        error.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Tokens.Tiny, bottom = Tokens.Medium),
                    )
                    OutlinedButton(onClick = { reload++ }) { Text("Try again") }
                }
                list == null -> DriveLiftLoader(Modifier.align(Alignment.Center))
                list.isEmpty() && query.isNotBlank() && entries.orEmpty().isNotEmpty() -> NoSearchMatches(query)
                list.isEmpty() -> Text(
                    when (selectedCategory) {
                        LocalFileCategory.ALL -> "This folder is empty."
                        LocalFileCategory.DOCUMENTS -> "No documents found on this phone."
                        LocalFileCategory.DOWNLOADS -> "No files found in Downloads."
                        LocalFileCategory.APKS_ZIPS -> "No APK or ZIP files found on this phone."
                        LocalFileCategory.PHOTOS -> "No photos found on this phone."
                        LocalFileCategory.VIDEOS -> "No videos found on this phone."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Tokens.Edge),
                )
                gridView -> {
                    val gridState = rememberPersistentLazyGridState(
                        store = vm.scrollPositions,
                        key = "tab:phone:explorer:grid:${selectedCategory.name}:$currentPath",
                    )
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = gridDensity.driveMinCell),
                        state = gridState,
                        contentPadding = PaddingValues(horizontal = Tokens.Edge, vertical = Tokens.Small),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.DriveGridGap),
                        verticalArrangement = Arrangement.spacedBy(Tokens.DriveGridGap),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("explorer-grid")
                            .pinchGridDensity(
                                gridState = gridState,
                                density = gridDensity,
                                onDensityChange = vm::setGridDensity,
                            ),
                    ) {
                        gridItems(
                            list,
                            key = { it.path },
                            span = { entry ->
                                if (entry.isDirectory && maxLineSpan >= 4) GridItemSpan(2) else GridItemSpan(1)
                            },
                            contentType = { entry -> if (entry.isDirectory) 0 else 1 },
                        ) { entry ->
                            if (entry.isDirectory) {
                                LocalFolderGridTile(
                                    entry = entry,
                                    onClick = { openEntry(entry) },
                                    onShowDetails = { detailsFor = entry },
                                )
                            } else {
                                LocalFileGridCard(
                                    entry = entry,
                                    onClick = { if (selected.isNotEmpty()) toggle(entry) else openEntry(entry) },
                                    onShowDetails = { toggle(entry) },
                                    selected = entry.path in selected,
                                    longClickLabel = "Select",
                                )
                            }
                        }
                    }
                }
                else -> {
                    val listState = rememberPersistentLazyListState(
                        store = vm.scrollPositions,
                        key = "tab:phone:explorer:${selectedCategory.name}:$currentPath",
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("explorer-list"),
                        contentPadding = PaddingValues(bottom = Tokens.Edge),
                    ) {
                        items(list, key = { it.path }) { entry ->
                            LocalFileEntryRow(
                                entry = entry,
                                showParentPath = selectedCategory != LocalFileCategory.ALL,
                                onClick = { if (selected.isNotEmpty() && !entry.isDirectory) toggle(entry) else openEntry(entry) },
                                onShowDetails = { if (entry.isDirectory) detailsFor = entry else toggle(entry) },
                                selected = entry.path in selected,
                            )
                        }
                    }
                }
            }
        }
        val picked = shown.orEmpty().filter { it.path in selected && !it.isDirectory }
        if (picked.isNotEmpty()) {
            ExplorerActionBar(
                files = picked,
                onClear = { selected = emptyList() },
                onMoveToDrive = { startMoveToDrive(picked) },
                onDelete = { trash(picked) },
                onRename = { renaming = picked.first() },
                onMoveToFolder = { holdForMove(picked) },
                onWhatsApp = { sendToWhatsApp(picked) },
                onVault = { sendToVault(picked) },
                onDetails = if (picked.size == 1) ({ detailsFor = picked.first() }) else null,
            )
        } else if (heldForMove.isNotEmpty() && selectedCategory == LocalFileCategory.ALL) {
            // Move here: the same pattern as moving photos between Phone folders.
            val canMove = heldForMove.all { LocalFileActions.canMoveInto(it, currentPath) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .glassBar()
                    .padding(horizontal = Tokens.Edge, vertical = Tokens.Medium)
                    .testTag("explorer-move-here-bar"),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = { heldForMove = emptyList() },
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("explorer-move-cancel"),
                ) { Text("Cancel") }
                Button(
                    onClick = {
                        // Names, sizes, total and the folder are confirmed first (invariant 3), as on
                        // the Phone screen.
                        moveAsk = heldForMove to currentPath
                    },
                    enabled = canMove,
                    modifier = Modifier.weight(1f).heightIn(min = Tokens.TouchTarget).testTag("explorer-move-here"),
                ) { Text(if (canMove) "Move ${heldForMove.size} here" else "Open another folder") }
            }
        }
    }

    detailsFor?.let { entry ->
        LocalFileDetailsSheet(
            entry = entry,
            reader = vm.localDetails,
            onOpen = {
                detailsFor = null
                openEntry(entry)
            },
            onDismiss = { detailsFor = null },
            // The same shared actions as a selection, for this one file.
            actions = if (entry.isDirectory) null else {
                {
                    ExplorerActionBar(
                        files = listOf(entry),
                        onClear = { detailsFor = null },
                        onMoveToDrive = { detailsFor = null; startMoveToDrive(listOf(entry)) },
                        onDelete = { detailsFor = null; trash(listOf(entry)) },
                        onRename = { detailsFor = null; renaming = entry },
                        onMoveToFolder = { detailsFor = null; holdForMove(listOf(entry)) },
                        onWhatsApp = { detailsFor = null; sendToWhatsApp(listOf(entry)) },
                        onVault = { detailsFor = null; sendToVault(listOf(entry)) },
                    )
                }
            },
        )
    }

    deleteAsk?.let { files ->
        TrashConfirmDialog(
            files = files.map { it.name to it.sizeBytes },
            totalBytes = files.sumOf { it.sizeBytes },
            blocked = emptyList(),
            permanent = true,
            onConfirm = {
                deleteAsk = null
                scope.launch {
                    val done = LocalFileActions.deleteForGood(context, files.map { it.path })
                    vm.messages.tryEmit(
                        if (done.size == files.size) "Deleted ${done.size} ${if (done.size == 1) "file" else "files"}."
                        else "Deleted ${done.size} of ${files.size}. The rest could not be deleted.",
                    )
                    selected = emptyList()
                    reload++
                }
            },
            onCancel = { deleteAsk = null },
        )
    }
    val successTick = LocalSuccessTick.current
    moveAsk?.let { (paths, folder) ->
        MoveHereDialog(
            paths = paths,
            folder = folder,
            onConfirm = {
                moveAsk = null
                scope.launch {
                    // Transfers are read again just before each file moves, so a file queued
                    // while the earlier ones were moving stays where it is.
                    val result = LocalFileActions.moveInto(context, paths, folder) { path ->
                        LocalFileActions.mediaUriFor(context, path)?.let { vm.filesHeldByTransfers(listOf(it)).isEmpty() } ?: true
                    }
                    vm.messages.tryEmit(moveResultMessage(result))
                    if (result.moved.isNotEmpty()) successTick?.show(if (result.moved.size == 1) "Moved" else "Moved ${result.moved.size}")
                    heldForMove = emptyList()
                    reload++
                }
            },
            onDismiss = { moveAsk = null },
        )
    }
    trashAsk?.let { ask ->
        TrashConfirmDialog(
            files = ask.names,
            totalBytes = ask.names.sumOf { it.second },
            blocked = ask.held,
            onConfirm = {
                trashAsk = null
                launchTrash(ask.uris)
                selected = emptyList()
            },
            onCancel = { trashAsk = null },
        )
    }
    if (showDestination && acting.isNotEmpty()) {
        val bytes = acting.sumOf { it.sizeBytes }
        UnifiedMoveSheet(
            vm = vm,
            title = if (acting.size == 1) "Move 1 file" else "Move ${acting.size} files",
            subtitle = formatBytes(context, bytes),
            autoDriveOption = MoveDriveOption(
                id = "auto",
                label = "Auto-organize by phone folder",
                destination = com.drivelift.app.transfer.Destination.Auto,
                subtitle = "My Drive / ${com.drivelift.app.transfer.Destination.AUTO_ROOT}",
            ),
            showVaultOption = true,
            onDismiss = { showDestination = false },
            onBrowseDrive = {
                if (!acting.all { LocalFileActions.movesToDrive(it.mimeType) }) {
                    showDestination = false
                    vm.messages.tryEmit("Move to Drive takes photos and videos. Other files can be moved to another folder or to the vault.")
                } else {
                    showDestination = false
                    pickingDriveFolder = true
                }
            },
            onPick = { target ->
                showDestination = false
                when (target) {
                    is MoveDestinationTarget.DriveFolder -> {
                        if (!acting.all { LocalFileActions.movesToDrive(it.mimeType) }) {
                            vm.messages.tryEmit("Move to Drive takes photos and videos. Other files can be moved to another folder or to the vault.")
                        } else {
                            moveToDrive(target.destination)
                        }
                    }
                    is MoveDestinationTarget.PhoneFolder -> {
                        val folderDir = File(android.os.Environment.getExternalStorageDirectory(), target.path).absolutePath
                        val files = acting
                        scope.launch {
                            val result = LocalFileActions.moveInto(context, files.map { it.path }, folderDir) { path ->
                                LocalFileActions.mediaUriFor(context, path)?.let { vm.filesHeldByTransfers(listOf(it)).isEmpty() } ?: true
                            }
                            vm.messages.tryEmit(moveResultMessage(result))
                            if (result.moved.isNotEmpty()) {
                                successTick?.show(if (result.moved.size == 1) "Moved" else "Moved ${result.moved.size}")
                            }
                            selected = emptyList()
                            reload++
                        }
                    }
                    MoveDestinationTarget.Vault -> sendToVault(acting)
                }
            },
        )
    }
    if (pickingDriveFolder) {
        FullScreenOverlay {
            DriveBrowser(
                vm = vm,
                pickMode = true,
                onClose = { pickingDriveFolder = false },
                onPick = { dest, pin ->
                    if (pin && dest.folderId != null) {
                        vm.pin(com.drivelift.app.data.PresetEntity(dest.folderId, dest.label.substringAfterLast(" / "), dest.label))
                    }
                    moveToDrive(dest)
                },
            )
        }
    }
    renaming?.let { entry ->
        ExplorerRenameDialog(
            entry = entry,
            siblings = entries.orEmpty().filter { File(it.path).parent == File(entry.path).parent }.map { it.name }.toSet(),
            onDismiss = { renaming = null },
            onRename = { newName ->
                renaming = null
                scope.launch {
                    val uri = LocalFileActions.mediaUriFor(context, entry.path)
                    if (uri != null && vm.filesHeldByTransfers(listOf(uri)).isNotEmpty()) {
                        vm.messages.tryEmit("A transfer still needs this file, so it keeps its name for now.")
                        return@launch
                    }
                    LocalFileActions.rename(context, entry.path, newName)
                        .onSuccess { vm.messages.tryEmit("Renamed to ${newName.trim()}") }
                        .onFailure { vm.messages.tryEmit(it.message ?: "Couldn't rename this file.") }
                    selected = emptyList()
                    reload++
                }
            },
        )
    }
    whatsApp?.let { payload ->
        com.drivelift.app.feature.whatsappsender.ui.WhatsAppSenderSheet(
            payload = payload,
            onDismiss = { whatsApp = null },
            onSent = { message ->
                whatsApp = null
                selected = emptyList()
                vm.messages.tryEmit(message)
            },
        )
    }
}

@Composable
private fun AllFilesPermissionPrompt(
    onGrant: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        GlassSurface(
            level = GlassLevel.Hero,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = Tokens.ReadableWidth)
                .testTag("explorer-permission-card"),
        ) {
            Column(Modifier.padding(Tokens.Edge)) {
                Box(
                    modifier = Modifier
                        .size(Tokens.TouchTarget)
                        .clip(Tokens.concentricShape(Tokens.HeroRadius, Tokens.Edge))
                        .background(GlassPalette.Well)
                        .border(Tokens.Hairline, GlassPalette.WellEdge, Tokens.concentricShape(Tokens.HeroRadius, Tokens.Edge)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.FolderOpen,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(Tokens.Gutter))
                Text("All-Files Access Required", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Tokens.Small))
                Text(
                    "Allow DriveLift to read /storage/emulated/0 so you can browse Documents " +
                        "(PDF, Excel, PowerPoint, Word), Downloads, APKs, ZIPs, Photos, and Videos.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(Tokens.Gutter))
                Button(
                    onClick = onGrant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = Tokens.TouchTarget)
                        .testTag("explorer-grant-permission"),
                ) {
                    Text("Allow All-Files Access")
                }
            }
        }
    }
}

@Composable
internal fun ExplorerCategoryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else GlassPalette.WellEdge
    val bgColor = if (selected) MaterialTheme.colorScheme.primaryContainer else GlassPalette.Well
    val textColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = Tokens.TouchTarget)
            .semantics { this.selected = selected }
            .clip(Tokens.PillShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(vertical = Tokens.Tiny),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .clip(Tokens.PillShape)
                .background(bgColor, Tokens.PillShape)
                .border(Tokens.Hairline, borderColor, Tokens.PillShape)
                .padding(horizontal = Tokens.RowLoose, vertical = Tokens.Small),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ExplorerSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier
            .fillMaxWidth()
            .testTag("explorer-search"),
        singleLine = true,
        placeholder = { Text("Filter files by name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                }
            }
        } else null,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
        shape = MaterialTheme.shapes.extraLarge,
    )
}

@Composable
private fun LocalFileEntryRow(
    entry: LocalFsEntry,
    showParentPath: Boolean,
    onClick: () -> Unit,
    onShowDetails: () -> Unit,
    selected: Boolean = false,
) {
    val context = LocalContext.current
    val icon = localFileIcon(entry.fileType)
    val iconTint = localFileIconTint(entry.fileType)
    val typeLabel = localFileTypeLabel(entry.fileType, entry.name)
    val wellShape = Tokens.concentricShape(Tokens.PanelRadius, Tokens.Medium)

    GlassPanel(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny)
            .selectedEdge(selected),
        onClick = onClick,
        onClickLabel = if (entry.isDirectory) "Open folder ${entry.name}" else "Open ${entry.name}",
        onLongClick = onShowDetails,
        onLongClickLabel = if (entry.isDirectory) "Show details" else "Select",
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = Tokens.TouchTarget)
                .padding(horizontal = Tokens.Medium, vertical = Tokens.Row),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(Tokens.DriveFolderIconWell)
                    .clip(wellShape)
                    .background(GlassPalette.Well)
                    .border(Tokens.Hairline, GlassPalette.WellEdge, wellShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(Tokens.Icon))
            }
            Column(Modifier.weight(1f).padding(horizontal = Tokens.Medium)) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = buildString {
                    if (entry.isDirectory) {
                        append(explorerItemCount(entry.itemCount))
                    } else {
                        append(typeLabel)
                        append("  \u00B7  ")
                        append(formatBytes(context, entry.sizeBytes))
                    }
                    explorerDate(entry.lastModifiedMs)?.let { day ->
                        append("  \u00B7  ")
                        append(day)
                    }
                    if (!entry.isDirectory && showParentPath && entry.relativeParent.isNotBlank()) {
                        append("  \u00B7  ")
                        append(entry.relativeParent)
                    }
                }
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                if (entry.isDirectory) Icons.Outlined.ChevronRight else Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(Tokens.IconSmall),
            )
        }
    }
}

internal fun localFileIcon(type: LocalFileType): ImageVector = when (type) {
    LocalFileType.FOLDER -> Icons.Outlined.Folder
    LocalFileType.PDF -> Icons.Outlined.PictureAsPdf
    LocalFileType.SPREADSHEET -> Icons.Outlined.TableChart
    LocalFileType.PRESENTATION -> Icons.Outlined.Slideshow
    LocalFileType.DOCUMENT -> Icons.Outlined.Description
    LocalFileType.ARCHIVE -> Icons.Outlined.FolderZip
    LocalFileType.APK -> Icons.Outlined.Android
    LocalFileType.IMAGE -> Icons.Outlined.Image
    LocalFileType.VIDEO -> Icons.Outlined.Videocam
    LocalFileType.AUDIO -> Icons.Outlined.MusicNote
    LocalFileType.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

@Composable
internal fun localFileIconTint(type: LocalFileType): Color = when (type) {
    LocalFileType.FOLDER, LocalFileType.DOCUMENT, LocalFileType.IMAGE -> MaterialTheme.colorScheme.primary
    LocalFileType.SPREADSHEET, LocalFileType.APK, LocalFileType.AUDIO -> MaterialTheme.colorScheme.tertiary
    LocalFileType.PRESENTATION -> GlassPalette.HudAmber
    LocalFileType.PDF, LocalFileType.ARCHIVE, LocalFileType.VIDEO -> MaterialTheme.colorScheme.secondary
    LocalFileType.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** "Moved 3 files." and what was left, for the Move here button. */
internal fun moveResultMessage(result: LocalFileActions.MoveResult): String = buildString {
    val n = result.moved.size
    append(if (n == 1) "Moved 1 file." else "Moved $n files.")
    if (result.held.isNotEmpty()) {
        append(" ${result.held.size} kept: a transfer still needs ${if (result.held.size == 1) "it" else "them"}.")
    }
    if (result.skipped.isNotEmpty()) {
        append(" ${result.skipped.size} stayed where ${if (result.skipped.size == 1) "it was" else "they were"}")
        append(" (same folder, a file with that name is already there, or Android refused).")
    }
}

/**
 * The app's shared selection bar for browsed files (the Phone folders and the vault use the same
 * one): Clear, the trash, Rename when one file is picked, move to another folder, and Move to
 * Drive, with Send to WhatsApp and Move to Vault below.
 */
@Composable
private fun ExplorerActionBar(
    files: List<LocalFsEntry>,
    onClear: () -> Unit,
    onMoveToDrive: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onMoveToFolder: () -> Unit,
    onWhatsApp: () -> Unit,
    onVault: () -> Unit,
    /** Every detail of the one picked file (a long press used to open them); none when null. */
    onDetails: (() -> Unit)? = null,
) {
    SelectionActionBar(
        count = files.size,
        bytes = files.sumOf { it.sizeBytes },
        onClear = onClear,
        onMoveToDrive = onMoveToDrive,
        onDelete = onDelete,
        onRename = onRename,
        tools = {
            IconButton(onClick = onMoveToFolder, modifier = Modifier.size(Tokens.TouchTarget).testTag("explorer-move-to-folder")) {
                Icon(
                    Icons.AutoMirrored.Outlined.DriveFileMove,
                    contentDescription = "Move selected to another folder on this phone",
                )
            }
        },
        extras = {
            if (onDetails != null) {
                OutlinedButton(
                    onClick = onDetails,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Tokens.Small)
                        .defaultMinSize(minHeight = Tokens.TouchTarget)
                        .testTag("explorer-details-button"),
                ) { Text("Details") }
            }
            OutlinedButton(
                onClick = onWhatsApp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Tokens.Small)
                    .defaultMinSize(minHeight = Tokens.TouchTarget)
                    .testTag("explorer-send-whatsapp"),
            ) { Text("Send to WhatsApp") }
            OutlinedButton(
                onClick = onVault,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Tokens.Small)
                    .defaultMinSize(minHeight = Tokens.TouchTarget)
                    .testTag("explorer-move-to-vault"),
            ) { Text("Move to Vault") }
        },
    )
}

/** Rename one browsed file, with the problem shown before anything is changed. */
@Composable
private fun ExplorerRenameDialog(
    entry: LocalFsEntry,
    siblings: Set<String>,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var name by remember(entry.path) { mutableStateOf(entry.name) }
    val problem = LocalFileActions.renameProblem(name, entry.name, siblings - entry.name)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename") },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    isError = problem != null && name != entry.name,
                    modifier = Modifier.fillMaxWidth().testTag("explorer-rename-field"),
                )
                if (problem != null && name != entry.name) {
                    Text(
                        problem,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = Tokens.Tiny),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onRename(name) },
                enabled = problem == null,
                modifier = Modifier.testTag("explorer-rename-confirm"),
            ) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Files the browser asks to trash: what goes (names and sizes) and what a transfer keeps. */
private data class TrashAsk(
    val uris: List<android.net.Uri>,
    val names: List<Pair<String, Long>>,
    val held: List<Pair<String, Long>>,
)

/** Move here, confirmed: the files by name and size, the total and the folder they go to. */
@Composable
private fun MoveHereDialog(paths: List<String>, folder: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val files = remember(paths) { paths.map { java.io.File(it).let { f -> f.name to f.length() } } }
    val count = files.size
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("explorer-move-confirm"),
        title = { Text(if (count == 1) "Move 1 file to ${java.io.File(folder).name}?" else "Move $count files to ${java.io.File(folder).name}?") },
        text = {
            androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(
                    "Moving to $folder on this phone. Each file keeps its name and content; nothing is copied or deleted, " +
                        "and nothing in Google Drive is changed. ${formatBytes(context, files.sumOf { it.second })} in total.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                NamedSizes(files)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.testTag("explorer-move-confirm-go")) { Text("Move") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
