package com.drivelift.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.request.ImageRequest
import com.drivelift.app.data.LocalFileDetails
import com.drivelift.app.data.LocalFileDetailsReader
import com.drivelift.app.data.LocalFileThumb
import com.drivelift.app.data.LocalFileType
import com.drivelift.app.data.LocalFsEntry
import com.drivelift.app.data.localFileTypeLabel
import com.drivelift.app.feature.savelink.ResolutionLabel
import kotlinx.coroutines.CancellationException
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val EXPLORER_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy")
private val EXPLORER_DAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")

/** "9 Dec 2026" (or with the time), in the phone's time zone; null when the date is not known. */
internal fun explorerDate(ms: Long, withTime: Boolean = false, zone: ZoneId = ZoneId.systemDefault()): String? {
    if (ms <= 0L) return null
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    return at.format(if (withTime) EXPLORER_DAY_TIME else EXPLORER_DAY)
}

internal fun explorerItemCount(count: Int): String = if (count == 1) "1 item" else "$count items"

/** The one-line summary under a name: "PNG · 175 kB" for a file, "4 items" for a folder. */
internal fun explorerSummary(context: Context, entry: LocalFsEntry): String =
    if (entry.isDirectory) {
        explorerItemCount(entry.itemCount)
    } else {
        "${localFileTypeLabel(entry.fileType, entry.name)}  ·  ${formatBytes(context, entry.sizeBytes)}"
    }

/** One labelled line of the details sheet. */
internal data class ExplorerDetailLine(val label: String, val value: String)

/**
 * Every line the details sheet shows for [entry], in order. [details] is null while it is still
 * being read; lines that depend on it are then left out, except a folder's size, which says it
 * is being counted.
 */
internal fun explorerDetailLines(
    context: Context,
    entry: LocalFsEntry,
    details: LocalFileDetails?,
    zone: ZoneId = ZoneId.systemDefault(),
): List<ExplorerDetailLine> {
    val lines = ArrayList<ExplorerDetailLine>()
    val typeLabel = localFileTypeLabel(entry.fileType, entry.name)
    if (entry.isDirectory) {
        lines += ExplorerDetailLine("Type", "Folder")
        lines += ExplorerDetailLine("Contents", "${explorerItemCount(entry.itemCount)} directly inside")
        val bytes = details?.folderBytes
        lines += if (details == null || bytes == null) {
            ExplorerDetailLine("Total size", "Counting files")
        } else if (!details.folderReadable) {
            ExplorerDetailLine("Total size", "Android did not let DriveLift read this folder")
        } else {
            val files = details.folderFiles ?: 0
            val folders = details.folderFolders ?: 0
            val prefix = if (details.folderPartial) "At least " else ""
            val counts = buildString {
                append(if (files == 1) "1 file" else "$files files")
                append(", ")
                append(if (folders == 1) "1 folder" else "$folders folders")
                append(" at any depth")
            }
            ExplorerDetailLine("Total size", "$prefix${formatBytes(context, bytes)} in $counts")
        }
    } else {
        val mime = entry.mimeType.takeIf { it.isNotBlank() && it != "application/octet-stream" }
        lines += ExplorerDetailLine("Type", if (mime != null) "$typeLabel ($mime)" else typeLabel)
        lines += ExplorerDetailLine(
            "Size",
            "${formatBytes(context, entry.sizeBytes)} (${String.format(Locale.getDefault(), "%,d", entry.sizeBytes)} bytes)",
        )
        val w = details?.width
        val h = details?.height
        if (w != null && h != null) {
            ResolutionLabel.detail(w, h)?.let { lines += ExplorerDetailLine("Resolution", it) }
        }
        details?.durationMs?.takeIf { it > 0 }?.let { lines += ExplorerDetailLine("Length", formatDuration(it)) }
    }
    explorerDate(entry.lastModifiedMs, withTime = true, zone = zone)?.let { lines += ExplorerDetailLine("Modified", it) }
    lines += ExplorerDetailLine("Location", File(entry.path).parent ?: entry.path)
    return lines
}

