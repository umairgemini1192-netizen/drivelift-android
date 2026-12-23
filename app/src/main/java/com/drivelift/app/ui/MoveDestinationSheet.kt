package com.drivelift.app.ui

import android.provider.MediaStore
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.transfer.Destination

/** Destination chosen inside the shared Phone + Google Drive move sheet. */
sealed interface MoveDestinationTarget {
    data class PhoneFolder(
        val name: String,
        val path: String,
        val volume: String,
        val bucketId: Long? = null,
    ) : MoveDestinationTarget
    data class DriveFolder(val destination: Destination) : MoveDestinationTarget
    data object Vault : MoveDestinationTarget
}

/** One phone folder row rendered in [MoveDestinationSheetContent]. */
data class MovePhoneFolderItem(
    val id: String,
    val name: String,
    val path: String,
    val volume: String,
    val subtitle: String? = null,
    val bucketId: Long? = null,
)

/** One Google Drive destination row rendered in [MoveDestinationSheetContent]. */
data class MoveDriveOption(
    val id: String,
    val label: String,
    val destination: Destination,
    val subtitle: String? = null,
)

/**
 * Shared destination picker combining Phone folders and Google Drive (mocks 01, 08c).
 * Reuses Material 3 [ModalBottomSheet] with explicit solid dark colors so text stays legible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoveDestinationSheet(
    title: String,
    phoneFolders: List<MovePhoneFolderItem>,
    driveOptions: List<MoveDriveOption>,
    selectedTarget: MoveDestinationTarget? = null,
    onSelectTarget: (MoveDestinationTarget) -> Unit,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    warningText: String? = null,
    driveConnected: Boolean = true,
    driveConn: DriveConn = if (driveConnected) DriveConn.CONNECTED else DriveConn.DISCONNECTED,
    onConnectDrive: (() -> Unit)? = null,
    onBrowseDrive: (() -> Unit)? = null,
    showPhoneFolders: Boolean = true,
    showDriveOptions: Boolean = true,
    showVaultOption: Boolean = false,
    confirmLabel: String? = null,
    state: DashboardPartState = DashboardPartState.NORMAL,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = 0.65f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        MoveDestinationSheetContent(
            title = title,
            phoneFolders = phoneFolders,
            driveOptions = driveOptions,
            selectedTarget = selectedTarget,
            onSelectTarget = onSelectTarget,
            subtitle = subtitle,
            warningText = warningText,
            driveConnected = driveConnected,
            driveConn = driveConn,
            onConnectDrive = onConnectDrive,
            onBrowseDrive = onBrowseDrive,
            showPhoneFolders = showPhoneFolders,
            showDriveOptions = showDriveOptions,
            showVaultOption = showVaultOption,
            confirmLabel = confirmLabel,
            state = state,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tokens.Edge)
                .padding(bottom = Tokens.Edge),
        )
    }
}

/** Stateless body of [MoveDestinationSheet], usable in dialogs, previews, and screenshot tests. */
@Composable
fun MoveDestinationSheetContent(
    title: String,
    phoneFolders: List<MovePhoneFolderItem>,
    driveOptions: List<MoveDriveOption>,
    selectedTarget: MoveDestinationTarget? = null,
    onSelectTarget: (MoveDestinationTarget) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    warningText: String? = null,
    driveConnected: Boolean = true,
    driveConn: DriveConn = if (driveConnected) DriveConn.CONNECTED else DriveConn.DISCONNECTED,
    onConnectDrive: (() -> Unit)? = null,
    onBrowseDrive: (() -> Unit)? = null,
    showPhoneFolders: Boolean = true,
    showDriveOptions: Boolean = true,
    showVaultOption: Boolean = false,
    confirmLabel: String? = null,
    state: DashboardPartState = DashboardPartState.NORMAL,
) {
    val highlighted = state == DashboardPartState.HIGHLIGHTED
    val shape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val localSelectedState = androidx.compose.runtime.remember(selectedTarget, confirmLabel) {
        androidx.compose.runtime.mutableStateOf(selectedTarget)
    }
    val activeSelection = if (confirmLabel != null) localSelectedState.value else selectedTarget

    Column(
        modifier = modifier
            .then(
                if (highlighted) {
                    Modifier
                        .clip(shape)
                        .border(Tokens.Dashboard.HighlightBorder, GlassPalette.PrimaryCyan, shape)
                        .padding(Tokens.Small)
                } else {
                    Modifier
                },
            )
            .testTag("move-sheet"),
        verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (warningText != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(GlassPalette.AmberBannerFill, shape)
                    .border(Tokens.Hairline, GlassPalette.HudAmber, shape)
                    .padding(Tokens.Medium)
                    .testTag("move-sheet-warning"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Icon(Icons.Outlined.Info, contentDescription = null, tint = GlassPalette.HudAmber, modifier = Modifier.size(Tokens.IconSmall))
                Text(warningText, style = MaterialTheme.typography.bodyMedium, color = GlassPalette.HudAmber)
            }
        }
        if (showPhoneFolders) {
            Text("Phone folders", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            when {
                state == DashboardPartState.LOADING -> MoveSheetSkeletonRows()
                state == DashboardPartState.EMPTY || phoneFolders.isEmpty() -> MoveSheetEmptyBox(Icons.Outlined.Folder, "No phone folders yet")
                else -> Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    phoneFolders.forEach { folder ->
                        val target = MoveDestinationTarget.PhoneFolder(folder.name, folder.path, folder.volume, folder.bucketId)
                        MoveSheetDestinationRow(
                            label = folder.name,
                            subtitle = folder.subtitle,
                            icon = Icons.Outlined.Folder,
                            selected = activeSelection == target,
                            tag = "move-sheet-phone-${folder.id}",
                            onClick = {
                                if (confirmLabel != null) localSelectedState.value = target
                                else onSelectTarget(target)
                            },
                        )
                    }
                }
            }
        }
        if (showPhoneFolders && showDriveOptions) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (showDriveOptions) {
            Text("Google Drive", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            when {
                state == DashboardPartState.LOADING -> MoveSheetSkeletonRows()
                !driveConnected && onConnectDrive != null -> {
                    DriveStatusRow(conn = driveConn, label = null, onConnect = onConnectDrive)
                }
                state == DashboardPartState.EMPTY || (driveOptions.isEmpty() && onBrowseDrive == null) -> {
                    MoveSheetEmptyBox(Icons.Outlined.Cloud, "No Drive folders yet")
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    driveOptions.forEach { option ->
                        val target = MoveDestinationTarget.DriveFolder(option.destination)
                        MoveSheetDestinationRow(
                            label = option.label,
                            subtitle = option.subtitle,
                            icon = Icons.Outlined.Cloud,
                            selected = selectedTarget == target,
                            tag = "move-sheet-drive-${option.id}",
                            onClick = { onSelectTarget(target) },
                        )
                    }
                    if (onBrowseDrive != null) {
                        OutlinedButton(
                            onClick = onBrowseDrive,
                            border = BorderStroke(Tokens.Hairline, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget).testTag("move-sheet-browse-drive"),
                        ) { Text("Choose a Drive folder", color = MaterialTheme.colorScheme.onSurface) }
                    }
                }
            }
        }
        if (showVaultOption) {
            if (showPhoneFolders || showDriveOptions) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Text("Vault", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            MoveSheetDestinationRow(
                label = "Encrypted Vault",
                subtitle = "Keep private on this phone",
                icon = Icons.Outlined.Lock,
                selected = selectedTarget == MoveDestinationTarget.Vault,
                tag = "move-sheet-vault",
                onClick = { onSelectTarget(MoveDestinationTarget.Vault) },
            )
        }
        if (confirmLabel != null) {
            Button(
                onClick = { activeSelection?.let(onSelectTarget) },
                enabled = activeSelection != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .testTag("move-sheet-action"),
            ) {
                Text(confirmLabel)
            }
        }
    }
}

@Composable
private fun MoveSheetDestinationRow(
    label: String,
    subtitle: String?,
    icon: ImageVector,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(Tokens.Dashboard.InnerCorner)
    val bg = if (selected) GlassPalette.HighlightWash else GlassPalette.Well
    val border = if (selected) GlassPalette.PrimaryCyan else MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.TouchTarget)
            .clip(shape)
            .background(bg, shape)
            .border(if (selected) Tokens.Dashboard.HighlightBorder else Tokens.Hairline, border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
            .testTag(tag)
            .semantics { this.selected = selected },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) GlassPalette.PrimaryCyan else MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(Tokens.IconSmall))
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (selected) {
            Box(
                modifier = Modifier.size(Tokens.Icon).clip(CircleShape).background(GlassPalette.PrimaryCyan, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(Tokens.IconSmall))
            }
        } else {
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(Tokens.IconSmall))
        }
    }
}

