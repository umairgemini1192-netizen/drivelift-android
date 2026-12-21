package com.drivelift.app.feature.savelink

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.drivelift.app.Graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * The Android share-sheet target "Save to DriveLift". It has no screen of its own: it copies what
 * was shared (a picture or video file, or a link in the text), queues it, says what happened in a
 * short message and closes. The queue, progress and retry live in the Save to DriveLift screen.
 */
class SaveToDriveLiftActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = intent
        lifecycleScope.launch {
            val message = runCatching { handle(applicationContext, shared) }
                .getOrElse { "Could not save: ${it.message ?: "something went wrong"}." }
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    companion object {
        /** Queues everything in a share intent and returns the sentence to show the user. */
        suspend fun handle(context: Context, intent: Intent): String {
            val graph = Graph.get(context)
            val urls = SaveLinkModel.extractUrls(intent.getStringExtra(Intent.EXTRA_TEXT))
            val streams = streamUris(intent)
            val files = withContext(Dispatchers.IO) { streams.mapNotNull { copyToCache(context, it, intent.type) } }
            val skippedStreams = streams.size - files.size
            val queuedFiles = if (files.isEmpty()) 0 else graph.saveLinks.enqueueFiles(files)
            val links = if (urls.isEmpty()) null else graph.saveLinks.enqueueLinks(urls)
            return describe(queuedFiles, skippedStreams, links)
        }

        fun describe(queuedFiles: Int, skippedFiles: Int, links: EnqueueResult?): String {
            val parts = ArrayList<String>()
            val linksAdded = links?.added ?: 0
            when {
                queuedFiles > 0 && linksAdded > 0 ->
                    parts += "Saving to the vault and DriveLift. Tap the notification to follow it."
                queuedFiles > 0 ->
                    parts += "Saving to the vault. Tap the notification to follow it."
                linksAdded > 0 ->
                    parts += "Saving to DriveLift. Tap the notification to follow it."
            }
            if (skippedFiles > 0) parts += "$skippedFiles shared file${if (skippedFiles == 1) " was" else "s were"} not a picture or video."
            if (links != null) {
                if (links.alreadyQueued > 0) parts += "${links.alreadyQueued} already in the list."
                if (links.unsupported > 0) parts += "${links.unsupported} not a web link."
            }
            return parts.joinToString(" ").ifEmpty { "Nothing to save in what you shared." }
        }

        @Suppress("DEPRECATION")
        private fun streamUris(intent: Intent): List<Uri> {
            val found = LinkedHashSet<Uri>()
            when (intent.action) {
                Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { found += it }
                Intent.ACTION_SEND_MULTIPLE ->
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { found += it }
            }
            val clip: ClipData? = intent.clipData
            if (found.isEmpty() && clip != null) {
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { found += it }
            }
            return found.toList()
        }

        /** Copies a shared file into the cache while this app still holds Android's read permission for it. */
        private fun copyToCache(context: Context, uri: Uri, intentType: String?): SharedFile? {
            val mime = (context.contentResolver.getType(uri) ?: intentType)?.takeIf { SaveLinkModel.mediaKindOf(it) != null }
                ?: return null
            var name = displayName(context, uri)
            val ext = SaveLinkModel.extensionFor(mime)
            if (name.isNullOrBlank()) name = "shared-" + UUID.randomUUID().toString().take(8) + (ext?.let { ".$it" } ?: "")
            val dir = File(context.cacheDir, "save-link").apply { mkdirs() }
            val target = File(dir, UUID.randomUUID().toString())
            return runCatching {
                context.contentResolver.openInputStream(uri)?.use { input -> target.outputStream().use { input.copyTo(it) } }
                    ?: return null
                if (target.length() == 0L) {
                    target.delete()
                    null
                } else {
                    SharedFile(target, SaveLinkModel.fileNameFor("https://shared.invalid/" + Uri.encode(name), mime), mime)
                }
            }.getOrElse {
                target.delete()
                null
            }
        }

        private fun displayName(context: Context, uri: Uri): String? = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }
}
