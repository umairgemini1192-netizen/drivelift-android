package com.drivelift.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.style.TextOverflow
import com.drivelift.app.data.MediaItem
import com.drivelift.app.data.PhoneDeletePlan

private const val DELETE_NAMES_SHOWN = 8

/**
 * A user-directed delete of phone files (issue #36), from the folder's selection or the viewer.
 * The files go to Android's trash through MediaStore.createTrashRequest, so they can be restored
 * for a while; DriveLift never deletes them outright.
 *
 * Android's dialog is shown by [PhoneTrashHost], outside the lock gate, so its result is never lost.
 *
 * Confirmation follows invariant 3: with Media management granted, DriveLift's own text-only
 * dialog names the files and Android then completes the request without its preview; otherwise
 * Android's own dialog confirms. DriveLift's dialog is also shown whenever some selected files are
 * left out because a transfer still depends on them, so the user sees which ones.
 */
@Composable
fun PhoneDeleteFlow(vm: AppViewModel, ids: List<Long>, onDone: () -> Unit) {
    var plan by remember(ids) { mutableStateOf<PhoneDeletePlan?>(null) }
    LaunchedEffect(ids) { plan = vm.planPhoneDelete(ids) }

    // Android's dialog and its result belong to PhoneTrashHost, which lives outside the lock gate.
    fun askAndroid(items: List<MediaItem>) {
        vm.requestPhoneTrash(items.map { it.id })
        onDone()
    }

    val p = plan ?: return
    when {
        // None of the files are in the listing any more: nothing to confirm or explain by name.
        p.eligible.isEmpty() && p.blocked.isEmpty() -> LaunchedEffect(p) {
            vm.messages.tryEmit("These files are no longer in the folder. Nothing was sent to the trash.")
            onDone()
        }
        p.eligible.isEmpty() -> PhoneDeleteBlockedDialog(p.blocked, onDismiss = onDone)
        vm.textOnlyRemoval() || p.blocked.isNotEmpty() -> PhoneDeleteDialog(
            plan = p,
            onConfirm = { askAndroid(p.eligible) },
            onCancel = {
                vm.cancelPhoneDelete()
                onDone()
            },
        )
        else -> LaunchedEffect(p) { askAndroid(p.eligible) }
    }
}

/**
 * Shows Android's trash dialog for the view model's pending batch and passes back its answer.
 * Composed above the lock gate in MainActivity, so the app locking while the dialog is open does
 * not drop the result; the launcher re-registers under the same key after a rotation.
 */
@Composable
fun PhoneTrashHost(vm: AppViewModel) {
    val pending by vm.pendingTrash.collectAsStateWithLifecycle()
    // Saved copy of the exact URIs sent to Android: survives the process being recreated while
    // Android's dialog is open, when the view model starts again without the batch.
    var savedSubmitted by rememberSaveable { mutableStateOf<Array<String>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        vm.pendingTrashFinished(
            confirmed = result.resultCode == Activity.RESULT_OK,
            savedSubmitted = savedSubmitted?.toList(),
        )
        savedSubmitted = null
    }
    LaunchedEffect(pending) {
        if (pending?.launched != false) return@LaunchedEffect
        runCatching {
            val request = vm.startPendingTrash() ?: return@LaunchedEffect
            savedSubmitted = vm.pendingTrash.value?.submitted?.toTypedArray()
            launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }.onFailure {
            vm.pendingTrashFinished(confirmed = false, failure = it.message ?: it.javaClass.simpleName)
            savedSubmitted = null
        }
    }
}

/** DriveLift's own confirmation: names, count and total size, and what the trash means. */
@Composable
internal fun PhoneDeleteDialog(plan: PhoneDeletePlan, onConfirm: () -> Unit, onCancel: () -> Unit) =
    TrashConfirmDialog(
        files = plan.eligible.map { it.name to it.size },
        totalBytes = plan.totalBytes,
        blocked = plan.blocked.map { it.name to it.size },
        onConfirm = onConfirm,
        onCancel = onCancel,
    )

/**
 * DriveLift's own trash confirmation, shared by the Phone screen and the file browser: names, sizes,
 * count and total, and what the trash means. Used whenever Android would not show its own.
 */
@Composable
internal fun TrashConfirmDialog(
    files: List<Pair<String, Long>>,
    totalBytes: Long,
    blocked: List<Pair<String, Long>>,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    /**
     * Files Android's trash does not take (an APK, a ZIP, a document): they are deleted for good,
     * and the dialog says so plainly.
     */
    permanent: Boolean = false,
) {
    val context = LocalContext.current
    val count = files.size
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag(if (permanent) "phone-delete-permanent" else "phone-delete"),
        title = {
            Text(
                when {
                    permanent && count == 1 -> "Delete 1 file for good?"
                    permanent -> "Delete $count files for good?"
                    count == 1 -> "Move 1 file to this phone's trash?"
                    else -> "Move $count files to this phone's trash?"
                },
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (permanent) {
                        "Android's trash only takes photos, videos and audio, so these are deleted at once and can't be " +
                            "brought back. Nothing on Google Drive is changed. ${formatBytes(context, totalBytes)} in total."
                    } else {
                        "They leave this phone's folders. Android keeps trashed items for a limited time, usually 30 days, " +
                            "then deletes them for good. Nothing on Google Drive is changed. ${formatBytes(context, totalBytes)} in total."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                NamedSizes(files)
                if (blocked.isNotEmpty()) {
                    Text(
                        "Left out because they are part of a transfer. Finish or cancel them in Transfers first:",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = Tokens.Medium),
                    )
                    NamedSizes(blocked)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text(if (permanent) "Delete for good" else "Move to trash") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** Every selected file is part of a transfer: nothing can go to the trash yet. */
@Composable
internal fun PhoneDeleteBlockedDialog(blocked: List<MediaItem>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("phone-delete-blocked"),
        title = { Text(if (blocked.size == 1) "This file can't go to the trash yet" else "These files can't go to the trash yet") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "They are part of a transfer to Google Drive. Finish or cancel them in Transfers first.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                FileNames(blocked)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
    )
}

@Composable
internal fun FileNames(items: List<MediaItem>) = NamedSizes(items.map { it.name to it.size })

@Composable
internal fun NamedSizes(items: List<Pair<String, Long>>) {
    val context = LocalContext.current
    items.take(DELETE_NAMES_SHOWN).forEach { (name, size) ->
        Text(
            "$name  ·  ${formatBytes(context, size)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = Tokens.Tiny),
        )
    }
    if (items.size > DELETE_NAMES_SHOWN) {
        Text(
            "and ${items.size - DELETE_NAMES_SHOWN} more",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Tokens.Tiny),
        )
    }
}