@Composable
private fun MoveSheetEmptyBox(icon: ImageVector, label: String) {
    val density = LocalDensity.current
    val strokePx = with(density) { Tokens.Hairline.toPx() }
    val dashOn = with(density) { Tokens.Dashboard.DashLength.toPx() }
    val dashOff = with(density) { Tokens.Dashboard.DashGap.toPx() }
    val radiusPx = with(density) { Tokens.Dashboard.InnerCorner.toPx() }
    val strokeColor = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Tokens.TouchTarget)
            .drawBehind {
                drawRoundRect(
                    color = strokeColor,
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = strokePx, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashOn, dashOff))),
                )
            }
            .padding(Tokens.Medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(Tokens.IconSmall))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MoveSheetSkeletonRows() {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
        repeat(2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .clip(RoundedCornerShape(Tokens.Dashboard.InnerCorner))
                    .background(GlassPalette.Well)
                    .padding(horizontal = Tokens.Medium, vertical = Tokens.Small),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Box(Modifier.size(Tokens.Dashboard.SkeletonIconSize).clip(Tokens.TagShape).background(GlassPalette.SkeletonFill))
                Box(Modifier.weight(1f).height(Tokens.Dashboard.SkeletonLineHeight).clip(Tokens.PillShape).background(GlassPalette.SkeletonFill))
            }
        }
    }
}

