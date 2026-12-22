package com.drivelift.app.feature.savelink

import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.drivelift.app.Graph
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.formatBytes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Holds the saved-links queue for the screen and turns pasted text into queued downloads. */
class SaveLinkViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Graph.get(app).saveLinks

    val items: StateFlow<List<DownloadEntity>> =
        repo.observe()
            .map { list -> list.filterNot(SaveVaultRule::isSavedInVault) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val batchItems: StateFlow<List<DownloadEntity>> =
        repo.observeBatch().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val progress: StateFlow<SaveProgress.State> = SaveProgress.state
    val message = MutableStateFlow<String?>(null)

    /** Queues every link found in [text]; says plainly what was queued and what was skipped. */
    fun save(text: String) {
        val urls = SaveLinkModel.extractUrls(text)
        if (urls.isEmpty()) {
            message.value = "No web link found. Paste an address that starts with http or https."
            return
        }
        viewModelScope.launch {
            val result = repo.enqueueLinks(urls)
            message.value = describe(result)
        }
    }

    fun cancel(id: Long) = viewModelScope.launch { repo.cancel(id) }
    fun retry(id: Long) = viewModelScope.launch { repo.retry(id) }
    fun remove(id: Long) = viewModelScope.launch { repo.remove(id) }
    fun retryFailed() = viewModelScope.launch { repo.retryFailed() }
    fun clearFinished() = viewModelScope.launch {
        // Only clear visible phone-saved rows so hidden Vault history rows stay untouched.
        items.value.filter { it.status in SaveTiles.REMOVABLE }.forEach { repo.remove(it.id) }
    }
    fun setSize(id: Long, width: Int, height: Int) = viewModelScope.launch { repo.setSize(id, width, height) }

    companion object {
        fun describe(result: EnqueueResult): String {
            val parts = ArrayList<String>()
            if (result.added > 0) parts += if (result.added == 1) "Saving 1 link." else "Saving ${result.added} links."
            if (result.alreadyQueued > 0) parts += "${result.alreadyQueued} already in the list."
            if (result.unsupported > 0) parts += "${result.unsupported} not a web link."
            return parts.joinToString(" ").ifEmpty { "Nothing to save." }
        }
    }
}

/** What the list row says under the file name. */
fun downloadStatusLine(context: Context, item: DownloadEntity, progress: SaveProgress.State): String = when (item.status) {
    DownloadStatus.DOWNLOADING.name -> {
        val live = progress.id == item.id
        val bytes = if (live) progress.bytes else item.bytes
        val total = if (live && progress.total > 0) progress.total else item.total
        val folder = folderOf(item)
        val size = if (total > 0) {
            "${formatBytes(context, bytes)} of ${formatBytes(context, total)}"
        } else {
            formatBytes(context, bytes)
        }
        val rate = if (live && progress.bytesPerSecond > 0) ", ${formatBytes(context, progress.bytesPerSecond)}/s" else ""
        val eta = if (live && progress.secondsLeft >= 0) ", ${timeLeft(progress.secondsLeft)} left" else ""
        "Saving $size$rate$eta. Going to $folder"
    }
    DownloadStatus.QUEUED.name ->
        item.lastError?.let { "$it Trying again soon." } ?: "Waiting"
    DownloadStatus.SAVED.name -> "Saved ${formatBytes(context, item.bytes)} in ${folderOf(item)}"
    DownloadStatus.FAILED.name -> item.lastError ?: "Could not save."
    else -> "Cancelled"
}

/**
 * Where a saved or saving picture or video goes: the vault for X, Instagram and Facebook
 * ([SaveVaultRule]), otherwise the phone folder. A file saved before the vault rule keeps the
 * folder it was saved in.
 */
fun folderOf(item: DownloadEntity): String {
    val inVault = item.savedUri?.let { SaveVaultRule.isVaultUri(it) } ?: SaveVaultRule.toVault(item.source)
    return when {
        inVault -> VaultSaveSink.FOLDER_LABEL
        SaveLinkModel.mediaKindOf(item.mime) == MediaKind.VIDEO -> "Movies/DriveLift"
        else -> "Pictures/DriveLift"
    }
}

