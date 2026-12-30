package com.drivelift.app.feature.savelink

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.drivelift.app.Graph
import com.drivelift.app.transfer.Backoff
import com.drivelift.app.transfer.StandstillWatch
import com.drivelift.app.transfer.Notifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

/** The server answered with something no retry will change (not found, not allowed). */
class PermanentSaveException(message: String) : Exception(message)

/**
 * Saves every queued link and shared file, one at a time, always at the largest original quality
 * (see [SaveLinkModel.candidates]). Recoverable errors, such as a dropped connection or a server
 * error, are retried with a growing wait and no attempt limit; a link that is not a picture or
 * video, or that the server refuses, fails once with a clear reason and can be retried by hand.
 */
class SaveLinkWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val graph = Graph.get(applicationContext)
    private val dao = graph.db.downloads()
    private val mediaSink = graph.saveSink(applicationContext)
    private val vaultSink = graph.vaultSaveSink(applicationContext)
    private val still = StandstillWatch()

    /** X, Instagram and Facebook saves go to the vault ([SaveVaultRule]); everything else to the media store. */
    private fun sinkFor(item: DownloadEntity): SaveSink = if (SaveVaultRule.toVault(item.source)) vaultSink else mediaSink

    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifications.savingForeground(applicationContext, "Saving to DriveLift", "Tap to follow the saves.", -1)

    override suspend fun doWork(): Result {
        runCatching { setForeground(getForegroundInfo()) }
        // Nothing is saving yet in this run, so any plain file left in the vault's incoming folder
        // is from a save that stopped part way.
        runCatching { vaultSink.clearLeftovers() }
        val backoff = Backoff()
        try {
            while (true) {
                val item = dao.nextPending() ?: break
                try {
                    save(item)
                    backoff.reset()
                } catch (e: CancellationException) {
                    // A cancel by the user is recorded in the row; anything else stops the worker.
                    if (dao.get(item.id)?.status == DownloadStatus.CANCELLED.name) continue
                    throw e
                } catch (e: PermanentSaveException) {
                    dao.setStatus(item.id, DownloadStatus.FAILED.name, e.message)
                } catch (e: Exception) {
                    if (dao.get(item.id)?.status == DownloadStatus.CANCELLED.name) continue
                    val message = describe(e)
                    dao.requeue(item.id, message)
                    Notifications.updateSaving(applicationContext, "Retrying shortly", message, -1)
                    // Nothing is being received while the retry waits, so the island and the
                    // list stop showing a live download first.
                    SaveProgress.state.value = SaveProgress.State()
                    delay(backoff.next())
                } finally {
                    // Each attempt ends here, saved, failed, cancelled or waiting to retry: its live
                    // figures must not carry over to the wait or to the next link.
                    SaveProgress.state.value = SaveProgress.State()
                }
            }
        } finally {
            SaveProgress.state.value = SaveProgress.State()
        }
        return Result.success()
    }

    private suspend fun save(item: DownloadEntity) {
        dao.markDownloading(item.id)
        // The island shows the save from its first moment. Reading an Instagram or Facebook post
        // takes several seconds before the first byte, and a short video then arrives in a second
        // or two, so publishing only from the byte loop left the island almost always empty
        // (owner report, 18 December 2026: "No video downloading visibility in the island").
        SaveProgress.state.value = SaveProgress.State(
            id = item.id,
            name = item.name.ifBlank { SaveLinkModel.displayHost(item.source) },
            reading = !SaveVaultRule.isSharedFileSource(item.source),
        )
        if (SaveVaultRule.isSharedFileSource(item.source)) saveCachedFile(item) else saveLink(item)
    }

    private suspend fun saveCachedFile(item: DownloadEntity) {
        val path = SaveVaultRule.sharedFilePath(item.source) ?: throw PermanentSaveException("The shared file is gone.")
        val file = File(path)
        if (!file.exists()) throw PermanentSaveException("The shared file is gone.")
        val kind = SaveLinkModel.mediaKindOf(item.mime)
            ?: throw PermanentSaveException("Only pictures and videos can be saved.")
        file.inputStream().use { input -> write(item, kind, item.mime, item.name, file.length(), input) }
        file.delete()
    }

    private suspend fun saveLink(item: DownloadEntity) {
        when (SaveLinkModel.classify(item.source)) {
            LinkKind.X_POST -> saveXPost(item)
            LinkKind.INSTAGRAM_POST -> saveInstagramPost(item)
            LinkKind.FACEBOOK_POST -> saveFacebookPost(item)
            else -> fetch(item, SaveLinkModel.candidates(item.source))
        }
    }

    /**
     * An X post link: reads it with the signed-in session when there is one, and with X's public
     * embed address when there is not. Saves the first picture or video in this row and queues any
     * others as rows of their own. Videos use the highest-bitrate mp4.
     */
    private suspend fun saveXPost(item: DownloadEntity) {
        val id = XModel.postId(item.source) ?: throw PermanentSaveException(XError.SITE_CHANGED.text)
        val cookies = graph.xSession.load()
        val source: XPostSource = if (cookies != null) {
            XApiSource(client, graph.xApiBase, cookies)
        } else {
            XEmbedSource(client, graph.xEmbedBase)
        }
        when (val result = source.resolve(id)) {
            is XResolution.Failed -> throw PermanentSaveException(result.message)
            is XResolution.Found -> {
                val rest = result.media.drop(1).map {
                    DownloadEntity(source = it.url, name = SaveLinkModel.fileNameFor(it.url, null), width = it.width, height = it.height)
                }
                if (rest.isNotEmpty()) dao.insertAll(rest)
                val first = result.media.first()
                if (first.width > 0 && first.height > 0) dao.setSize(item.id, first.width, first.height)
                fetch(item, SaveLinkModel.candidates(first.url))
            }
        }
    }

    /**
     * An Instagram post, reel or video link: read signed in when there is a session, and through
     * Instagram's public post query when there is not. Every picture of a carousel and every video
     * is saved at the largest size Instagram lists; the first in this row, the others as rows of
     * their own. Instagram's video files carry the sound.
     */
    private suspend fun saveInstagramPost(item: DownloadEntity) {
        val code = IgModel.shortcode(item.source)
            ?: withContext(Dispatchers.IO) { IgSource.resolveShareLink(client, item.source) }
            ?: throw PermanentSaveException(IgError.SITE_CHANGED.text + " (code share link)")
        val session = graph.igSession.load()
        val agent = session?.userAgent?.takeIf { it.isNotBlank() } ?: signInBrowserName()
        // First the way a browser sees the post: Instagram's own page, opened unseen (owner's phone
        // tests of preview.72 to 76: every query built by hand was turned away). Then those queries.
        val page = if (graph.igApiBase == IgPageReader.PAGE_ORIGIN) {
            IgPageReader(applicationContext).read(code, session, agent)
        } else null
        val result = (page as? IgPageReader.Outcome.Found)?.result ?: run {
            val source = IgSource(client, graph.igApiBase, session, graph.igAppApiBase, agent)
            when (val direct = withContext(Dispatchers.IO) { source.resolve(code) }) {
                is IgResolution.Failed -> {
                    val pageCode = (page as? IgPageReader.Outcome.Missed)?.code
                    direct.copy(code = listOfNotNull(pageCode, direct.code).joinToString(", ").ifEmpty { null })
                }
                is IgResolution.Found -> direct
            }
        }
        when (result) {
            is IgResolution.Failed -> throw PermanentSaveException(result.message)
            is IgResolution.Found -> {
                val rest = result.media.drop(1).map {
                    DownloadEntity(source = it.url, name = SaveLinkModel.fileNameFor(it.url, null), width = it.width, height = it.height)
                }
                if (rest.isNotEmpty()) dao.insertAll(rest)
                val first = result.media.first()
                if (first.width > 0 && first.height > 0) dao.setSize(item.id, first.width, first.height)
                fetch(item, listOf(first.url))
            }
        }
    }

    /**
     * For a sign-in saved without its browser name: the name the first sign-in way uses (this phone's
     * Chrome, see [configureSignInWebView]). A sign-in from preview.75 on keeps the exact name it used
     * ([IgCookies.userAgent], Codex review on PR #156). Null when the web view cannot say.
     */
    private fun signInBrowserName(): String? =
        runCatching { XWebUserAgent.build(android.webkit.WebSettings.getDefaultUserAgent(applicationContext)) }.getOrNull()

    /**
     * A Facebook post, reel, video or photo link: its page is read signed in when there is a
     * session and as a visitor when there is not. A video is saved as the HD file Facebook plays
     * (it carries the sound); a photo post saves every large picture, the first in this row and
     * the others as rows of their own.
     *
     * First the way a browser sees the post: Facebook's own page, opened unseen (owner's preview.80
     * test, 16 December 2026: read outside a browser, a signed-in post page had no video or photo).
     * Then the page as read outside a browser, as before.
     */
    private suspend fun saveFacebookPost(item: DownloadEntity) {
        val session = graph.fbSession.load()
        val page = if (graph.fbApiBase == FbPageReader.PAGE_ORIGIN) {
            FbPageReader(applicationContext).read(item.source, session)
        } else null
        val result = (page as? FbPageReader.Outcome.Found)?.result ?: run {
            val source = FbSource(client, graph.fbApiBase, session)
            when (val direct = withContext(Dispatchers.IO) { source.resolve(item.source) }) {
                is FbResolution.Failed -> {
                    val missed = page as? FbPageReader.Outcome.Missed
                    // Facebook sent its own page to log-in: the sign-in no longer works, whatever the second read said.
                    val error = if (missed?.login == true && session != null && direct.error == FbError.SITE_CHANGED) {
                        FbError.SESSION_EXPIRED
                    } else direct.error
                    FbResolution.Failed(error, listOfNotNull(missed?.code, direct.code).joinToString(", ").ifEmpty { null })
                }
                is FbResolution.Found -> direct
            }
        }
        when (result) {
            is FbResolution.Failed -> throw PermanentSaveException(result.message)
            is FbResolution.Found -> {
                val rest = result.media.drop(1).map {
                    DownloadEntity(source = it.url, name = SaveLinkModel.fileNameFor(it.url, null), width = it.width, height = it.height)
                }
                if (rest.isNotEmpty()) dao.insertAll(rest)
                val first = result.media.first()
                if (first.width > 0 && first.height > 0) dao.setSize(item.id, first.width, first.height)
                fetch(item, listOf(first.url))
            }
        }
    }

    private suspend fun fetch(item: DownloadEntity, candidates: List<String>) {
        var lastCode = 0
        for ((index, address) in candidates.withIndex()) {
            val request = Request.Builder().url(address).header("User-Agent", XApiSource.USER_AGENT).build()
            val saved = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    lastCode = response.code
                    if (index == candidates.lastIndex) throw httpFailure(response.code)
                    return@use false
                }
                val body = response.body ?: throw IOException("The site sent nothing.")
                val reported = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase(Locale.ROOT)
                val mime = resolveMime(reported, address)
                val kind = SaveLinkModel.mediaKindOf(mime)
                    ?: throw PermanentSaveException(
                        "This link leads to a web page or another kind of file, not a picture or video" +
                            (reported?.let { " (type $it)" } ?: "") + ".",
                    )
                val name = SaveLinkModel.fileNameFor(address, mime)
                write(item, kind, mime ?: "", name, body.contentLength(), body.byteStream())
                true
            }
            if (saved) return
        }
        throw httpFailure(lastCode)
    }

    private fun resolveMime(reported: String?, address: String): String? {
        if (reported != null && SaveLinkModel.mediaKindOf(reported) != null) return reported
        val generic = reported == null || reported == "application/octet-stream" || reported == "binary/octet-stream"
        if (!generic) return reported
        val extension = address.substringBefore('?').substringAfterLast('.').lowercase(Locale.ROOT)
        return when (SaveLinkModel.classify(address)) {
            LinkKind.IMAGE -> "image/" + (if (extension == "jpg") "jpeg" else extension)
            LinkKind.VIDEO -> "video/" + (if (extension == "mov") "quicktime" else extension)
            else -> reported
        }
    }

    private suspend fun write(
        item: DownloadEntity,
        kind: MediaKind,
        mime: String,
        name: String,
        total: Long,
        input: InputStream,
    ) {
        dao.setDetails(item.id, mime, name, total)
        val sink = sinkFor(item)
        val folder = sink.folderLabel(kind)
        val target = sink.create(kind, name, mime)
            ?: throw PermanentSaveException("Android would not create the file in $folder. Check that the phone has free storage.")
        var written = 0L
        // Speed is measured over the last few seconds, so it follows the real rate without jumping
        // with every short pause on a weak connection.
        var reportedAt = SystemClock.elapsedRealtime()
        val meter = DownloadSpeedMeter().apply { start(reportedAt) }
        var speed = 0L
        // The figures show as soon as the file opens, not only after the first report interval.
        fun tell(state: SaveProgress.State) {
            SaveProgress.state.value = state
            still.moved { SaveProgress.tellStill(state) }
        }
        tell(SaveProgress.State(item.id, name, 0L, total, 0L, -1L, folder))
        try {
            val out = target.open() ?: throw IOException("Android would not open the new file.")
            out.use { stream ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val read = withContext(Dispatchers.IO) { input.read(buffer) }
                    if (read < 0) break
                    stream.write(buffer, 0, read)
                    written += read
                    val now = SystemClock.elapsedRealtime()
                    if (now - reportedAt >= REPORT_MS) {
                        speed = meter.update(now, written)
                        reportedAt = now
                        if (dao.get(item.id)?.status == DownloadStatus.CANCELLED.name) {
                            throw CancellationException("Cancelled by the user")
                        }
                        dao.setBytes(item.id, written)
                        val left = DownloadSpeedMeter.secondsLeft(total, written, speed)
                        tell(SaveProgress.State(item.id, name, written, total, speed, left, folder))
                        val percent = if (total > 0) (written * 100 / total).toInt() else -1
                        Notifications.updateSaving(
                            applicationContext,
                            "Saving $name",
                            progressLine(written, total, speed, left, folder),
                            percent,
                        )
                    }
                }
            }
            if (written == 0L) throw IOException("The site sent an empty file.")
            if (total > 0 && written != total) {
                throw IOException("The download stopped after ${formatMb(written)} of ${formatMb(total)}.")
            }
            // For the vault this encrypts the file and checks the encrypted copy, which can take a moment.
            withContext(Dispatchers.IO) { target.finish() }
            dao.markSaved(item.id, target.uri, written)
            SaveProgress.lastSaved = SaveProgress.Saved(item.id, written)
        } catch (e: Throwable) {
            target.discard()
            throw e
        } finally {
            still.stop()
        }
    }

    private fun httpFailure(code: Int): Exception = when (code) {
        401, 403 -> PermanentSaveException("The site refused the download ($code). The file may need a sign-in.")
        404, 410 -> PermanentSaveException("The file is not there any more ($code).")
        400, 451 -> PermanentSaveException("The site will not give this file to the app ($code).")
        else -> IOException("The site answered $code.")
    }

    private fun describe(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "No connection to the site."
        is java.net.SocketTimeoutException -> "The site took too long to answer."
        else -> e.message?.takeIf { it.isNotBlank() } ?: "The download was interrupted."
    }

    private companion object {
        const val BUFFER = 64 * 1024
        const val REPORT_MS = 400L
        val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        fun formatMb(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)

        /** The line under a saving file: size, speed, time left and where it goes. */
        fun progressLine(written: Long, total: Long, speed: Long, left: Long, folder: String): String {
            val size = if (total > 0) "${formatMb(written)} of ${formatMb(total)}" else formatMb(written)
            val rate = if (speed > 0) ", ${formatMb(speed)} a second" else ""
            val eta = if (left >= 0) ", ${timeText(left)} left" else ""
            return "$size$rate$eta. Saving to $folder"
        }

        fun timeText(seconds: Long): String = when {
            seconds < 60 -> "$seconds s"
            seconds < 3600 -> "${seconds / 60} min ${seconds % 60} s"
            else -> "${seconds / 3600} h ${(seconds % 3600) / 60} min"
        }
    }
}
