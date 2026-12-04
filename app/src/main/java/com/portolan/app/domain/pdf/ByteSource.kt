package com.portolan.app.domain.pdf

import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Random-access source of PDF bytes. Reads past the end are truncated, so the
 * returned array may be shorter than [length] (empty at or past [size]).
 */
interface ByteSource : Closeable {
    val size: Long

    fun read(offset: Long, length: Int): ByteArray
}

/** In-memory source, mainly for tests and small files. */
class ByteArraySource(private val bytes: ByteArray) : ByteSource {
    override val size: Long get() = bytes.size.toLong()

    override fun read(offset: Long, length: Int): ByteArray {
        require(offset >= 0 && length >= 0) { "offset=$offset length=$length" }
        if (offset >= bytes.size) return ByteArray(0)
        val start = offset.toInt()
        val end = minOf(bytes.size.toLong(), offset + length).toInt()
        return bytes.copyOfRange(start, end)
    }

    override fun close() = Unit
}

/**
 * Source backed by a [FileChannel] using positional reads, so it never moves the
 * channel's own position. On Android the channel comes from
 * `FileInputStream(parcelFileDescriptor.fileDescriptor).channel`.
 */
class ChannelByteSource(private val channel: FileChannel) : ByteSource {
    override val size: Long get() = channel.size()

    override fun read(offset: Long, length: Int): ByteArray {
        require(offset >= 0 && length >= 0) { "offset=$offset length=$length" }
        val available = size - offset
        if (available <= 0) return ByteArray(0)
        val n = minOf(available, length.toLong()).toInt()
        val buffer = ByteBuffer.allocate(n)
        var pos = offset
        while (buffer.hasRemaining()) {
            val read = channel.read(buffer, pos)
            if (read <= 0) break
            pos += read
        }
        val got = buffer.position()
        return if (got == n) buffer.array() else buffer.array().copyOf(got)
    }

    override fun close() = channel.close()
}