private fun timeLeft(seconds: Long): String = when {
    seconds < 60 -> "$seconds s"
    seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
    else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
}

/**
 * The saved file inside the media list, found by the id at the end of its MediaStore address
 * (`content://media/external/video/media/<id>`). Null when the address has no id or the file is not listed yet.
 */
fun savedMediaItem(savedUri: String?, media: List<com.drivelift.app.data.MediaItem>): com.drivelift.app.data.MediaItem? {
    val id = savedUri?.substringAfterLast('/')?.toLongOrNull() ?: return null
    return media.firstOrNull { it.id == id }
}

/** Opens a saved picture or video in the app the phone picks for it (used only when DriveLift's own viewer cannot show it). */
fun openSaved(context: Context, item: DownloadEntity) {
    val uri = item.savedUri?.let { android.net.Uri.parse(it) } ?: return
    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW)
        .setDataAndType(uri, item.mime.ifBlank { "*/*" })
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(intent) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SaveLinkScreen(
    onBack: () -> Unit,
    vm: SaveLinkViewModel = viewModel(),
    appVm: com.drivelift.app.ui.AppViewModel? = null,
) {
    val context = LocalContext.current
    val mediaFlow = remember(appVm) { appVm?.media ?: kotlinx.coroutines.flow.MutableStateFlow<List<com.drivelift.app.data.MediaItem>>(emptyList()) }
    val media by mediaFlow.collectAsStateWithLifecycle()
    var viewingId by rememberSaveable { mutableStateOf(-1L) }
    val viewing = remember(viewingId, media) { media.firstOrNull { it.id == viewingId } }
    val items by vm.items.collectAsStateWithLifecycle()
    val batchItems by vm.batchItems.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val density by (appVm?.gridDensity ?: remember { MutableStateFlow(com.drivelift.app.ui.GridDensity.MEDIUM) })
        .collectAsStateWithLifecycle()
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // Back from the X sign-in page: a signed-in result means the failed X rows can be tried again.
        if (result.resultCode == Activity.RESULT_OK) vm.retryFailed()
    }
    SaveLinkContent(
        items = items,
        batchItems = batchItems,
        progress = progress,
        message = message,
        onBack = onBack,
        onSave = vm::save,
        onCancel = { vm.cancel(it) },
        onRetry = { vm.retry(it) },
        onRemove = { vm.remove(it) },
        onRetryFailed = { vm.retryFailed() },
        onClearFinished = { vm.clearFinished() },
        onSignIn = { signIn.launch(Intent(context, XSignInActivity::class.java)) },
        onSignInInstagram = { signIn.launch(Intent(context, IgSignInActivity::class.java)) },
        onSignInFacebook = { signIn.launch(Intent(context, FbSignInActivity::class.java)) },
        onOpen = { item ->
            // Open in DriveLift's own viewer (full player controls, swipe to the next saved file). Only when
            // the file is not in the media list does the phone's own app get it.
            // A vault file opens only inside the vault, after its unlock.
            val found = savedMediaItem(item.savedUri, media)
            when {
                SaveVaultRule.isVaultUri(item.savedUri) -> com.drivelift.app.feature.vault.ui.VaultActivity.launch(context)
                found != null -> viewingId = found.id
                else -> openSaved(context, item)
            }
        },
        media = media,
        density = density,
        onDensityChange = if (appVm != null) appVm::setGridDensity else null,
        onSizeKnown = { id, w, h -> vm.setSize(id, w, h) },
    )
    if (appVm != null) {
        viewing?.let { item ->
            val folder = remember(media, item.bucketId) { media.filter { it.bucketId == item.bucketId } }
            com.drivelift.app.ui.FullScreenOverlay {
                com.drivelift.app.ui.LocalMediaViewer(
                    vm = appVm,
                    item = item,
                    onClose = { viewingId = -1L },
                    folderItems = folder,
                )
            }
        }
    }
}
