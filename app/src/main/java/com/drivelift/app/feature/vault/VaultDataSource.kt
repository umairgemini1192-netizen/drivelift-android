package com.drivelift.app.feature.vault

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel

/**
 * Feeds the player straight from a vault file, decrypting each part as it is read, with seeking.
 * No decrypted copy is written anywhere. [length] is the plaintext size from the vault index,
 * since the decrypting channel only knows its size after its first read.
 */
@OptIn(UnstableApi::class)
internal class VaultDataSource(
    private val openChannel: () -> SeekableByteChannel,
    private val length: Long,
) : BaseDataSource(false) {
    private var channel: SeekableByteChannel? = null
    private var uri: Uri? = null
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        if (dataSpec.position > length) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        val ch = try {
            openChannel()
        } catch (e: Exception) {
            throw IOException("The vault file could not be opened.", e)
        }
        channel = ch
        ch.position(dataSpec.position)
        val left = length - dataSpec.position
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, left) else left
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val ch = channel ?: throw IOException("The vault file is closed.")
        val want = minOf(length.toLong(), remaining).toInt()
        val target = ByteBuffer.wrap(buffer, offset, want)
        var n = 0
        while (n == 0) {
            n = ch.read(target)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            channel?.close()
        } finally {
            channel = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    class Factory(
        private val openChannel: () -> SeekableByteChannel,
        private val length: Long,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource = VaultDataSource(openChannel, length)
    }
}
