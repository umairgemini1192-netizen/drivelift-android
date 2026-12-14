package com.drivelift.app.ui

import android.app.Activity
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.transfer.LiveProgress
import com.drivelift.app.transfer.Notifications

private const val AUTO_REMOVE_BATCH = 200

/**
 * Whether the automatic removal should start now: the switch is on, DriveLift is in front, no
 * upload or check is running, there are verified files, and this count was not already handled
 * (so a cancelled Android prompt is not shown again until more files are verified).
 */
internal fun shouldAutoRemove(
    enabled: Boolean,
    resumed: Boolean,
    idle: Boolean,
    verified: Int,
    lastHandled: Int,
    busy: Boolean,
): Boolean = enabled && resumed && idle && !busy && verified > 0 && verified != lastHandled

/** Shown once when the switch is turned on. */
internal const val AUTO_REMOVE_WARNING =
    "DriveLift will remove files from this phone as soon as their Google Drive copy matches in size " +
        "and checksum, without asking you first. Only verified files are removed. " +
        "If Media management is off, Android still shows its own confirmation."

internal fun autoRemoveVerifiedDescription(mediaManagement: Boolean): String =
    if (mediaManagement) {
        "Off asks you each time. On removes verified files right away, with no prompt, and notifies you after."
    } else {
        "Off asks you each time. On skips DriveLift's list, but Android still asks until Media management is allowed below."
    }

/**
 * Runs the automatic removal on any tab while DriveLift is open (owner decision, 12 December
 * 2026; invariant 3 in docs/AI_CONTEXT.md). Android only lets an app remove media from an open
 * screen, so a batch verified while DriveLift is closed is removed the next time it opens.
 */
@Composable
fun AutoRemoveRunner(vm: AppViewModel) {
    val context = LocalContext.current
    val enabled by vm.prefs.autoRemoveVerified.collectAsStateWithLifecycle()
    val counts by vm.counts.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    fun count(s: TransferStatus) = counts[s.name]?.count ?: 0
    val verified = count(TransferStatus.VERIFIED)
    val idle = live.phase == LiveProgress.Phase.IDLE &&
        count(TransferStatus.QUEUED) + count(TransferStatus.UPLOADING) + count(TransferStatus.UPLOADED) == 0

    var busy by remember { mutableStateOf(false) }
    var lastHandled by rememberSaveable { mutableIntStateOf(-1) }
    // The open request, saved with the screen: an answer that arrives after a rotation or a rebuilt
    // screen still ends exactly this request and counts exactly its files (issue #36).
    var pending by rememberSaveable(stateSaver = PendingRemoval.Saver) { mutableStateOf<PendingRemoval?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val request = pending
        pending = null
        busy = false
        if (request == null) return@rememberLauncherForActivityResult
        if (result.resultCode == Activity.RESULT_OK && request.items.isNotEmpty()) {
            val app = context.applicationContext
            vm.confirmRemoved(request.items.map { it.uri }) { gone ->
                // Only files Android really removed are counted in the notification.
                val removed = request.items.filter { it.uri in gone }
                if (removed.isNotEmpty()) Notifications.autoRemoved(app, removed.size, formatBytes(app, removed.sumOf { it.size }))
            }
        }
        vm.removalFinished(request.id)
    }
    LaunchedEffect(enabled, lifecycle, idle, verified) {
        val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
        if (pending != null) return@LaunchedEffect
        if (!shouldAutoRemove(enabled, resumed, idle, verified, lastHandled, busy)) return@LaunchedEffect
        busy = true
        var opened: Long? = null
        var launched = false
        try {
            val batch = vm.prepareRemoval(AUTO_REMOVE_BATCH)
            opened = batch.id.takeIf { batch.uris.isNotEmpty() }
            lastHandled = verified
            val items = if (batch.uris.isEmpty()) emptyList() else vm.describeForRemoval(batch.uris)
            if (items.isEmpty()) return@LaunchedEffect
            pending = PendingRemoval(batch.id, items)
            runCatching {
                val request = MediaStore.createDeleteRequest(context.contentResolver, items.map { Uri.parse(it.uri) })
                launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }.onSuccess { launched = true }.onFailure {
                pending = null
                vm.messages.tryEmit("Android could not remove the verified files: ${it.message}")
            }
        } finally {
            // Cancelled while checking (the app left the front, an upload started) or nothing to
            // show: release this request's own reservations and let a later pass try again.
            if (!launched) {
                opened?.let { vm.removalFinished(it) }
                busy = false
            }
        }
    }
}

/** The one warning shown when "Auto-remove verified files" is turned on. */
@Composable
fun AutoRemoveWarningDialog(onTurnOn: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Remove verified files automatically?") },
        text = { Text(AUTO_REMOVE_WARNING, style = MaterialTheme.typography.bodyMedium) },
        confirmButton = {
            TextButton(onClick = onTurnOn, modifier = Modifier.testTag("auto-remove-warning-on")) { Text("Turn on") }
        },
        dismissButton = {
            TextButton(onClick = onCancel, modifier = Modifier.testTag("auto-remove-warning-cancel")) { Text("Cancel") }
        },
        modifier = Modifier.testTag("auto-remove-warning"),
    )
}