/**
 * A folder in the phone file browser's grid: the same tile as a Drive folder, with the folder's
 * first photo or video as its picture when it has one, its item count and its date.
 */
@Composable
internal fun LocalFolderGridTile(
    entry: LocalFsEntry,
    onClick: () -> Unit,
    onShowDetails: () -> Unit,
) {
    val wellShape = Tokens.concentricShape(Tokens.PanelRadius, Tokens.Medium)
    GlassSurface(
        level = GlassLevel.Panel,
        shape = Tokens.PanelShape,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Tokens.TouchTarget)
            .testTag("explorer-folder-tile-${entry.name}"),
        onClick = onClick,
        onClickLabel = "Open folder ${entry.name}",
        onLongClick = onShowDetails,
        onLongClickLabel = "Show details",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Tokens.Medium, end = Tokens.Tiny, top = Tokens.Medium, bottom = Tokens.Medium),
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(Tokens.DriveFolderIconWell)
                        .clip(wellShape)
                        .background(GlassPalette.Well)
                        .border(Tokens.Hairline, GlassPalette.WellEdge, wellShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        localFileIcon(LocalFileType.FOLDER),
                        contentDescription = null,
                        tint = localFileIconTint(LocalFileType.FOLDER),
                        modifier = Modifier.size(Tokens.Icon),
                    )
                    LocalThumbImage(LocalFileThumb.ofFolder(entry), Modifier.fillMaxSize())
                }
                Spacer(Modifier.weight(1f))
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = Tokens.Small).size(Tokens.IconSmall),
                )
            }
            Spacer(Modifier.height(Tokens.Small))
            Text(
                entry.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = Tokens.Small),
            )
            Text(
                explorerItemCount(entry.itemCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Tokens.Tiny, end = Tokens.Small),
            )
            explorerDate(entry.lastModifiedMs)?.let { day ->
                Text(
                    day,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = Tokens.Small),
                )
            }
        }
    }
}

/**
 * A file in the phone file browser's grid: a square tile like a Drive file card, with a real
 * thumbnail for photos and videos and a type icon for everything else, and the name, type, size
 * and date along the bottom.
 */
