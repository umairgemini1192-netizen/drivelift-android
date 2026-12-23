package com.drivelift.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import com.drivelift.app.data.DriveRenamePlan
import com.drivelift.app.data.checkDriveRename
import com.drivelift.app.data.endingChangeNote
import com.drivelift.app.data.DriveTrashPlan
import com.drivelift.app.data.shownDriveEntries
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PhotoSizeSelectLarge
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.drive.AuthRequiredException
import com.drivelift.app.drive.DriveClient
import com.drivelift.app.drive.DriveFile
import com.drivelift.app.drive.DriveFileVisualKind
import com.drivelift.app.drive.DrivePreviewKind
import com.drivelift.app.drive.classifyDriveFile
import com.drivelift.app.drive.classifyDriveVisualKind
import com.drivelift.app.drive.driveMemoryCacheKey
import com.drivelift.app.drive.drivePreviewTypeLabel
import com.drivelift.app.transfer.Destination
import com.drivelift.app.transfer.describeError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class Crumb(val id: String, val name: String)

/** Keeps the selected Drive file ids across rotation and process recreation. */
private val StringSetSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

/** Keeps the folder path across rotation and process recreation. */
private val CrumbStackSaver = listSaver<List<Crumb>, String>(
    save = { stack -> stack.flatMap { listOf(it.id, it.name) } },
    restore = { flat -> flat.chunked(2).map { Crumb(it[0], it[1]) } },
)

/**
 * Keeps the file open in the viewer across rotation, so a playing video or zoomed photo is not
 * closed by turning the phone. The thumbnail link is left out; it is fetched again when needed.
 */
internal val OpenDriveFileSaver = listSaver<DriveFile?, Any?>(
    save = { f ->
        if (f == null) emptyList()
        else listOf(f.id, f.name, f.mimeType, f.size, f.md5, f.trashed, f.durationMillis, f.modifiedTime, f.parentId)
    },
    restore = { v ->
        if (v.isEmpty()) null
        else DriveFile(
            id = v[0] as String,
            name = v[1] as String,
            mimeType = v[2] as String,
            size = v[3] as Long,
            md5 = v[4] as String?,
            trashed = v[5] as Boolean,
            durationMillis = v[6] as Long,
            modifiedTime = v[7] as String?,
            parentId = v.getOrNull(8) as? String,
        )
    },
)

private sealed interface ThumbState {
    data object Loading : ThumbState
    data class Ready(val bitmap: ImageBitmap) : ThumbState
    data object Unavailable : ThumbState
    data object Error : ThumbState
}

private const val THUMB_FETCH_EDGE_PX = 512

