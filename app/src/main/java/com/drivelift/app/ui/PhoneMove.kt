package com.drivelift.app.ui

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Asks Android for write consent when a phone move includes files DriveLift does not own.
 * Lives outside the lock gate, like PhoneRenameHost, so locking keeps the result handler,
 * and acknowledges finished move runs even after the user leaves the source folder.
 */
@Composable
fun PhoneMoveHost(vm: AppViewModel) {
    val pending by vm.pendingPhoneMove.collectAsStateWithLifecycle()
    val phoneMoveRun by vm.phoneMoveRun.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        vm.pendingPhoneMoveFinished(confirmed = result.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(phoneMoveRun?.outcome) {
        if (phoneMoveRun?.outcome != null) vm.phoneMoveApplied()
    }
    LaunchedEffect(pending) {
        if (pending?.launched != false) return@LaunchedEffect
        runCatching {
            val request = vm.startPendingPhoneMove() ?: return@LaunchedEffect
            launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        }.onFailure {
            vm.pendingPhoneMoveFinished(confirmed = false, failure = it.message ?: it.javaClass.simpleName)
        }
    }
}
