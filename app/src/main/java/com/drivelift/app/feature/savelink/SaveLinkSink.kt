package com.drivelift.app.feature.savelink

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream

/** One new saved file: written through [open], then made visible by [finish] or removed by [discard]. */
interface SaveTarget {
    val uri: String
    fun open(): OutputStream?
    fun finish()
    fun discard()
}

/** Where saved files go. Replaced by an in-memory one in tests, which have no media store. */
interface SaveSink {
    fun create(kind: MediaKind, name: String, mime: String): SaveTarget?

    /** Where a file of [kind] lands, as the list and the island name it. */
    fun folderLabel(kind: MediaKind): String = SaveLinkSink.relativePath(kind)

    /** Removes half-written files left behind when the app stopped mid-save. Called before any save starts. */
    fun clearLeftovers() {}
}

/** The phone's media store ([SaveLinkSink] rules), the sink the app uses. */
class MediaStoreSaveSink(private val resolver: ContentResolver) : SaveSink {
    override fun create(kind: MediaKind, name: String, mime: String): SaveTarget? {
        val uri = SaveLinkSink.create(resolver, kind, name, mime) ?: return null
        return object : SaveTarget {
            override val uri: String = uri.toString()
            override fun open(): OutputStream? = resolver.openOutputStream(uri)
            override fun finish() = SaveLinkSink.finish(resolver, uri)
            override fun discard() = SaveLinkSink.discard(resolver, uri)
        }
    }
}

/**
 * Where a saved picture or video lands: the phone's media store, in `Pictures/DriveLift` or
 * `Movies/DriveLift`. That needs no storage permission, and the file shows up in DriveLift's
 * phone folders and in the Gallery like any other.
 */
object SaveLinkSink {
    const val FOLDER = "DriveLift"

    fun relativePath(kind: MediaKind): String = when (kind) {
        MediaKind.IMAGE -> Environment.DIRECTORY_PICTURES + "/" + FOLDER
        MediaKind.VIDEO -> Environment.DIRECTORY_MOVIES + "/" + FOLDER
    }

    private fun collection(kind: MediaKind): Uri = when (kind) {
        MediaKind.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        MediaKind.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    }

    /** A pending (hidden until finished) media row, or null if Android refused. */
    fun create(
        resolver: ContentResolver,
        kind: MediaKind,
        name: String,
        mime: String,
        relativePath: String = relativePath(kind),
    ): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return runCatching { resolver.insert(collection(kind), values) }.getOrNull()
    }

    /** Makes a finished file visible. */
    fun finish(resolver: ContentResolver, uri: Uri) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        resolver.update(uri, values, null, null)
    }

    /** Removes a half-written file. Only ever called for a file this download just created. */
    fun discard(resolver: ContentResolver, uri: Uri) {
        runCatching { resolver.delete(uri, null, null) }
    }
}