/**
 * Browses Google Drive. As a tab it displays a media gallery grid (with list toggle) and opens
 * supported files inside DriveLift. In pick mode it shows folders only and ends with "Move here".
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DriveBrowser(
    vm: AppViewModel,
    pickMode: Boolean,
    onClose: (() -> Unit)? = null,
    onPick: ((dest: Destination, pin: Boolean) -> Unit)? = null,
    onViewingFileChange: ((Boolean) -> Unit)? = null,
    /** Opens the Favorites view; the way in is shown at the top of My Drive once something is starred. */
    onOpenFavorites: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val safeDrawing = WindowInsets.safeDrawing
    val topInsetPx = safeDrawing.getTop(density)
    val bottomInsetPx = safeDrawing.getBottom(density)
    val conn by vm.driveConn.collectAsStateWithLifecycle()
    val account by vm.account.collectAsStateWithLifecycle()
    val gridDensity by vm.gridDensity.collectAsStateWithLifecycle()
    val favoriteCounts by vm.favoriteCounts.collectAsStateWithLifecycle()
    val favoriteIds by vm.favoriteIds.collectAsStateWithLifecycle()
    val favoriteAccount by vm.connectedAccountHash.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    var stack by rememberSaveable(stateSaver = CrumbStackSaver) {
        mutableStateOf(listOf(Crumb(DriveClient.ROOT, "My Drive")))
    }
    var entries by remember { mutableStateOf<List<DriveFile>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var showNewFolder by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf(false) }
    var gridView by rememberSaveable { mutableStateOf(true) }
    var viewerFile by rememberSaveable(stateSaver = OpenDriveFileSaver) { mutableStateOf<DriveFile?>(null) }
    var thumbAuthExpired by remember { mutableStateOf(false) }
    // Files selected for a file-manager action (issue #36). Folders are not selectable.
    var selectedIds by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet<String>()) }
    // A file to tick and scroll to once its folder has loaded (Storage intelligence).
    var highlightId by rememberSaveable { mutableStateOf<String?>(null) }
    var trashPlan by remember { mutableStateOf<DriveTrashPlan?>(null) }
    // The confirmed batch runs in the view model, so a rotation does not cancel it halfway.
    val trashRun by vm.driveTrashRun.collectAsStateWithLifecycle()
    val trashing = trashRun?.working == true
    // Moving selected files to another Drive folder through the shared UnifiedMoveSheet.
    var showMoveSheet by remember { mutableStateOf(false) }
    var pickingMoveFolder by remember { mutableStateOf(false) }
    var movingFiles by remember { mutableStateOf<List<DriveFile>>(emptyList()) }
    val moveRun by vm.driveMoveRun.collectAsStateWithLifecycle()
    val moving = moveRun?.working == true
    // Copy-only "Save to Phone" through the shared UnifiedMoveSheet + Transfers queue.
    var savingToPhoneFiles by remember { mutableStateOf<List<DriveFile>>(emptyList()) }
    var pendingMobileSave by remember { mutableStateOf<Triple<List<DriveFile>, String, String>?>(null) }
    // Renaming one selected file (issue #42). [renameTaken] is a name Drive reported as taken.
    var renamePlan by remember { mutableStateOf<DriveRenamePlan?>(null) }
    var renameTaken by remember { mutableStateOf<String?>(null) }
    val renameRun by vm.driveRenameRun.collectAsStateWithLifecycle()
    val renaming = renameRun?.working == true
    val selecting = selectedIds.isNotEmpty() && !pickMode
    // The tab bar steps aside while a file is open or files are selected, as in Phone folders,
    // so the selection bar has the bottom of the screen to itself.
    LaunchedEffect(viewerFile != null || selecting) {
        onViewingFileChange?.invoke(viewerFile != null || selecting)
    }
    val thumbCache = remember { LruCache<String, ImageBitmap>(120) }
    val accountKey = account?.email.orEmpty()
    val lastLoggedMetrics = remember { arrayOf<PickerWindowMetrics?>(null) }
    val here = stack.last()
    // Which way the folder shown now arrived: deeper, or back up to a parent.
    var lastDepth by remember { mutableIntStateOf(stack.size) }
    val navStep = if (stack.size >= lastDepth) NavStep.DEEPER else NavStep.UP
    SideEffect { lastDepth = stack.size }
    val path = stack.joinToString(" / ") { it.name }
    // Search within this folder and the Drive sort choice (issue #36). The picker lists folders
    // only and keeps Drive's order.
    val driveSort by vm.driveSort.collectAsStateWithLifecycle()
    var query by rememberSaveable(here.id) { mutableStateOf("") }
    val shown = remember(entries, query, driveSort, pickMode) {
        entries?.let { if (pickMode) it else shownDriveEntries(it, query, driveSort) }
    }

    LaunchedEffect(accountKey) {
        thumbCache.evictAll()
        thumbAuthExpired = false
        showMoveSheet = false
        pickingMoveFolder = false
        movingFiles = emptyList()
    }


    DisposableEffect(Unit) {
        onDispose { onViewingFileChange?.invoke(false) }
    }

    fun recordPickerBounds(update: PickerWindowMetrics.() -> PickerWindowMetrics) {
        if (!pickMode) return
        val next = vm.pickerMetrics.value.update().copy(
            windowWidthPx = view.width,
            windowHeightPx = view.height,
            topInsetPx = topInsetPx,
            bottomInsetPx = bottomInsetPx,
        )
        vm.pickerMetrics.value = next
        if (next.moveHereHeightPx > 0 && next != lastLoggedMetrics[0]) {
            lastLoggedMetrics[0] = next
            runCatching {
                Log.d(
                    "DriveLiftPicker",
                    "window=${next.windowWidthPx}x${next.windowHeightPx} " +
                        "insets=(${next.topInsetPx},${next.bottomInsetPx}) " +
                        "rootBottom=${next.rootBottomPx} " +
                        "footer=(${next.footerTopPx}..${next.footerBottomPx}) " +
                        "button=(${next.moveHereTopPx}..${next.moveHereBottomPx},h=${next.moveHereHeightPx})",
                )
            }
        }
    }

    LaunchedEffect(here.id, reload, conn) {
        if (conn != DriveConn.CONNECTED) return@LaunchedEffect
        entries = null
        error = null
        thumbAuthExpired = false
        try {
            entries = vm.driveFolders.listChildren(here.id, foldersOnly = pickMode)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = describeError(e)
        }
    }

    // A favorite folder opened from Favorites: show it under My Drive. Only the browsing tab
    // follows it; the folder pickers keep their own place.
    val folderRequest by vm.driveFolderRequest.collectAsStateWithLifecycle()
    LaunchedEffect(folderRequest) {
        val request = folderRequest ?: return@LaunchedEffect
        if (pickMode) return@LaunchedEffect
        selectedIds = emptySet()
        viewerFile = null
        stack = listOf(Crumb(DriveClient.ROOT, "My Drive"), Crumb(request.id, request.name))
        // From Storage intelligence (owner report, 23 December 2026 PKT): the exact file opens,
        // or is shown ticked in its folder, rather than leaving him to look for it.
        highlightId = request.highlightId
        request.openFile?.let { viewerFile = it }
        vm.driveFolderRequest.value = null
    }

    LaunchedEffect(highlightId, entries) {
        val target = highlightId ?: return@LaunchedEffect
        if (entries?.any { it.id == target } == true) selectedIds = setOf(target)
    }

    /** The star for a folder row, or null where folders are not starred (the folder pickers). */
    fun folderStar(file: DriveFile): Boolean? =
        if (pickMode || favoriteAccount == null) null else vm.isDriveFavorite(favoriteIds, favoriteAccount, file.id)

    fun openFolder(file: DriveFile) {
        highlightId = null
        selectedIds = emptySet()
        stack = stack + Crumb(file.id, file.name)
    }
    fun tapFile(file: DriveFile) {
        if (selecting) {
            selectedIds = if (file.id in selectedIds) selectedIds - file.id else selectedIds + file.id
        } else {
            viewerFile = file
        }
    }
    fun askTrash(files: List<DriveFile>) {
        scope.launch { trashPlan = vm.planDriveTrash(files) }
    }
    fun confirmTrash(plan: DriveTrashPlan) = vm.startDriveTrash(plan)
    // Applies a finished move to whichever folder is shown now, which may not be the one the move
    // started in (the screen can be recreated and navigated while the batch runs): moved files
    // leave the source folder's listing, and the destination's listing is read again.
    fun startDriveMoveTo(destFolderId: String, destLabel: String) {
        showMoveSheet = false
        pickingMoveFolder = false
        val files = movingFiles
        movingFiles = emptyList()
        if (files.isEmpty()) return
        scope.launch {
            val plan = vm.planDriveMove(files, here.id, destFolderId, destLabel)
            if (plan.eligible.isNotEmpty()) {
                selectedIds = emptySet()
                vm.startDriveMove(plan)
            } else {
                val msg = when {
                    plan.sameFolder -> "Already in ${plan.toName}."
                    plan.heldByTransfer.isNotEmpty() ->
                        "Left in place because a transfer still depends on them. Finish them in Transfers first."
                    else -> "Nothing was moved."
                }
                vm.messages.emit(msg)
            }
        }
    }
    LaunchedEffect(moveRun?.outcome) {
        val outcome = moveRun?.outcome ?: return@LaunchedEffect
        val gone = outcome.moved.map { it.id }.toSet()
        selectedIds = selectedIds - gone
        when (here.id) {
            outcome.fromFolderId -> entries = entries?.filterNot { it.id in gone }
            outcome.toFolderId -> if (gone.isNotEmpty()) reload++
        }
        vm.driveMoveApplied()
    }
    fun askRename(file: DriveFile) {
        val siblings = entries.orEmpty().filter { it.id != file.id }.map { it.name }
        renameTaken = null
        scope.launch { renamePlan = vm.planDriveRename(file, here.id, siblings) }
    }
    // Applies a finished rename: a taken name keeps the dialog open; otherwise the listing shows
    // the new name if the file's folder is the one shown now.
    LaunchedEffect(renameRun?.outcome) {
        val outcome = renameRun?.outcome ?: return@LaunchedEffect
        if (outcome.nameTaken) {
            // With the dialog open, the reason shows under the field. If the screen was recreated
            // while Drive was asked, the dialog is gone, so the reason is reported as a message.
            if (renamePlan?.file?.id == outcome.file.id) renameTaken = outcome.newName
            else vm.messages.emit(outcome.message())
        } else {
            renamePlan = null
            outcome.renamed?.let { renamed ->
                if (here.id == outcome.folderId) entries = entries?.map { if (it.id == renamed.id) renamed else it }
                selectedIds = selectedIds - renamed.id
            }
        }
        vm.driveRenameApplied()
    }
    // Applies a finished batch, including one that finished while the screen was recreated.
    LaunchedEffect(trashRun?.outcome) {
        val outcome = trashRun?.outcome ?: return@LaunchedEffect
        trashPlan = null
        val gone = outcome.trashed.map { it.id }.toSet()
        outcome.trashed.forEach { thumbCache.remove(driveMemoryCacheKey(accountKey, it)) }
        selectedIds = selectedIds - gone
        entries = entries?.filterNot { it.id in gone }
        if (viewerFile?.id in gone) viewerFile = null
        vm.driveTrashApplied()
    }

    BackHandler(enabled = selecting && viewerFile == null) { selectedIds = emptySet() }
    // Up one folder, or closing the picker at the top; the predictive back gesture previews it.
    val upBack = rememberUpBack(enabled = !selecting && viewerFile == null && (stack.size > 1 || onClose != null)) {
        if (stack.size > 1) stack = stack.dropLast(1) else onClose?.invoke()
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().backPreview(upBack).then(
                if (pickMode) Modifier.onGloballyPositioned { coords ->
                    recordPickerBounds { copy(rootBottomPx = coords.boundsInWindow().bottom.roundToInt()) }
                } else Modifier
            ),
        ) {
            TopAppBar(
                // Consumed when hosted inside AppRoot's Scaffold; still clears the status bar if
                // DriveBrowser is hosted directly without a Scaffold.
                windowInsets = TopAppBarDefaults.windowInsets,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                title = {
                    if (selecting) {
                        Text("${selectedIds.size} selected", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else Column {
                        Text(here.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (stack.size > 1) path else account?.email ?: "Google Drive",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    when {
                        selecting -> IconButton(onClick = { selectedIds = emptySet() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                        }
                        stack.size > 1 -> IconButton(onClick = { stack = stack.dropLast(1) }) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Up one folder")
                        }
                        onClose != null -> IconButton(onClick = onClose) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close")
                        }
                    }
                },
                actions = {
                    if (selecting) {
                        // Acts on the files shown only: a file selected earlier and hidden by the
                        // search stays selected (Clear is the explicit whole-selection reset).
                        val files = shown.orEmpty().filterNot { it.isFolder }
                        val all = files.isNotEmpty() && files.all { it.id in selectedIds }
                        TextButton(onClick = {
                            val ids = files.map { it.id }
                            selectedIds = if (all) selectedIds - ids.toSet() else selectedIds + ids
                        }) {
                            Text(if (all) "Select none" else "Select all")
                        }
                    } else if (conn == DriveConn.CONNECTED) {
                        if (!pickMode) {
                            IconButton(onClick = { gridView = !gridView }) {
                                Icon(
                                    if (gridView) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                                    contentDescription = if (gridView) "Show as list" else "Show as grid",
                                )
                            }
                            if (gridView) {
                                IconButton(
                                    onClick = vm::cycleGridDensity,
                                    modifier = Modifier.size(Tokens.TouchTarget),
                                ) {
                                    Icon(
                                        Icons.Outlined.PhotoSizeSelectLarge,
                                        contentDescription = "Thumbnail size: ${gridDensity.label}",
                                    )
                                }
                            }
                        }
                        IconButton(onClick = { showNewFolder = true }) {
                            Icon(Icons.Outlined.CreateNewFolder, contentDescription = "New folder here")
                        }
                        IconButton(onClick = {
                            thumbCache.evictAll()
                            reload++
                        }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Reload")
                        }
                    }
                },
            )

            if (!pickMode && conn == DriveConn.CONNECTED) {
                FolderFindBar(query = query, onQueryChange = { query = it }, sort = driveSort, onSortChange = vm::setDriveSort)
            }

            if (!pickMode && thumbAuthExpired && conn == DriveConn.CONNECTED) {
                val stacked = density.fontScale >= Tokens.STACK_AT_FONT_SCALE ||
                    LocalConfiguration.current.screenWidthDp < Tokens.COMPACT_WIDTH_DP
                GlassPanel(Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny)) {
                    if (stacked) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Small),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                        ) {
                            Text(
                                "Google Drive authorization expired for thumbnails.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Button(
                                onClick = { vm.connectDrive(interactive = true) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Reconnect")
                            }
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = Tokens.Small),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Google Drive authorization expired for thumbnails.",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f).padding(end = Tokens.Small),
                            )
                            Button(onClick = { vm.connectDrive(interactive = true) }) {
                                Text("Reconnect")
                            }
                        }
                    }
                }
            }

            // Shown also while Drive is not connected: the Phone tab is behind the photo access
            // gate, so this may be the only way to see why favorites cannot open and remove them.
            if (!pickMode && !selecting && stack.size == 1 && favoriteCounts.any && onOpenFavorites != null) {
                FavoritesEntryRow(
                    counts = favoriteCounts,
                    onClick = onOpenFavorites,
                    modifier = Modifier.padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny),
                )
            }

            Box(Modifier.weight(1f).fillMaxWidth().arriveOnChange(here.id, navStep)) {
                val list = shown
                when {
                    conn != DriveConn.CONNECTED -> DriveStatusRow(
                        conn = conn,
                        label = null,
                        onConnect = { vm.connectDrive(interactive = true) },
                        modifier = Modifier.padding(Tokens.Edge),
                    )
                    error != null -> Column(Modifier.padding(Tokens.Edge)) {
                        Text("Could not load this folder", style = MaterialTheme.typography.titleMedium)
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
                        if (pickMode) "No folders inside. You can move files right here, or create a folder."
                        else "This folder is empty.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(Tokens.Edge),
                    )
                    !pickMode && gridView -> {
                        val gridState = rememberPersistentLazyGridState(
                            store = vm.scrollPositions,
                            key = "tab:drive:browse:grid:${here.id}",
                        )
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = gridDensity.driveMinCell),
                            state = gridState,
                            contentPadding = PaddingValues(horizontal = Tokens.Edge, vertical = Tokens.Small),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.DriveGridGap),
                            verticalArrangement = Arrangement.spacedBy(Tokens.DriveGridGap),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("drive-media-grid")
                                .pinchGridDensity(
                                    gridState = gridState,
                                    density = gridDensity,
                                    onDensityChange = vm::setGridDensity,
                                ),
                        ) {
                            items(
                                list,
                                key = { it.id },
                                span = { file ->
                                    if (file.isFolder && maxLineSpan >= 4) GridItemSpan(2) else GridItemSpan(1)
                                },
                                contentType = { file -> if (file.isFolder) 0 else 1 },
                            ) { file ->
                                if (file.isFolder) {
                                    DriveFolderGridTile(
                                        file = file,
                                        onClick = { openFolder(file) },
                                        favorite = folderStar(file),
                                        onToggleFavorite = { vm.toggleDriveFavorite(file, path) },
                                    )
                                } else {
                                    val thumb = rememberDriveThumb(
                                        vm = vm,
                                        file = file,
                                        accountKey = accountKey,
                                        reload = reload,
                                        cache = thumbCache,
                                        onAuthExpired = { thumbAuthExpired = true },
                                    )
                                    DriveMediaGridCard(
                                        file = file,
                                        thumb = thumb,
                                        sizeLabel = formatBytes(context, file.size),
                                        selected = if (selecting) file.id in selectedIds else null,
                                        onClick = { tapFile(file) },
                                        onLongClick = { selectedIds = selectedIds + file.id },
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        val listState = rememberPersistentLazyListState(
                            store = vm.scrollPositions,
                            key = "tab:drive:${if (pickMode) "pick" else "browse"}:list:${here.id}",
                        )
                        LaunchedEffect(highlightId, list) {
                            val target = highlightId ?: return@LaunchedEffect
                            val index = list.indexOfFirst { it.id == target }
                            if (index >= 0) {
                                selectedIds = setOf(target)
                                listState.scrollToItem(index)
                                highlightId = null
                            }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().testTag("drive-media-list"),
                        ) {
                        items(list, key = { it.id }) { file ->
                            val thumb = if (!file.isFolder && !pickMode) {
                                rememberDriveThumb(
                                    vm = vm,
                                    file = file,
                                    accountKey = accountKey,
                                    reload = reload,
                                    cache = thumbCache,
                                    onAuthExpired = { thumbAuthExpired = true },
                                )
                            } else {
                                null
                            }
                            DriveRow(
                                file = file,
                                sizeLabel = if (file.isFolder) null else {
                                    "${drivePreviewTypeLabel(file)}  ·  ${formatBytes(context, file.size)}"
                                },
                                thumb = thumb,
                                padded = true,
                                onClick = when {
                                    file.isFolder -> { { openFolder(file) } }
                                    // The picker chooses folders only; a file there is not a target.
                                    pickMode -> null
                                    else -> { { tapFile(file) } }
                                },
                                selected = if (selecting && !file.isFolder) file.id in selectedIds else null,
                                onLongClick = if (file.isFolder || pickMode) null else { { selectedIds = selectedIds + file.id } },
                                favorite = if (file.isFolder) folderStar(file) else null,
                                onToggleFavorite = { vm.toggleDriveFavorite(file, path) },
                            )
                        }
                        }
                    }
                }
            }

            // The last selection stays drawn while the bar sinks away.
            var barIds by remember { mutableStateOf(selectedIds) }
            if (selecting) barIds = selectedIds
            RisingBar(visible = selecting) {
                val chosen = entries.orEmpty().filter { it.id in barIds }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .glassBar()
                        .padding(horizontal = Tokens.Edge, vertical = Tokens.Medium),
                ) {
                    // Rename sits beside the count when exactly one file is selected, as in Phone folders.
                    SummaryWithRename(
                        showRename = chosen.size == 1,
                        onRename = { askRename(chosen.first()) },
                        enabled = !renaming,
                    ) {
                        Text("${chosen.size} items", style = MaterialTheme.typography.titleMedium)
                        Text(
                            formatBytes(context, chosen.sumOf { it.size }),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FlowRow(
                        Modifier.fillMaxWidth().padding(top = Tokens.Small),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                    ) {
                        OutlinedButton(onClick = { selectedIds = emptySet() }) { Text("Clear") }
                        OutlinedButton(
                            onClick = {
                                val files = chosen.filter { !it.isFolder }
                                if (files.isNotEmpty()) {
                                    savingToPhoneFiles = files
                                }
                            },
                            enabled = chosen.any { !it.isFolder },
                            modifier = Modifier.testTag("drive-save-to-phone"),
                        ) { Text("Save to Phone") }
                        OutlinedButton(
                            onClick = {
                                val files = chosen.filter { !it.isFolder }
                                if (files.isNotEmpty()) {
                                    movingFiles = files
                                    showMoveSheet = true
                                }
                            },
                            // Folders can't be moved yet; with only folders selected there is nothing to move.
                            enabled = !moving && chosen.any { !it.isFolder },
                        ) { Text("Move") }
                        IconButton(onClick = { askTrash(chosen) }, modifier = Modifier.size(Tokens.TouchTarget)) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = "Move selected to Google Drive's trash",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            if (pickMode && onPick != null && conn == DriveConn.CONNECTED) {
                Box(
                    Modifier.fillMaxWidth().glassBar().onGloballyPositioned { coords ->
                        val bounds = coords.boundsInWindow()
                        recordPickerBounds {
                            copy(
                                footerTopPx = bounds.top.roundToInt(),
                                footerBottomPx = bounds.bottom.roundToInt(),
                            )
                        }
                    },
                ) {
                    // Keep the footer controls above system navigation even if DriveBrowser is hosted
                    // outside AppRoot's Scaffold; inside AppRoot, Scaffold already consumes it.
                    Column(
                        Modifier.fillMaxWidth().navigationBarsPadding()
                            .padding(horizontal = Tokens.Edge, vertical = Tokens.Medium),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { pin = !pin },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = pin, onCheckedChange = null)
                            Text(
                                "Keep this folder as a preset",
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = Tokens.Medium, top = Tokens.Small, bottom = Tokens.Small),
                            )
                        }
                        Button(
                            onClick = { onPick(Destination(here.id, path), pin) },
                            modifier = Modifier.fillMaxWidth().padding(top = Tokens.Tiny).onGloballyPositioned { coords ->
                                val bounds = coords.boundsInWindow()
                                recordPickerBounds {
                                    copy(
                                        moveHereTopPx = bounds.top.roundToInt(),
                                        moveHereBottomPx = bounds.bottom.roundToInt(),
                                        moveHereHeightPx = bounds.height.roundToInt(),
                                    )
                                }
                            },
                        ) {
                            Text("Move here: ${here.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        val openFile = viewerFile
        if (openFile != null && !pickMode) {
            FullScreenOverlay {
                DriveFileViewer(
                    vm = vm,
                    file = openFile,
                    cachedThumb = thumbCache.get(driveMemoryCacheKey(accountKey, openFile)),
                    onClose = { viewerFile = null },
                    onOpenExternally = {
                        val active = viewerFile ?: openFile
                        openInDrive(context, active.id)?.let { scope.launch { vm.messages.emit(it) } }
                    },
                    onDelete = { askTrash(listOf(viewerFile ?: openFile)) },
                    location = path,
                    sourceFolder = Destination(folderId = here.id, label = path),
                    folderFiles = shown.orEmpty(),
                    thumbProvider = { target -> thumbCache.get(driveMemoryCacheKey(accountKey, target)) },
                    onFileChanged = { active -> viewerFile = active },
                    onDeleteFile = { target -> askTrash(listOf(target)) },
                    onOpenFileExternally = { target ->
                        openInDrive(context, target.id)?.let { scope.launch { vm.messages.emit(it) } }
                    },
                )
            }
        }
        renamePlan?.let { plan ->
            if (!plan.allowed) {
                RenameBlockedDialog(
                    name = plan.file.name,
                    reason = "A transfer still depends on this copy in Google Drive. Finish it in Transfers first.",
                    onDismiss = { renamePlan = null },
                )
            } else {
                RenameDialog(
                    original = plan.file.name,
                    explanation = "Only the name changes. The file keeps its folder, content and sharing in Google Drive, " +
                        "and nothing on this phone is changed.",
                    validate = { typed ->
                        val check = checkDriveRename(plan, typed)
                        if (check.error == null && check.name == renameTaken) {
                            check.copy(error = "A file named ${check.name} is already in this folder. Choose another name.")
                        } else check
                    },
                    note = { check -> if (check.error == null) endingChangeNote(plan.file.name, check.name) else null },
                    working = renaming,
                    onConfirm = { name -> vm.startDriveRename(plan, name) },
                    onDismiss = {
                        if (!renaming) {
                            vm.cancelRename()
                            renamePlan = null
                        }
                    },
                )
            }
        }
        if (savingToPhoneFiles.isNotEmpty() && !pickMode) {
            val toSave = savingToPhoneFiles
            UnifiedMoveSheet(
                vm = vm,
                title = if (toSave.size == 1) "Save 1 file to Phone" else "Save ${toSave.size} files to Phone",
                subtitle = formatBytes(context, toSave.sumOf { it.size }),
                warningText = "Copies to your phone. The Drive file stays untouched.",
                showPhoneFolders = true,
                showDriveOptions = false,
                showVaultOption = false,
                includeSaveDestinations = true,
                confirmLabel = "Save",
                onDismiss = { savingToPhoneFiles = emptyList() },
                onBrowseDrive = {},
                onPick = { target ->
                    if (target is MoveDestinationTarget.PhoneFolder) {
                        savingToPhoneFiles = emptyList()
                        val totalBytes = toSave.fold(0L) { acc, f ->
                            if (f.size <= 0L) acc else if (Long.MAX_VALUE - acc < f.size) Long.MAX_VALUE else acc + f.size
                        }
                        if (!com.drivelift.app.transfer.DriveSaveToPhone.hasEnoughFreeSpace(
                                com.drivelift.app.transfer.DriveSaveToPhone.availablePhoneBytes(),
                                totalBytes,
                            )
                        ) {
                            vm.messages.tryEmit("Not enough free space on phone to save these files.")
                        } else if (com.drivelift.app.transfer.DriveSaveToPhone.needsMobileDataConfirm(
                                toSave,
                                isOnMobileData(context),
                            )
                        ) {
                            pendingMobileSave = Triple(toSave, target.path, target.name)
                        } else {
                            vm.saveDriveFilesToPhone(toSave, target.path, target.name)
                            selectedIds = emptySet()
                        }
                    }
                },
            )
        }
        pendingMobileSave?.let { (files, relPath, label) ->
            MobileDataSaveConfirmDialog(
                fileCount = files.size,
                totalBytes = files.sumOf { it.size.coerceAtLeast(0L) },
                onConfirm = {
                    pendingMobileSave = null
                    vm.saveDriveFilesToPhone(files, relPath, label)
                    selectedIds = emptySet()
                },
                onCancel = { pendingMobileSave = null },
            )
        }
        if (showMoveSheet && !pickingMoveFolder && movingFiles.isNotEmpty() && !pickMode) {
            val driveTargets = remember(entries, here.id, path) {
                buildList {
                    if (here.id != DriveClient.ROOT) {
                        add(MoveDriveOption("root", "My Drive", Destination(DriveClient.ROOT, "My Drive"), subtitle = "My Drive"))
                    }
                    entries.orEmpty().filter { it.isFolder }.forEach { f ->
                        val label = "$path / ${f.name}"
                        add(MoveDriveOption(f.id, f.name, Destination(f.id, label), subtitle = label))
                    }
                }
            }
            UnifiedMoveSheet(
                vm = vm,
                title = if (movingFiles.size == 1) "Move 1 file" else "Move ${movingFiles.size} files",
                subtitle = formatBytes(context, movingFiles.sumOf { it.size }),
                extraDriveOptions = driveTargets,
                excludeDriveFolderIds = setOf(here.id),
                showPhoneFolders = false,
                showVaultOption = false,
                onDismiss = { showMoveSheet = false },
                onBrowseDrive = {
                    showMoveSheet = false
                    pickingMoveFolder = true
                },
                onPick = { target ->
                    if (target is MoveDestinationTarget.DriveFolder) {
                        startDriveMoveTo(target.destination.folderId ?: DriveClient.ROOT, target.destination.label)
                    }
                },
            )
        }
        if (pickingMoveFolder && movingFiles.isNotEmpty() && !pickMode) {
            FullScreenOverlay {
                DriveBrowser(
                    vm = vm,
                    pickMode = true,
                    onClose = {
                        pickingMoveFolder = false
                        showMoveSheet = true
                    },
                    onPick = { dest, pin ->
                        if (pin && dest.folderId != null) {
                            vm.pin(com.drivelift.app.data.PresetEntity(dest.folderId, dest.label.substringAfterLast(" / "), dest.label))
                        }
                        startDriveMoveTo(dest.folderId ?: DriveClient.ROOT, dest.label)
                    },
                )
            }
        }
        trashPlan?.let { plan ->
            DriveTrashDialog(
                plan = plan,
                working = trashing,
                onConfirm = { confirmTrash(plan) },
                onDismiss = { if (!trashing) trashPlan = null },
            )
        }
    }

    if (showNewFolder) {
        var name by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!busy) showNewFolder = false },
            title = { Text("New folder in ${here.name}") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    enabled = !busy,
                    isError = failure != null,
                    supportingText = failure?.let { msg -> { Text(msg) } },
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && !busy,
                    onClick = {
                        busy = true
                        failure = null
                        scope.launch {
                            try {
                                val created = vm.driveFolders.createFolder(name.trim(), here.id)
                                showNewFolder = false
                                stack = stack + Crumb(created.id, created.name)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                failure = describeError(e)
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text(if (busy) "Creating" else "Create") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { showNewFolder = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun rememberDriveThumb(
    vm: AppViewModel,
    file: DriveFile,
    accountKey: String,
    reload: Int,
    cache: LruCache<String, ImageBitmap>,
    onAuthExpired: () -> Unit,
): ThumbState {
    val kind = remember(file.mimeType, file.name) { classifyDriveFile(file) }
    val shouldLoad = kind == DrivePreviewKind.IMAGE || kind == DrivePreviewKind.VIDEO || file.thumbnailLink != null
    val key = driveMemoryCacheKey(accountKey, file)
    var state by remember(key, reload) {
        val cached = cache.get(key)
        mutableStateOf(
            when {
                cached != null -> ThumbState.Ready(cached)
                !shouldLoad -> ThumbState.Unavailable
                else -> ThumbState.Loading
            }
        )
    }

    LaunchedEffect(key, file.thumbnailLink, reload) {
        if (!shouldLoad || state is ThumbState.Ready) return@LaunchedEffect
        state = ThumbState.Loading
        try {
            val bytes = withContext(Dispatchers.IO) {
                vm.driveFolders.loadThumbnail(file, THUMB_FETCH_EDGE_PX)
            }
            if (bytes == null || bytes.isEmpty()) {
                state = ThumbState.Unavailable
                return@LaunchedEffect
            }
            val bitmap = decodeSampledImageBitmap(bytes, THUMB_FETCH_EDGE_PX)
            if (bitmap != null) {
                cache.put(key, bitmap)
                state = ThumbState.Ready(bitmap)
            } else {
                state = ThumbState.Unavailable
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: AuthRequiredException) {
            onAuthExpired()
            state = ThumbState.Error
        } catch (_: Exception) {
            state = ThumbState.Error
        }
    }
    return state
}

/**
 * Futuristic 2-column GlassSurface folder tile for My Drive (replaces repetitive full-width rows
 * in grid view while preserving the 48 dp favorite star and folder navigation).
 */
@Composable
private fun DriveFolderGridTile(
    file: DriveFile,
    onClick: () -> Unit,
    favorite: Boolean? = null,
    onToggleFavorite: () -> Unit = {},
) {
    val wellShape = Tokens.concentricShape(Tokens.PanelRadius, Tokens.Medium)
    GlassSurface(
        level = GlassLevel.Panel,
        shape = Tokens.PanelShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Tokens.TouchTarget)
            .testTag("drive-folder-tile-${file.id}"),
        onClick = onClick,
        onClickLabel = "Open folder ${file.name}",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Tokens.Medium, end = Tokens.Tiny, top = Tokens.Medium, bottom = Tokens.Medium),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                    Icon(
                        Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(Tokens.Icon),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (favorite != null) {
                    FavoriteStar(favorite = favorite, name = file.name, onToggle = onToggleFavorite)
                } else {
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = Tokens.Small).size(Tokens.IconSmall),
                    )
                }
            }
            Spacer(Modifier.height(Tokens.Small))
            Text(
                file.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = Tokens.Small),
            )
            Text(
                "Drive folder",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Tokens.Tiny, end = Tokens.Small),
            )
        }
    }
}

@Composable
private fun DriveMediaGridCard(
    file: DriveFile,
    thumb: ThumbState,
    sizeLabel: String,
    /** Null when not selecting; otherwise whether this file is selected. */
    selected: Boolean? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val kind = classifyDriveFile(file)
    val visualKind = classifyDriveVisualKind(file)
    val icon = driveVisualIcon(visualKind)
    val iconTint = driveVisualIconTint(visualKind)
    val typeLabel = drivePreviewTypeLabel(file)
    val wellShape = Tokens.concentricShape(Tokens.PanelRadius, Tokens.Medium)
    // A picture fetched while the card was on screen fades in; one already cached just shows.
    val fetched = remember(file.id) { thumb !is ThumbState.Ready }
    GlassSurface(
        level = GlassLevel.Panel,
        modifier = Modifier.fillMaxWidth().aspectRatio(1f)
            .selectedShrink(selected == true)
            .selectionGlow(selected == true, Tokens.PanelShape),
        shape = Tokens.PanelShape,
        onClick = onClick,
        onClickLabel = when (selected) {
            null -> "Open ${file.name}"
            true -> "Deselect ${file.name}"
            false -> "Select ${file.name}"
        },
        onLongClick = onLongClick,
        onLongClickLabel = "Select",
    ) {
        Box(Modifier.fillMaxSize().background(GlassPalette.Thumb)) {
            // Drawn above the thumbnail and captions (zIndex), so a selected photo always shows it.
            if (selected == true) {
                Box(
                    Modifier.fillMaxSize().zIndex(1f)
                        .border(Tokens.SelectionStroke, MaterialTheme.colorScheme.primary, Tokens.PanelShape),
                )
                Icon(
                    Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.TopStart).zIndex(1f).padding(Tokens.Snug).size(Tokens.Icon)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
            }
            when (thumb) {
                is ThumbState.Ready -> Image(
                    bitmap = thumb.bitmap,
                    contentDescription = file.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().revealWhen(loaded = true, animate = fetched),
                )
                ThumbState.Error -> Icon(
                    Icons.Outlined.BrokenImage,
                    contentDescription = file.name,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).size(Tokens.Section),
                )
                ThumbState.Loading, ThumbState.Unavailable -> Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(bottom = Tokens.Section)
                        .size(Tokens.FolderThumb)
                        .clip(wellShape)
                        .background(GlassPalette.Well)
                        .border(Tokens.Hairline, GlassPalette.WellEdge, wellShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        icon,
                        contentDescription = file.name,
                        tint = iconTint,
                        modifier = Modifier.size(Tokens.Header),
                    )
                }
            }

            if (kind == DrivePreviewKind.VIDEO) {
                val badge = if (file.durationMillis > 0) formatDuration(file.durationMillis) else "Video"
                Text(
                    badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Tokens.Snug)
                        .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f), Tokens.TagShape)
                        .padding(horizontal = Tokens.TagPaddingHorizontal, vertical = Tokens.Hairline),
                )
            } else if (thumb !is ThumbState.Ready && kind != DrivePreviewKind.IMAGE) {
                Text(
                    typeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = iconTint,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Tokens.Small)
                        .clip(Tokens.TagShape)
                        .background(GlassPalette.Well)
                        .border(Tokens.Hairline, GlassPalette.WellEdge, Tokens.TagShape)
                        .padding(horizontal = Tokens.TagPaddingHorizontal, vertical = Tokens.Hairline),
                )
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, GlassPalette.ThumbScrim)))
                    .padding(horizontal = Tokens.Small, vertical = Tokens.Snug),
            ) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (file.size > 0) "$typeLabel  \u00B7  $sizeLabel" else typeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DriveRow(
    file: DriveFile,
    sizeLabel: String?,
    thumb: ThumbState?,
    padded: Boolean,
    onClick: (() -> Unit)?,
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    /** Null hides the star (files, and folders in the pickers). */
    favorite: Boolean? = null,
    onToggleFavorite: () -> Unit = {},
) {
    val visualKind = classifyDriveVisualKind(file)
    val icon = driveVisualIcon(visualKind)
    val iconTint = driveVisualIconTint(visualKind)
    val rowPadding = if (padded) {
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny)
    } else {
        Modifier.fillMaxWidth()
    }
    GlassPanel(
        modifier = rowPadding,
        onClick = onClick,
        onClickLabel = when {
            file.isFolder || onClick == null -> null
            selected == true -> "Deselect ${file.name}"
            selected == false -> "Select ${file.name}"
            else -> "Open ${file.name}"
        },
        onLongClick = onLongClick,
        onLongClickLabel = "Select",
    ) {
        // The star's 48 dp touch target is taller than the 24 dp icon line; take the difference out
        // of the padding so a folder row keeps its height and the files below stay where they were.
        val vertical = if (favorite != null) Tokens.RowLoose - (Tokens.TouchTarget - Tokens.Icon) / 2 else Tokens.RowLoose
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Tokens.Gutter, vertical = vertical),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected != null) {
                Icon(
                    if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = Tokens.Medium).size(Tokens.Icon),
                )
            }
            if (!file.isFolder && thumb is ThumbState.Ready) {
                Image(
                    bitmap = thumb.bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(Tokens.FolderThumb).clip(Tokens.ThumbShape).background(GlassPalette.Thumb),
                )
            } else {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(Tokens.Icon),
                    tint = iconTint,
                )
            }
            Spacer(Modifier.width(Tokens.Gutter))
            Column(Modifier.weight(1f)) {
                Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sizeLabel != null) Text(
                    sizeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (favorite != null) FavoriteStar(favorite = favorite, name = file.name, onToggle = onToggleFavorite)
            if (file.isFolder || onClick != null) Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun driveVisualIcon(kind: DriveFileVisualKind): ImageVector = when (kind) {
    DriveFileVisualKind.FOLDER -> Icons.Outlined.Folder
    DriveFileVisualKind.IMAGE -> Icons.Outlined.Image
    DriveFileVisualKind.VIDEO -> Icons.Outlined.Videocam
    DriveFileVisualKind.PDF -> Icons.Outlined.PictureAsPdf
    DriveFileVisualKind.GOOGLE_DOC, DriveFileVisualKind.WORD -> Icons.Outlined.Description
    DriveFileVisualKind.GOOGLE_SHEET, DriveFileVisualKind.EXCEL -> Icons.Outlined.TableChart
    DriveFileVisualKind.GOOGLE_SLIDES, DriveFileVisualKind.POWERPOINT -> Icons.Outlined.Slideshow
    DriveFileVisualKind.ARCHIVE -> Icons.Outlined.FolderZip
    DriveFileVisualKind.APK -> Icons.Outlined.Android
    DriveFileVisualKind.AUDIO -> Icons.Outlined.MusicNote
    DriveFileVisualKind.TEXT -> Icons.Outlined.Description
    DriveFileVisualKind.OTHER -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

@Composable
internal fun driveVisualIconTint(kind: DriveFileVisualKind): Color = when (kind) {
    DriveFileVisualKind.FOLDER, DriveFileVisualKind.GOOGLE_DOC, DriveFileVisualKind.WORD, DriveFileVisualKind.IMAGE ->
        MaterialTheme.colorScheme.primary
    DriveFileVisualKind.GOOGLE_SHEET, DriveFileVisualKind.EXCEL, DriveFileVisualKind.APK, DriveFileVisualKind.AUDIO ->
        MaterialTheme.colorScheme.tertiary
    DriveFileVisualKind.GOOGLE_SLIDES, DriveFileVisualKind.POWERPOINT ->
        GlassPalette.HudAmber
    DriveFileVisualKind.PDF, DriveFileVisualKind.ARCHIVE, DriveFileVisualKind.VIDEO ->
        MaterialTheme.colorScheme.secondary
    DriveFileVisualKind.TEXT, DriveFileVisualKind.OTHER ->
        MaterialTheme.colorScheme.onSurfaceVariant
}

/**
 * Google Drive's own page for a file. It holds no token or account detail: whoever opens it is
 * asked by Google to sign in if needed.
 */
fun driveViewUrl(fileId: String): String = "https://drive.google.com/file/d/" + Uri.encode(fileId) + "/view"

/**
 * Opens a Drive file outside the app, in the Google Drive app if it is installed, otherwise in a
 * browser. Used only when the user explicitly requests external opening or for unsupported types.
 */
fun openInDrive(context: Context, fileId: String): String? {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(driveViewUrl(fileId))).addCategory(Intent.CATEGORY_BROWSABLE)
    return try {
        context.startActivity(intent)
        null
    } catch (e: ActivityNotFoundException) {
        "Nothing on this phone can open Google Drive links. Install Google Drive or a web browser."
    }
}
