package io.github.zimbrel.qorvel.core.crypto

import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import java.io.EOFException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipException
import kotlinx.io.RawSink
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.asInputStream
import kotlinx.io.asOutputStream
import kotlinx.io.buffered
import kotlinx.io.readByteArray

internal actual fun gzip(content: Source, to: RawSink): Long =
    GZIPOutputStream(to.buffered().asOutputStream()).use { content.asInputStream().copyTo(it) }

internal actual fun gunzip(content: Source, compressedSize: Int, to: Sink, size: Long) {
    if (inflate(content, compressedSize, to, size, Check.CONTENT) != size) throw RefusedBytesException(Check.CONTENT)
}

internal actual fun gunzipUpTo(limit: Long, content: Source, compressedSize: Int, to: Sink) {
    inflate(content, compressedSize, to, limit, Check.TOO_LARGE)
}

/** How many bytes came out, never more than [limit]: [beyond] is what refuses them. */
private fun inflate(content: Source, compressedSize: Int, to: Sink, limit: Long, beyond: Check): Long {
    // The fourth byte is the flags: a name, a comment or another optional field.
    if (!content.request(4) || content.peek().readByteArray(4)[3] != 0.toByte()) throw RefusedBytesException(Check.CONTENT)
    try {
        val stream = MemberStream(content.asInputStream())
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var written = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            written += read
            if (written > limit) throw RefusedBytesException(beyond)
            to.write(buffer, 0, read)
        }
        if (stream.memberSize != compressedSize.toLong()) throw RefusedBytesException(Check.CONTENT)
        return written
    } catch (_: ZipException) {
        throw RefusedBytesException(Check.CONTENT)
    } catch (_: EOFException) {
        throw RefusedBytesException(Check.CONTENT)
    }
}

/** The platform reads on into a second member, and passes over other bytes after the first: only the sizes tell. */
private class MemberStream(content: InputStream) : GZIPInputStream(content) {
    /** Size of the last member read, header of 10 bytes and trailer of 8 included. */
    val memberSize: Long get() = inf.bytesRead + 18
}
