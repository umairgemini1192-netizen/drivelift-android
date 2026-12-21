package com.drivelift.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest

/**
 * Picks a folder on this phone for a move (owner request, 21 December 2026: the vault offers the
 * phone's folders as well as Drive). It lists the same folders the Phone screen shows, from the
 * app's one phone media list, with the same cover, count and path; nothing is moved until the
 * caller confirms. No such picker existed, so this one is new; it is built from GlassPanel rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneFolderSheet(
    vm: AppViewModel,
    title: String,
    body: String,
    onDismiss: () -> Unit,
    onChosen: (name: String, path: String, volume: String) -> Unit,
) {
    val context = LocalContext.current
    val folders by vm.folders.collectAsStateWithLifecycle()
    val media by vm.media.collectAsStateWithLifecycle()
    // Each folder's storage volume (the phone's own storage, an SD card or a USB drive), so the
    // file lands in the folder that was picked and not in a same-named one elsewhere (Codex P2).
    val volumes = remember(media) { media.associate { it.bucketId to it.volume } }
    LaunchedEffect(Unit) { vm.refreshMedia() }
    val shown = folders.filter { it.path.isNotEmpty() }.sortedBy { it.name.lowercase() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(
            Modifier.fillMaxWidth().navigationBarsPadding().testTag("phone-folder-sheet"),
        ) {
            item {
                Column(Modifier.padding(horizontal = Tokens.Edge)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        body,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Tokens.Tiny, bottom = Tokens.Medium),
                    )
                    if (shown.isEmpty()) {
                        Text(
                            "No phone folders to show yet. Open the Phone screen once so DriveLift can list them.",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = Tokens.Edge).testTag("phone-folder-sheet-empty"),
                        )
                    }
                }
            }
            items(shown, key = { it.bucketId }) { folder ->
                GlassPanel(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny)
                        .testTag("phone-folder-${folder.bucketId}"),
                    onClick = {
                        onChosen(folder.name, folder.path, volumes[folder.bucketId] ?: android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    },
                    onClickLabel = "Move to ${folder.name}",
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(Tokens.Medium),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = ImageRequest.Builder(context).data(folder.cover).size(192).build(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(Tokens.FolderThumb).clip(Tokens.ThumbShape).background(GlassPalette.Thumb),
                        )
                        Column(Modifier.weight(1f).padding(horizontal = Tokens.Gutter)) {
                            Text(folder.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${folder.count} items  ·  ${formatBytes(context, folder.bytes)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                folder.path,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.padding(bottom = Tokens.Edge)) }
        }
    }
}
