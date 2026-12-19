package com.drivelift.app.feature.googlephotos

import android.accounts.Account
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.drivelift.app.Graph
import com.drivelift.app.transfer.Notifications
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Google Photos access for the picker, through Google Identity Services like Drive ([com.drivelift.app.drive.DriveAuth]):
 * the request is matched to the OAuth client registered for this package and signing key, and pinned to the
 * connected Drive account when there is one.
 */
object GooglePhotosAuth {
    private fun request(email: String?): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(PhotosPickerApi.SCOPE)))
            .apply { if (!email.isNullOrBlank()) setAccount(Account(email, GoogleAuthUtil.GOOGLE_ACCOUNT_TYPE)) }
            .build()

    suspend fun authorize(context: Context): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(request(Graph.get(context).prefs.accountEmail)).await()

    suspend fun tokenOrNull(context: Context): String? {
        val result = authorize(context)
        return if (result.hasResolution()) null else result.accessToken
    }

    fun tokenFromConsent(context: Context, data: Intent?): String? =
        runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data).accessToken }.getOrNull()

    suspend fun invalidate(context: Context, token: String) = withContext(Dispatchers.IO) {
        runCatching { GoogleAuthUtil.clearToken(context, token) }
        Unit
    }
}

/** Runs one Google Photos import in the background, so it carries on while the person is on Google's picking page. */
class GooglePhotosImportWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifications.photosForeground(applicationContext, "Waiting for your picks")

    override suspend fun doWork(): Result {
        val session = inputData.getString(KEY_SESSION) ?: return Result.failure()
        runCatching { setForeground(getForegroundInfo()) }
        val context = applicationContext
        val importer = GooglePhotosImporter(
            api = PhotosPickerApi(client),
            token = { runCatching { GooglePhotosAuth.tokenOrNull(context) }.getOrNull() },
            invalidate = { GooglePhotosAuth.invalidate(context, it) },
            ids = ImportedIdStore(File(context.noBackupFilesDir, "google-photos-imported.txt")),
            sink = MediaStorePhotosSink(context.contentResolver),
        )
        val lastTry = runAttemptCount >= MAX_RETRIES
        val result = importer.run(
            sessionId = session,
            pollMs = inputData.getLong(KEY_POLL, 5_000L),
            timeoutMs = inputData.getLong(KEY_TIMEOUT, 30 * 60_000L).coerceAtMost(60 * 60_000L),
            onProgress = { line ->
                GooglePhotosStatus.set(context, line)
                Notifications.updatePhotos(context, line)
            },
            lastTry = lastTry,
        )
        GooglePhotosStatus.set(context, GooglePhotosStatus.lineAfter(result))
        // Picks that met no connection or a busy server are tried again later, with WorkManager's
        // growing wait; the picking session is kept until then, and saved picks are not saved twice.
        return if (result.waiting > 0 && !lastTry) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK = "google-photos-import"
        private const val KEY_SESSION = "session"
        private const val KEY_POLL = "poll"
        private const val KEY_TIMEOUT = "timeout"

        /** Later tries for picks that met a passing problem; the last one gives up on them. */
        const val MAX_RETRIES = 5

        val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        /** Starts watching a new picking session; a newer pick replaces one still waiting. */
        fun start(context: Context, session: PickerSession) {
            val request = OneTimeWorkRequestBuilder<GooglePhotosImportWorker>()
                .setInputData(
                    workDataOf(
                        KEY_SESSION to session.id,
                        KEY_POLL to session.pollIntervalMs,
                        KEY_TIMEOUT to session.timeoutMs,
                    ),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
