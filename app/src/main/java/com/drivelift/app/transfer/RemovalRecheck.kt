package com.drivelift.app.transfer

import android.content.Context
import android.net.Uri
import com.drivelift.app.data.MediaAccess
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.drive.DriveFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * What a fresh check of one verified file found right before it would be removed from the phone
 * (issue #2). VERIFIED says the copies matched when the verifier compared them; the phone file can
 * have been edited, or the Drive copy trashed or replaced, since then.
 */
sealed interface Recheck {
    /** The Drive copy is there, not in the trash, and its size and MD5 equal the phone file's now. */
    data object Match : Recheck

    /** The two copies differ now, or the Drive copy is gone or in the trash. Both copies are kept. */
    data class Changed(val reason: String) : Recheck

    /** The check could not be made now (offline, signed out, file unreadable). Nothing changes. */
    data class Unknown(val reason: String) : Recheck
}

/** The last check before a verified phone file may go into a removal request. */
fun interface RemovalCheck {
    suspend fun check(row: TransferEntity): Recheck

    companion object {
        /** For tests that are not about the check itself: every file still matches. */
        val TRUSTING = RemovalCheck { Recheck.Match }
    }
}

/**
 * Reads the Drive copy (with the signed-in account) and the phone file again and compares size and
 * MD5, the same proof the verifier needs for VERIFIED. Any doubt keeps the phone file.
 */
class FreshRemovalCheck(
    private val remote: suspend (String) -> DriveFile?,
    private val readLocal: suspend (TransferEntity) -> LocalCopy,
) : RemovalCheck {
    override suspend fun check(row: TransferEntity): Recheck {
        val id = row.driveFileId ?: return Recheck.Changed(COPY_GONE)
        val found = try {
            remote(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Recheck.Unknown(DRIVE_UNREACHABLE)
        }
        val copy = found ?: return Recheck.Changed(COPY_GONE)
        if (copy.trashed) return Recheck.Changed(COPY_TRASHED)
        val local = try {
            readLocal(row)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Recheck.Unknown(PHONE_UNREADABLE)
        }
        return if (copiesMatch(local, copy)) Recheck.Match else Recheck.Changed(CHANGED)
    }

    companion object {
        const val COPY_GONE =
            "The Drive copy could not be found with the signed-in account, so the phone copy was kept. Retry uploads it again"
        const val COPY_TRASHED = "The Drive copy is in Drive's trash, so the phone copy was kept. Retry uploads it again"
        const val CHANGED =
            "The phone file and its Drive copy no longer match, so both were kept. Retry uploads the phone file again"
        const val DRIVE_UNREACHABLE = "Drive could not be reached"
        const val PHONE_UNREADABLE = "the phone file could not be read"
    }
}

/** Size and MD5 of a phone file's original bytes, read now. */
suspend fun readLocalCopy(context: Context, mediaUri: String): LocalCopy = withContext(Dispatchers.IO) {
    MediaAccess.open(context, Uri.parse(mediaUri)).use { pfd ->
        val digest = MessageDigest.getInstance("MD5")
        val channel = FileInputStream(pfd.fileDescriptor).channel
        channel.position(0)
        val buffer = ByteBuffer.allocate(512 * 1024)
        while (true) {
            coroutineContext.ensureActive()
            buffer.clear()
            val n = channel.read(buffer)
            if (n < 0) break
            digest.update(buffer.array(), 0, n)
        }
        LocalCopy(size = pfd.statSize, md5 = digest.digest().joinToString("") { "%02x".format(it) })
    }
}

/**
 * Picks the verified rows to check in one go: at most [maxFiles], and no more than [maxBytes] in
 * all, though always at least one row, so a single big video still gets its turn.
 */
fun boundRemovalBatch(rows: List<TransferEntity>, maxFiles: Int, maxBytes: Long): List<TransferEntity> {
    val out = ArrayList<TransferEntity>()
    var bytes = 0L
    for (row in rows) {
        if (out.size >= maxFiles) break
        if (out.isNotEmpty() && bytes + row.size > maxBytes) break
        out += row
        bytes += row.size
    }
    return out
}
