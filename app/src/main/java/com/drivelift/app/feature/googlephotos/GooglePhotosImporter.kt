package com.drivelift.app.feature.googlephotos

import android.content.ContentResolver
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.drivelift.app.feature.savelink.MediaKind
import com.drivelift.app.feature.savelink.SaveLinkSink
import com.drivelift.app.feature.savelink.SaveTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Where imported files go: one "Google Photos" folder inside DriveLift's own pictures folder. */
interface PhotosSink {
    fun exists(name: String): Boolean
    fun create(isVideo: Boolean, name: String, mime: String): SaveTarget?
}

/** The phone's media store, in `Pictures/DriveLift/Google Photos` (videos too, so it is one folder in DriveLift). */
class MediaStorePhotosSink(private val resolver: ContentResolver) : PhotosSink {
    override fun exists(name: String): Boolean = runCatching {
        resolver.query(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ?",
            arrayOf("$RELATIVE_PATH/", name),
            null,
        )?.use { it.count > 0 } ?: false
    }.getOrDefault(false)

    override fun create(isVideo: Boolean, name: String, mime: String): SaveTarget? {
        val kind = if (isVideo) MediaKind.VIDEO else MediaKind.IMAGE
        val uri = SaveLinkSink.create(resolver, kind, name, mime, RELATIVE_PATH) ?: return null
        return object : SaveTarget {
            override val uri: String = uri.toString()
            override fun open() = resolver.openOutputStream(uri)
            override fun finish() = SaveLinkSink.finish(resolver, uri)
            override fun discard() = SaveLinkSink.discard(resolver, uri)
        }
    }

    companion object {
        const val FOLDER_NAME = "Google Photos"
        val RELATIVE_PATH = Environment.DIRECTORY_PICTURES + "/" + SaveLinkSink.FOLDER + "/" + FOLDER_NAME
    }
}

/** The ids of items already imported, so picking the same photo again does not save a second copy. */
class ImportedIdStore(private val file: File) {
    @Synchronized
    fun contains(id: String): Boolean = load().contains(id)

    @Synchronized
    fun add(id: String) {
        if (id.isBlank() || id.contains('\n')) return
        runCatching { file.parentFile?.mkdirs(); file.appendText(id + "\n") }
    }

    private fun load(): Set<String> = runCatching { file.readLines().filter { it.isNotBlank() }.toSet() }.getOrDefault(emptySet())
}

data class ImportResult(val saved: Int, val skipped: Int, val failed: Int, val problem: String? = null) {
    /** The one line the Google Photos tile shows after an import. */
    val summary: String
        get() = problem ?: buildList {
            if (saved > 0) add("$saved saved")
            if (skipped > 0) add("$skipped already here")
            if (failed > 0) add("$failed failed")
        }.joinToString(", ").ifBlank { "Nothing picked" }
}

/** The Google Photos tile's status line, kept across restarts. */
object GooglePhotosStatus {
    private const val PREFS = "google_photos"
    private const val KEY = "status"
    private val flow = MutableStateFlow<String?>(null)
    @Volatile private var loaded = false

    fun flow(context: Context): StateFlow<String?> {
        if (!loaded) {
            loaded = true
            flow.value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        }
        return flow
    }

    fun set(context: Context, line: String?) {
        loaded = true
        flow.value = line
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, line).apply()
    }
}

/**
 * Waits for the person to finish picking on Google's page, then saves every picked photo and video at its
 * original quality, skipping any already imported (by Google's item id, or a file of the same name in the folder).
 */
class GooglePhotosImporter(
    private val api: PhotosPickerApi,
    private val token: suspend () -> String?,
    private val invalidate: suspend (String) -> Unit,
    private val ids: ImportedIdStore,
    private val sink: PhotosSink,
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun run(
        sessionId: String,
        pollMs: Long,
        timeoutMs: Long,
        onProgress: (String) -> Unit = {},
    ): ImportResult = withContext(Dispatchers.IO) {
        var current = token() ?: return@withContext ImportResult(0, 0, 0, SIGN_IN_AGAIN)

        suspend fun <T> call(block: (String) -> T): T = try {
            block(current)
        } catch (e: PhotosAuthException) {
            invalidate(current)
            current = token() ?: throw e
            block(current)
        }

        val deadline = now() + timeoutMs
        onProgress("Waiting for your picks")
        while (true) {
            val session = try {
                call { api.getSession(it, sessionId) }
            } catch (e: PhotosAuthException) {
                return@withContext ImportResult(0, 0, 0, SIGN_IN_AGAIN)
            } catch (e: PhotosApiException) {
                return@withContext ImportResult(0, 0, 0, e.message)
            } catch (e: IOException) {
                null
            }
            if (session?.mediaItemsSet == true) break
            if (now() >= deadline) return@withContext ImportResult(0, 0, 0, "Picking timed out. Tap to pick again.")
            pause(pollMs)
        }
        val items = try {
            call { api.listItems(it, sessionId) }
        } catch (e: PhotosAuthException) {
            return@withContext ImportResult(0, 0, 0, SIGN_IN_AGAIN)
        } catch (e: IOException) {
            return@withContext ImportResult(0, 0, 0, e.message ?: "Google Photos could not list the picks.")
        }
        var saved = 0
        var skipped = 0
        var failed = 0
        items.forEachIndexed { index, item ->
            val name = safeName(item.filename)
            if (ids.contains(item.id) || sink.exists(name)) {
                ids.add(item.id)
                skipped++
                return@forEachIndexed
            }
            onProgress("Saving ${index + 1} of ${items.size}")
            val ok = runCatching { call { save(it, item, name) } }.getOrDefault(false)
            if (ok) {
                ids.add(item.id)
                saved++
            } else {
                failed++
            }
        }
        runCatching { api.deleteSession(current, sessionId) }
        ImportResult(saved, skipped, failed)
    }

    private fun save(token: String, item: PickedItem, name: String): Boolean {
        api.download(token, item).use { response ->
            val body = response.body ?: throw IOException("Google Photos sent nothing")
            val target = sink.create(item.isVideo, name, item.mimeType) ?: return false
            try {
                val written = target.open()?.use { out -> body.byteStream().use { it.copyTo(out) } }
                    ?: throw IOException("Android would not open the new file.")
                if (written == 0L) throw IOException("Google Photos sent an empty file.")
                target.finish()
                return true
            } catch (e: Throwable) {
                target.discard()
                throw e
            }
        }
    }

    companion object {
        const val SIGN_IN_AGAIN = "Sign in to Google Photos again. Tap to pick."

        /** A file name the media store accepts: no folder separators or control characters. */
        fun safeName(name: String): String =
            name.replace(Regex("[/\\\\\\p{Cntrl}]"), "_").trim().take(120).ifBlank { "photo.jpg" }
    }
}
