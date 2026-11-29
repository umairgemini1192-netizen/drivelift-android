package com.drivelift.app.feature.savelink

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.drivelift.app.Graph
import com.drivelift.app.transfer.Backoff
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
    private val sink = graph.saveSink(applicationContext)

    override suspend fun getForegroundInfo(): ForegroundInfo =
        Notifications.savingForeground(applicationContext, "Saving to DriveLift", "", -1)

    override suspend fun doWork(): Result {
        runCatching { setForeground(getForegroundInfo()) }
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
                    delay(backoff.next())
                }
            }
        } finally {
            SaveProgress.state.value = SaveProgress.State()
        }
        return Result.success()
    }

    private suspend fun save(item: DownloadEntity) {
        dao.markDownloading(item.id)
        if (item.source.startsWith("file:")) saveCachedFile(item) else saveLink(item)
    }

    private suspend fun saveCachedFile(item: DownloadEntity) {
        val path = Uri.parse(item.source).path ?: throw PermanentSaveException("The shared file is gone.")
        val file = File(path)
        if (!file.exists()) throw PermanentSaveException("The shared file is gone.")
        val kind = SaveLinkModel.mediaKindOf(item.mime)
            ?: throw PermanentSaveException("Only pictures and videos can be saved.")
        file.inputStream().use { input -> write(item, kind, item.mime, item.name, file.length(), input) }
        file.delete()
    }

    private suspend fun saveLink(item: DownloadEntity) {
        if (SaveLinkModel.classify(item.source) == LinkKind.X_POST) saveXPost(item)
        else fetch(item, SaveLinkModel.candidates(item.source))
    }

    /**
     * An X post link: asks X's public embed address for the post, saves the first picture or video
     * in this row, and queues any others as rows of their own. Videos use the highest-bitrate mp4.
     */
    private suspend fun saveXPost(item: DownloadEntity) {
        val id = XModel.postId(item.source) ?: throw PermanentSaveException(XError.SITE_CHANGED.text)
        val request = Request.Builder()
            .url("${graph.xEmbedBase}/tweet-result?id=$id&token=a")
            .header("User-Agent", USER_AGENT)
            .build()
        val body = client.newCall(request).execute().use { response ->
            when {
                response.code == 404 -> throw PermanentSaveException(XError.POST_NOT_AVAILABLE.text)
                response.code == 429 || response.code >= 500 -> throw IOException("X answered ${response.code}.")
                !response.isSuccessful -> throw PermanentSaveException(XError.SITE_CHANGED.text)
                else -> response.body?.string() ?: throw IOException("X sent nothing.")
            }
        }
        when (val result = XModel.parse(body)) {
            is XResolution.Failed -> throw PermanentSaveException(result.error.text)
            is XResolution.Found -> {
                val rest = result.media.drop(1).map { DownloadEntity(source = it.url, name = SaveLinkModel.fileNameFor(it.url, null)) }
                if (rest.isNotEmpty()) dao.insertAll(rest)
                fetch(item, SaveLinkModel.candidates(result.media.first().url))
            }
        }
    }

    private suspend fun fetch(item: DownloadEntity, candidates: List<String>) {
        var lastCode = 0
        for ((index, address) in candidates.withIndex()) {
            val request = Request.Builder().url(address).header("User-Agent", USER_AGENT).build()
            val saved = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    lastCode = response.code
                    if (index == candidates.lastIndex) throw httpFailure(response.code)
                    return@use false
                }
                val body = response.body ?: throw IOException("The server sent nothing.")
                val reported = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase(Locale.ROOT)
                val mime = resolveMime(reported, address)
                val kind = SaveLinkModel.mediaKindOf(mime)
                    ?: throw PermanentSaveException(
                        "This link is a web page or another kind of file, not a picture or video" +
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
        val target = sink.create(kind, name, mime)
            ?: throw PermanentSaveException("Android would not create the file in ${SaveLinkSink.relativePath(kind)}.")
        var written = 0L
        try {
            val out = target.open() ?: throw IOException("Android would not open the new file.")
            out.use { sink ->
                val buffer = ByteArray(BUFFER)
                var lastReport = 0L
                while (true) {
                    val read = withContext(Dispatchers.IO) { input.read(buffer) }
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                    written += read
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastReport >= REPORT_MS) {
                        lastReport = now
                        if (dao.get(item.id)?.status == DownloadStatus.CANCELLED.name) {
                            throw CancellationException("Cancelled by the user")
                        }
                        dao.setBytes(item.id, written)
                        SaveProgress.state.value = SaveProgress.State(item.id, name, written, total)
                        val percent = if (total > 0) (written * 100 / total).toInt() else -1
                        Notifications.updateSaving(applicationContext, "Saving $name", sizeText(written, total), percent)
                    }
                }
            }
            if (written == 0L) throw IOException("The server sent an empty file.")
            if (total > 0 && written != total) throw IOException("The download stopped early.")
            target.finish()
            dao.markSaved(item.id, target.uri, written)
        } catch (e: Throwable) {
            target.discard()
            throw e
        }
    }

    private fun httpFailure(code: Int): Exception = when (code) {
        400, 401, 403, 404, 410, 451 -> PermanentSaveException(
            when (code) {
                401, 403 -> "The site refused the download ($code). The link may need a sign-in."
                404, 410 -> "The file is not there any more ($code)."
                else -> "The site refused the download ($code)."
            },
        )
        else -> IOException("The server answered $code.")
    }

    private fun describe(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "No connection to the site."
        is java.net.SocketTimeoutException -> "The site took too long to answer."
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Something went wrong."
    }

    private fun sizeText(written: Long, total: Long): String {
        fun mb(b: Long) = String.format(Locale.US, "%.1f MB", b / 1_048_576.0)
        return if (total > 0) "${mb(written)} of ${mb(total)}" else mb(written)
    }

    private companion object {
        const val BUFFER = 64 * 1024
        const val REPORT_MS = 400L
        const val USER_AGENT = "DriveLift-Save/1.0"
        val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