/**
 * ViewModel-wired convenience wrapper over [MoveDestinationSheet] reading live phone folders
 * and Drive presets. Callers open [DriveBrowser] with `pickMode = true` from [onBrowseDrive].
 */
@Composable
fun UnifiedMoveSheet(
    vm: AppViewModel,
    title: String,
    onDismiss: () -> Unit,
    onBrowseDrive: () -> Unit,
    onPick: (MoveDestinationTarget) -> Unit,
    subtitle: String? = null,
    warningText: String? = null,
    autoDriveOption: MoveDriveOption? = null,
    extraDriveOptions: List<MoveDriveOption> = emptyList(),
    excludePhoneBucketIds: Set<Long> = emptySet(),
    excludeDriveFolderIds: Set<String> = emptySet(),
    selectedTarget: MoveDestinationTarget? = null,
    showPhoneFolders: Boolean = true,
    showDriveOptions: Boolean = true,
    showVaultOption: Boolean = false,
    confirmLabel: String? = null,
    includeSaveDestinations: Boolean = false,
) {
    val folders by vm.folders.collectAsStateWithLifecycle()
    val media by vm.media.collectAsStateWithLifecycle()
    val presets by vm.presets.collectAsStateWithLifecycle()
    val conn by vm.driveConn.collectAsStateWithLifecycle()
    val volumes = remember(media) { media.associate { it.bucketId to it.volume } }
    LaunchedEffect(showPhoneFolders) {
        if (showPhoneFolders) vm.refreshMedia()
    }

    val phoneItems = remember(folders, volumes, excludePhoneBucketIds, includeSaveDestinations) {
        buildList {
            if (includeSaveDestinations) {
                add(
                    MovePhoneFolderItem(
                        id = "default-download",
                        name = "DriveLift Downloads",
                        path = com.drivelift.app.transfer.DriveSaveToPhone.DOWNLOAD_DEFAULT_PATH,
                        volume = MediaStore.VOLUME_EXTERNAL_PRIMARY,
                        subtitle = com.drivelift.app.transfer.DriveSaveToPhone.DOWNLOAD_DEFAULT_PATH,
                    ),
                )
                add(
                    MovePhoneFolderItem(
                        id = "default-documents",
                        name = "DriveLift Documents",
                        path = com.drivelift.app.transfer.DriveSaveToPhone.DOCUMENTS_DEFAULT_PATH,
                        volume = MediaStore.VOLUME_EXTERNAL_PRIMARY,
                        subtitle = com.drivelift.app.transfer.DriveSaveToPhone.DOCUMENTS_DEFAULT_PATH,
                    ),
                )
            }
            folders
                .filter { it.path.isNotEmpty() && it.bucketId !in excludePhoneBucketIds }
                .sortedBy { it.name.lowercase() }
                .forEach { f ->
                    add(
                        MovePhoneFolderItem(
                            id = f.bucketId.toString(),
                            name = f.name,
                            path = f.path,
                            volume = volumes[f.bucketId] ?: MediaStore.VOLUME_EXTERNAL_PRIMARY,
                            subtitle = f.path,
                            bucketId = f.bucketId,
                        ),
                    )
                }
        }
    }
    val driveItems = remember(presets, autoDriveOption, extraDriveOptions, excludeDriveFolderIds) {
        buildList {
            if (autoDriveOption != null) add(autoDriveOption)
            val seenIds = mutableSetOf<String>()
            extraDriveOptions
                .filter { it.destination.folderId !in excludeDriveFolderIds }
                .forEach { option ->
                    if (option.destination.folderId == null || seenIds.add(option.destination.folderId)) {
                        add(option)
                    }
                }
            presets
                .filter { it.folderId !in excludeDriveFolderIds && seenIds.add(it.folderId) }
                .forEach { preset ->
                    add(
                        MoveDriveOption(
                            id = preset.folderId,
                            label = preset.name,
                            destination = Destination(preset.folderId, preset.path),
                            subtitle = preset.path,
                        ),
                    )
                }
        }
    }
    MoveDestinationSheet(
        title = title,
        phoneFolders = phoneItems,
        driveOptions = driveItems,
        selectedTarget = selectedTarget,
        onSelectTarget = onPick,
        onDismiss = onDismiss,
        subtitle = subtitle,
        warningText = warningText,
        driveConnected = conn == DriveConn.CONNECTED,
        driveConn = conn,
        onConnectDrive = { vm.connectDrive(interactive = true) },
        onBrowseDrive = onBrowseDrive,
        showPhoneFolders = showPhoneFolders,
        showDriveOptions = showDriveOptions,
        showVaultOption = showVaultOption,
        confirmLabel = confirmLabel,
    )
}
