package com.drivelift.app.ui

import android.app.Activity
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.transfer.LiveProgress
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val REMOVE_BATCH = 200

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransfersScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val transfers by vm.transfers.collectAsStateWithLifecycle()
    val counts by vm.counts.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val paused by vm.prefs.paused.collectAsStateWithLifecycle()
    val heatHold by vm.prefs.heatHold.collectAsStateWithLifecycle()
    // Read here only for the status line; the switch itself lives in Settings.
    val wifiOnly by vm.prefs.wifiOnly.collectAsStateWithLifecycle()
    val mobileOnce by vm.prefs.mobileOnce.collectAsStateWithLifecycle()
    val autoRemove by vm.prefs.autoRemove.collectAsStateWithLifecycle()
    // When "Auto-remove verified files" is on, AutoRemoveRunner removes batches without this prompt.
    val autoRemoveVerified by vm.prefs.autoRemoveVerified.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()

    fun count(s: TransferStatus) = counts[s.name]?.count ?: 0
    fun bytes(s: TransferStatus) = counts[s.name]?.bytes ?: 0L

    val pending = count(TransferStatus.QUEUED) + count(TransferStatus.UPLOADING)
    val uploaded = count(TransferStatus.UPLOADED)
    val verified = count(TransferStatus.VERIFIED)
    val removed = count(TransferStatus.REMOVED)
    val saved = count(TransferStatus.SAVED)
    val failed = count(TransferStatus.FAILED)
    val tracked = pending + uploaded + verified + removed + saved
    val settledBytes = bytes(TransferStatus.UPLOADED) + bytes(TransferStatus.VERIFIED) + bytes(TransferStatus.REMOVED) + bytes(TransferStatus.SAVED)
    val totalBytes = settledBytes + bytes(TransferStatus.QUEUED) + bytes(TransferStatus.UPLOADING)
    val uploading = live.phase == LiveProgress.Phase.UPLOADING || live.phase == LiveProgress.Phase.DOWNLOADING
    // The gauge used to add live.sent on top of the settled bytes. Once a file was marked uploaded
    // its bytes were in both until the next file started (the arc jumped ahead, then fell back), and
    // a verify publishing in between dropped the file in flight (the arc fell, then jumped). Keep the
    // last upload seen and count it only while that file is still uploading.
    var lastUpload by remember { mutableStateOf<LiveProgress.State?>(null) }
    LaunchedEffect(live) {
        if (live.phase == LiveProgress.Phase.UPLOADING || live.phase == LiveProgress.Phase.DOWNLOADING) {
            lastUpload = live
        }
    }
    val upload = lastUpload
    val uploadStillRunning = upload != null && (
        transfers.firstOrNull { it.id == upload.itemId }?.let { it.status == TransferStatus.UPLOADING.name }
            ?: (count(TransferStatus.UPLOADING) > 0)
        )
    val doneBytes = transferDoneBytes(settledBytes, totalBytes, upload, uploadStillRunning)
    val fraction = if (totalBytes > 0) doneBytes.toFloat() / totalBytes else 0f
    // Inner arc: the file being uploaded or checked right now.
    val fileFraction = live.takeIf {
        (it.phase == LiveProgress.Phase.UPLOADING || it.phase == LiveProgress.Phase.DOWNLOADING || it.phase == LiveProgress.Phase.VERIFYING) && it.total > 0
    }?.let { (it.sent.toFloat() / it.total).coerceIn(0f, 1f) }
    val idle = live.phase == LiveProgress.Phase.IDLE && pending == 0 && uploaded == 0

    val now by produceState(System.currentTimeMillis(), live.phase) {
        value = System.currentTimeMillis()
        while (live.phase == LiveProgress.Phase.RETRY_WAIT) {
            delay(1000)
            value = System.currentTimeMillis()
        }
    }

    // Removal from the phone always needs the user's confirmation: Android's dialog, or
    // DriveLift's text-only list when Media management is granted. Each open request is saved with
    // the screen, so an answer that arrives after a rotation ends exactly that request and counts
    // exactly its files (issue #36).
    var openRequest by rememberSaveable(stateSaver = PendingRemoval.Saver) { mutableStateOf<PendingRemoval?>(null) }
    // Set while DriveLift's text-only confirmation is open (Media management granted).
    var textOnlyBatch by rememberSaveable(stateSaver = PendingRemoval.Saver) { mutableStateOf<PendingRemoval?>(null) }
    var removeRequest by remember { mutableIntStateOf(0) }
    var lastAutoPrompt by rememberSaveable { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()
    val removeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val request = openRequest
        openRequest = null
        if (request == null) return@rememberLauncherForActivityResult
        if (result.resultCode == Activity.RESULT_OK) {
            vm.confirmRemoved(request.items.map { it.uri })
            lastAutoPrompt = -1
        }
        // Android has answered: this request's Drive copies may be trashed again.
        vm.removalFinished(request.id)
    }
    fun askAndroid(request: PendingRemoval, failure: String) {
        openRequest = request
        runCatching {
            val delete = MediaStore.createDeleteRequest(context.contentResolver, request.items.map { Uri.parse(it.uri) })
            removeLauncher.launch(IntentSenderRequest.Builder(delete.intentSender).build())
        }.onFailure {
            openRequest = null
            vm.removalFinished(request.id)
            vm.messages.tryEmit("$failure: ${it.message}")
        }
    }
    LaunchedEffect(removeRequest) {
        if (removeRequest == 0 || openRequest != null || textOnlyBatch != null) return@LaunchedEffect
        var opened: Long? = null
        var handedOn = false
        try {
            // Every file is checked against Google Drive again just now (issue #2).
            val batch = vm.prepareRemoval(REMOVE_BATCH)
            if (batch.uris.isEmpty()) return@LaunchedEffect
            opened = batch.id
            // Removal is limited to exactly the files the confirmation lists.
            val items = vm.describeForRemoval(batch.uris)
            if (items.isEmpty()) return@LaunchedEffect
            val request = PendingRemoval(batch.id, items)
            handedOn = true
            if (vm.textOnlyRemoval()) {
                // DriveLift asks first, in text; Android then completes the request without a preview.
                textOnlyBatch = request
            } else {
                askAndroid(request, "Android could not open the removal prompt")
            }
        } finally {
            // Cancelled while checking, or nothing left to show: release this request only.
            if (!handedOn) opened?.let { vm.removalFinished(it) }
        }
    }
    // Leaving the screen with DriveLift's list still open (not a rotation, which keeps the list)
    // ends that request, so its files are not held back from the next one (issue #36).
    val activity = context.hostActivity()
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if (activity?.isChangingConfigurations != true) textOnlyBatch?.let { vm.removalFinished(it.id) }
        }
    }
    textOnlyBatch?.let { request ->
        TextOnlyRemovalDialog(
            items = request.items,
            onRemove = {
                textOnlyBatch = null
                // Started at once, so the request is always released below even if the screen goes
                // away before this runs.
                scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    var handedOn = false
                    try {
                        // The list may have been open a while: check the copies once more right before
                        // Android is asked, and remove only files that still match (issue #2).
                        val still = vm.recheckBeforeRemoval(request.items.map { it.uri }).toSet()
                        val items = request.items.filter { it.uri in still }
                        if (items.isNotEmpty()) {
                            handedOn = true
                            askAndroid(PendingRemoval(request.id, items), "Android could not remove the files")
                        }
                    } finally {
                        // Nothing left to remove, or the screen left during this check (a rotation or
                        // another tab): the request ends now, not after the stale timeout (issue #36).
                        if (!handedOn) vm.removalFinished(request.id)
                    }
                }
            },
            onCancel = {
                textOnlyBatch = null
                vm.removalFinished(request.id)
            },
        )
    }
    LaunchedEffect(idle, verified, autoRemove, autoRemoveVerified) {
        if (!autoRemoveVerified && autoRemove && idle && verified > 0 && verified != lastAutoPrompt) {
            lastAutoPrompt = verified
            removeRequest++
        }
    }

    if (tracked + failed + count(TransferStatus.CANCELLED) == 0) {
        Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = Tokens.Section),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Nothing in transit", style = MaterialTheme.typography.displaySmall)
            Text(
                "Open a folder on the Phone tab, select photos or videos, and choose where they go in Drive. Progress shows up here.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Medium).widthIn(max = Tokens.ReadableWidth),
            )
        }
        }
        return
    }

    val status: String = when {
        live.phase == LiveProgress.Phase.UPLOADING -> "Uploading ${live.name}"
        live.phase == LiveProgress.Phase.DOWNLOADING -> "Saving ${live.name} to phone"
        live.phase == LiveProgress.Phase.VERIFYING -> "Verifying ${live.name} against its Drive copy"
        live.phase == LiveProgress.Phase.RETRY_WAIT -> {
            val seconds = ((live.retryAtMs - now) / 1000).coerceAtLeast(0)
            "${live.message ?: "Something went wrong"}. Trying again in ${seconds}s."
        }
        paused && pending + uploaded > 0 -> "Paused by you."
        heatHold && pending + uploaded > 0 -> "Cooling down. It goes on below 38 °C."
        pending + uploaded > 0 && !online -> "Waiting for a connection. This resumes on its own."
        pending + uploaded > 0 && wifiOnly && !mobileOnce -> "Waiting for Wi-Fi."
        pending > 0 -> "Starting"
        uploaded > 0 -> "Waiting to verify"
        verified > 0 -> "All uploads verified. Safe to remove from this phone."
        saved > 0 && removed == 0 -> "Done. Saved to this phone. Drive copies stayed untouched."
        else -> "Done. Everything was moved and removed from this phone."
    }

    val listState = rememberPersistentLazyListState(vm.scrollPositions, "tab:transfers:root")
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("transfers-list")) {
        item(key = "lead") {
            // The gear sits in the empty top corner beside the gauge, so moving the preferences
            // out adds no height and the rest of Transfers keeps its place.
            Box(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(start = Tokens.Edge, end = Tokens.Edge, top = Tokens.Header)) {
                val heroStatus = when {
                    live.phase == LiveProgress.Phase.RETRY_WAIT -> LightFillStatus.WAITING
                    paused && pending + uploaded > 0 -> LightFillStatus.PAUSED
                    heatHold && pending + uploaded > 0 -> LightFillStatus.WAITING
                    pending + uploaded > 0 && (!online || (wifiOnly && !mobileOnce)) -> LightFillStatus.WAITING
                    failed > 0 && pending + uploaded == 0 -> LightFillStatus.FAILED
                    idle -> LightFillStatus.DONE
                    else -> LightFillStatus.RUNNING
                }
                LightFillCard(
                    fraction = fraction,
                    label = "${(fraction * 100).toInt()}%",
                    status = heroStatus,
                    level = GlassLevel.Hero,
                    modifier = Modifier.testTag(if (fileFraction != null) "progress-gauge-split" else "progress-gauge"),
                    fileFraction = fileFraction,
                    active = fileFraction != null && !paused && !heatHold && heroStatus == LightFillStatus.RUNNING,
                )
                Text(
                    status,
                    modifier = Modifier.padding(top = Tokens.Medium),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (live.phase == LiveProgress.Phase.RETRY_WAIT) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
                val detail = buildString {
                    append("${formatBytes(context, doneBytes)} of ${formatBytes(context, totalBytes)}")
                    if (uploading && live.bytesPerSec > 0) {
                        append("  ·  ${formatBytes(context, live.bytesPerSec)}/s")
                        // The eased whole-run speed keeps the time left steady (owner report,
                        // 19 December 2026: it read 3, 19, 44, 20, then 2 minutes inside a minute).
                        val rate = live.batchBytesPerSec.takeIf { it > 0 } ?: live.bytesPerSec
                        append("  ·  ${formatEta((totalBytes - doneBytes) / rate)} left")
                    }
                }
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Tokens.Small),
                )
                GlassPanel(Modifier.fillMaxWidth().padding(top = Tokens.Gutter)) {
                FlowRow(
                    modifier = Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Section),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    Stat("Waiting", pending)
                    Stat("To verify", uploaded)
                    Stat("Verified", verified)
                    Stat("Removed", removed)
                    if (saved > 0) Stat("Saved", saved)
                    if (failed > 0) Stat("Failed", failed)
                }
                }
            }
            }
        }

        if (verified > 0) {
            item(key = "remove") {
                Column(Modifier.padding(horizontal = Tokens.Edge).padding(top = Tokens.Edge)) {
                    Button(
                        onClick = { removeRequest++ },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(Tokens.IconSmall))
                        Spacer(Modifier.width(Tokens.Small))
                        Text(
                            if (verified == 1) "Remove 1 verified file from phone"
                            else "Remove $verified verified files from phone"
                        )
                    }
                    Text(
                        if (vm.textOnlyRemoval()) {
                            "Only files whose Drive copy matched byte for byte are included. DriveLift lists them for you to confirm."
                        } else {
                            "Only files whose Drive copy matched byte for byte are included. Android asks you to confirm."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Tokens.Snug),
                    )
                }
            }
        }

        item(key = "controls") {
            Column(Modifier.padding(horizontal = Tokens.Edge).padding(top = Tokens.Gutter)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    if (pending + uploaded > 0) {
                        if (paused || heatHold) OutlinedButton(onClick = vm::resume) { Text("Resume") }
                        // While it cools down it would go on by itself, so that can be stopped as well.
                        if (!paused) OutlinedButton(onClick = vm::pause) { Text("Pause") }
                    }
                    if (failed > 0) OutlinedButton(onClick = vm::retryFailed) { Text("Retry failed") }
                    if (pending > 0) TextButton(onClick = vm::cancelAllPending) { Text("Cancel waiting") }
                    if (removed + saved + failed + count(TransferStatus.CANCELLED) > 0) {
                        TextButton(onClick = vm::clearFinished) { Text("Clear finished") }
                    }
                }
            }
        }

        item(key = "heading") {
            Text(
                if (tracked > transfers.size) "Files (first ${transfers.size})" else "Files",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = Tokens.Edge, top = Tokens.Edge, bottom = Tokens.Tiny),
            )
        }
        items(transfers, key = { it.id }) { item ->
            TransferRow(
                item = item,
                live = live.takeIf { it.itemId == item.id },
                onCancel = { vm.cancel(item.id) },
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: Int) {
    Column {
        Text("$value", style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TransferRow(item: TransferEntity, live: LiveProgress.State?, onCancel: () -> Unit) {
    val context = LocalContext.current
    val status = runCatching { TransferStatus.valueOf(item.status) }.getOrDefault(TransferStatus.QUEUED)
    val isSave = com.drivelift.app.transfer.DriveSaveToPhone.isSave(item.mediaUri)
    val icon: ImageVector
    val label: String
    var tint = MaterialTheme.colorScheme.onSurfaceVariant
    when (status) {
        TransferStatus.QUEUED -> { icon = Icons.Outlined.Schedule; label = if (isSave) "Waiting to save" else "Waiting" }
        TransferStatus.UPLOADING -> {
            icon = if (isSave) Icons.Outlined.Download else Icons.Outlined.CloudUpload
            label = if (isSave) "Saving to ${item.destLabel}" else "Uploading"
            tint = MaterialTheme.colorScheme.primary
        }
        TransferStatus.UPLOADED -> { icon = Icons.Outlined.CloudDone; label = "Uploaded, waiting to verify" }
        TransferStatus.VERIFIED -> { icon = Icons.Outlined.CheckCircle; label = "Verified in Drive"; tint = MaterialTheme.colorScheme.primary }
        TransferStatus.REMOVED -> { icon = Icons.Outlined.CheckCircle; label = "In Drive, removed from phone" }
        TransferStatus.SAVED -> { icon = Icons.Outlined.CheckCircle; label = "Saved"; tint = GlassPalette.SuccessGreen }
        TransferStatus.FAILED -> { icon = Icons.Outlined.ErrorOutline; label = "Needs attention"; tint = MaterialTheme.colorScheme.error }
        TransferStatus.CANCELLED -> { icon = Icons.Outlined.Close; label = "Cancelled" }
    }
    val active = status == TransferStatus.QUEUED || status == TransferStatus.UPLOADING

    GlassPanel(Modifier.fillMaxWidth().padding(horizontal = Tokens.Edge, vertical = Tokens.Tiny)) {
    Row(
        Modifier.fillMaxWidth().padding(start = Tokens.Gutter, end = Tokens.Tiny, top = Tokens.Medium, bottom = Tokens.Medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(Tokens.Icon))
        Column(Modifier.weight(1f).padding(start = Tokens.Gutter, end = Tokens.Small)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val progress = live?.takeIf { it.total > 0 && it.phase != LiveProgress.Phase.RETRY_WAIT }
            Text(
                buildString {
                    append(if (live?.phase == LiveProgress.Phase.VERIFYING) "Verifying" else label)
                    append("  ·  ")
                    if (progress != null) append("${formatBytes(context, progress.sent)} of ")
                    append(formatBytes(context, item.size))
                    append("  ·  ${item.destLabel}")
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (progress != null) {
                val rowStatus = when {
                    status == TransferStatus.FAILED -> LightFillStatus.FAILED
                    live?.phase == LiveProgress.Phase.RETRY_WAIT -> LightFillStatus.WAITING
                    status == TransferStatus.VERIFIED || status == TransferStatus.REMOVED || status == TransferStatus.SAVED -> LightFillStatus.DONE
                    else -> LightFillStatus.RUNNING
                }
                LightFillBar(
                    fraction = (progress.sent.toFloat() / progress.total).coerceIn(0f, 1f),
                    status = rowStatus,
                    modifier = Modifier.fillMaxWidth().padding(top = Tokens.Snug),
                )
            }
            val problem = item.lastError
            if (problem != null && (active || status == TransferStatus.FAILED)) {
                Text(
                    if (active) "$problem. Retry ${item.attempts}, still trying." else problem,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (active) {
            IconButton(onClick = onCancel) {
                Icon(Icons.Outlined.Close, contentDescription = "Cancel ${item.name}")
            }
        }
    }
    }
}

private tailrec fun android.content.Context.hostActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.hostActivity()
    else -> null
}

/**
 * Bytes done for the Transfers gauge: everything settled, plus the part of the file in flight while
 * that file is still uploading. Never more than the batch total.
 */
internal fun transferDoneBytes(
    settledBytes: Long,
    totalBytes: Long,
    lastUpload: LiveProgress.State?,
    uploadStillRunning: Boolean,
): Long {
    val partial = if (lastUpload != null && uploadStillRunning) {
        lastUpload.sent.coerceIn(0L, lastUpload.total.coerceAtLeast(0L))
    } else 0L
    return (settledBytes + partial).coerceAtMost(totalBytes).coerceAtLeast(0L)
}