@Composable
internal fun LocalFileGridCard(
    entry: LocalFsEntry,
    onClick: () -> Unit,
    onShowDetails: () -> Unit,
    /** Picked for the shared file actions: drawn with the selection edge. */
    selected: Boolean = false,
    longClickLabel: String = "Show details",
) {
    val context = LocalContext.current
    val wellShape = Tokens.concentricShape(Tokens.PanelRadius, Tokens.Medium)
    val tint = localFileIconTint(entry.fileType)
    val thumb = remember(entry) { LocalFileThumb.of(entry) }
    var pictureShown by remember(thumb) { mutableStateOf(false) }
    GlassSurface(
        level = GlassLevel.Panel,
        shape = Tokens.PanelShape,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .selectedEdge(selected)
            .testTag("explorer-file-tile-${entry.name}"),
        onClick = onClick,
        onClickLabel = "Open ${entry.name}",
        onLongClick = onShowDetails,
        onLongClickLabel = longClickLabel,
    ) {
        Box(Modifier.fillMaxSize().background(GlassPalette.Thumb)) {
            // The type icon sits under the picture, so a file Android cannot make a picture of
            // still shows what it is.
            Box(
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
                    localFileIcon(entry.fileType),
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(Tokens.Header),
                )
            }
            LocalThumbImage(thumb, Modifier.fillMaxSize(), onShown = { pictureShown = true })

            val tag = when {
                entry.fileType == LocalFileType.VIDEO -> "Video"
                !pictureShown && entry.fileType != LocalFileType.IMAGE -> localFileTypeLabel(entry.fileType, entry.name)
                else -> null
            }
            if (tag != null) {
                Text(
                    tag,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.fileType == LocalFileType.VIDEO) MaterialTheme.colorScheme.inverseOnSurface else tint,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Tokens.Snug)
                        .clip(Tokens.TagShape)
                        .then(
                            if (entry.fileType == LocalFileType.VIDEO) {
                                Modifier.background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f))
                            } else {
                                Modifier
                                    .background(GlassPalette.Well)
                                    .border(Tokens.Hairline, GlassPalette.WellEdge, Tokens.TagShape)
                            },
                        )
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
                Text(entry.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    explorerSummary(context, entry),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                explorerDate(entry.lastModifiedMs)?.let { day ->
                    Text(
                        day,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** A photo or video thumbnail that fades and grows in when it arrives from disk; from the memory cache it just shows. */
@Composable
private fun LocalThumbImage(
    thumb: LocalFileThumb?,
    modifier: Modifier,
    onShown: () -> Unit = {},
) {
    if (thumb == null) return
    var loaded by remember(thumb) { mutableStateOf(false) }
    var animateIn by remember(thumb) { mutableStateOf(true) }
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(thumb).size(THUMB_EDGE_PX).build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { state ->
            animateIn = state.result.dataSource != DataSource.MEMORY_CACHE
            loaded = true
            onShown()
        },
        modifier = modifier.revealWhen(loaded, animateIn),
    )
}

/** Pixel edge of grid thumbnails: enough for the largest grid size on a dense screen, far below a full photo. */
private const val THUMB_EDGE_PX = 384

/**
 * Everything about one file or folder: type, size (a folder's total is counted from every file
 * inside it), resolution and length for media, date and location. Opened by a long press on a
 * tile or row.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun LocalFileDetailsSheet(
    entry: LocalFsEntry,
    reader: LocalFileDetailsReader,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    /** The app's shared file actions for this file (Move to Drive, trash, rename, move...), or none. */
    actions: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var details by remember(entry.path) { mutableStateOf<LocalFileDetails?>(null) }
    LaunchedEffect(entry.path, reader) {
        details = try {
            reader.read(entry)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LocalFileDetails()
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val wellShape = Tokens.concentricShape(Tokens.PanelRadius, Tokens.Medium)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tokens.Edge)
                .padding(bottom = Tokens.Edge)
                .navigationBarsPadding()
                .testTag("explorer-details-sheet"),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(Tokens.FolderThumb)
                        .clip(wellShape)
                        .background(GlassPalette.Well)
                        .border(Tokens.Hairline, GlassPalette.WellEdge, wellShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        localFileIcon(entry.fileType),
                        contentDescription = null,
                        tint = localFileIconTint(entry.fileType),
                        modifier = Modifier.size(Tokens.Header),
                    )
                    LocalThumbImage(
                        if (entry.isDirectory) LocalFileThumb.ofFolder(entry) else LocalFileThumb.of(entry),
                        Modifier.fillMaxSize(),
                    )
                }
                Text(
                    entry.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = Tokens.Medium),
                )
            }
            for (line in explorerDetailLines(context, entry, details)) {
                Column(Modifier.fillMaxWidth().testTag("explorer-detail-${line.label.lowercase(Locale.US).replace(' ', '-')}")) {
                    Text(
                        line.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(line.value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                Button(
                    onClick = onOpen,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("explorer-details-open"),
                ) { Text(if (entry.isDirectory) "Open folder" else "Open") }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Tokens.TouchTarget)) { Text("Close") }
            }
            actions?.invoke()
        }
    }
}

/** The selection edge on a browsed file picked for the shared file actions, also spoken. */
@Composable
internal fun Modifier.selectedEdge(selected: Boolean): Modifier =
    if (!selected) this else this
        .border(Tokens.SelectedEdge, MaterialTheme.colorScheme.primary, Tokens.PanelShape)
        .semantics { this.selected = true }
