package com.drivelift.app.feature.googlephotos

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What the Google Photos tile does: asks for Google Photos picking access once, starts a picking session,
 * opens Google's picking page in a Chrome tab on top of DriveLift (not the Google Photos app), and starts the
 * background import that saves the picks into DriveLift's Google Photos folder.
 */
@Composable
fun rememberGooglePhotosPicker(): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val token = GooglePhotosAuth.tokenFromConsent(context, result.data)
        if (token == null) {
            GooglePhotosStatus.set(context, "Google Photos access was not given")
        } else {
            scope.startPicking(context, token)
        }
    }
    return remember(context, scope) {
        {
            scope.launch {
                GooglePhotosStatus.set(context, "Opening Google's picker")
                val result = runCatching { GooglePhotosAuth.authorize(context) }.getOrElse {
                    fail(context, "Google sign-in is not available on this phone (${it.javaClass.simpleName}).")
                    return@launch
                }
                val pending = result.pendingIntent
                if (result.hasResolution() && pending != null) {
                    consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                } else {
                    val token = result.accessToken
                    if (token == null) fail(context, "Google did not give access to Google Photos.") else startPicking(context, token)
                }
            }
        }
    }
}

private fun CoroutineScope.startPicking(context: Context, token: String) {
    launch {
        val session = try {
            withContext(Dispatchers.IO) { PhotosPickerApi(GooglePhotosImportWorker.client).createSession(token) }
        } catch (e: PhotosAuthException) {
            GooglePhotosAuth.invalidate(context, token)
            fail(context, "Google asked to sign in again. Tap Google Photos once more.")
            return@launch
        } catch (e: Exception) {
            fail(context, e.message ?: "Google Photos could not start picking.")
            return@launch
        }
        if (session.id.isBlank() || session.pickerUri.isBlank()) {
            fail(context, "Google Photos sent no picking page.")
            return@launch
        }
        GooglePhotosImportWorker.start(context, session)
        // "/autoclose" makes Google's page close itself once the person taps Done.
        val page = Uri.parse(session.pickerUri.trimEnd('/') + "/autoclose")
        runCatching { CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, page) }
            .onFailure { fail(context, "No browser could open Google's picker.") }
    }
}

private fun fail(context: Context, line: String) {
    GooglePhotosStatus.set(context, line)
    Toast.makeText(context, line, Toast.LENGTH_LONG).show()
}
