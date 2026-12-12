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

private const val AUTO_REMOVE_BATCH = 2000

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
    var batch by remember { mutableStateOf<List<RemovalItem>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val items = batch
        if (result.resultCode == Activity.RESULT_OK && items.isNotEmpty()) {
            vm.confirmRemoved(items.map { it.uri })
            Notifications.autoRemoved(context, items.size, formatBytes(context, items.sumOf { it.size }))
        }
        batch = emptyList()
        vm.removalFinished()
        busy = false
    }
    LaunchedEffect(enabled, lifecycle, idle, verified) {
        val resumed = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
        if (!shouldAutoRemove(enabled, resumed, idle, verified, lastHandled, busy)) return@LaunchedEffect
        busy = true
        lastHandled = verified
        val uris = vm.verifiedForRemoval(AUTO_REMOVE_BATCH)
        val items = if (uris.isEmpty()) emptyList() else vm.describeForRemoval(uris)
        if (items.isEmpty()) {
            if (uris.isNotEmpty()) vm.removalFinished()
            busy = false
            return@LaunchedEffect
        }
        batch = items
        runCatching {
            val request = MediaStore.createDeleteRequest(context.contentResolver, items.map { Uri.parse(it.uri) })
            launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }.onFailure {
            batch = emptyList()
            vm.removalFinished()
            busy = false
            vm.messages.tryEmit("Android could not remove the verified files: ${it.message}")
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
