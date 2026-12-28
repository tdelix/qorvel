@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.secretstream.SecretStream
import com.ionspin.kotlin.crypto.secretstream.SecretStreamCorruptedOrTamperedDataException
import com.ionspin.kotlin.crypto.secretstream.SecretStreamState
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException.Check
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.discardingSink
import kotlinx.io.readByteArray
import kotlinx.io.readTo

private const val VERSION: Byte = 1
private const val HEADER_BYTES = 24
private const val CHUNK_BYTES = 65_536
private const val SEALED_CHUNK_BYTES = CHUNK_BYTES + 17
private const val LABEL = "qorvel/v1/blob"

/** Of 50 MiB, the largest tier of padding. */
private const val MOST_CHUNKS = 800

// The tags of crypto_secretstream_xchacha20poly1305: another chunk follows, or this is the last one.
private const val TAG_MESSAGE: UByte = 0u
private const val TAG_FINAL: UByte = 3u

/** What an attachment holds, and so whether it is compressed. */
internal enum class AttachmentKind(val isCompressed: Boolean) {
    CHANNEL_INDEX(true),
    SNAPSHOT(true),

    /** An M3U file. Its addresses hold the credentials of the provider: once compressed, its size could tell about them. */
    SOURCE_FILE(false),
}

/** The length of the sealed bytes of an attachment of [size], null when none is as large. */
internal fun sealedSizeOf(size: Long): Long? {
    if (size !in 0..Int.MAX_VALUE) return null
    val tier = PaddingTiers.ATTACHMENT.above(size.toInt()) ?: return null
    return 1L + HEADER_BYTES + tier / CHUNK_BYTES * SEALED_CHUNK_BYTES.toLong()
}

/** What an attachment belongs to. It opens there alone. */
internal class AttachmentPlace(val vault: Identifier, val identifier: Identifier) {
    val associatedData: ByteArray = LABEL.encodeToByteArray() + vault.toByteArray() + identifier.toByteArray()
}

/**
 * What the signed entry that cites an attachment says of it: the [sha256] of the sealed bytes, the [size] of the content before padding,
 * and [rawSize], its length once decompressed, null when it is not compressed.
 */
internal class AttachmentFacts(val sha256: ByteArray, val size: Int, val rawSize: Long?)

/**
 * Writes [content] to [to], compressed when its [kind] allows it, padded, then encrypted in chunks of 64 KiB. [fileKey] serves for this
 * one attachment. Refused when the padded size goes over 50 MiB: what [to] received by then is worth nothing.
 */
internal fun sealAttachment(
    content: Source,
    to: Sink,
    kind: AttachmentKind,
    place: AttachmentPlace,
    fileKey: SecretBytes,
    header: ByteArray = randomBytes(HEADER_BYTES),
): AttachmentFacts {
    val sealer = ChunkSealer(to, place, fileKey, header)
    return sealer.stream.use {
        sealer.start()
        val rawSize = if (kind.isCompressed) gzip(content, sealer) else null.also { content.transferTo(sealer) }
        sealer.finish()
        AttachmentFacts(sealer.sha256(), sealer.size, rawSize)
    }
}

/**
 * Writes to [to] the content of [sealed], decompressed. Nothing of it may serve before this function returns: a refusal comes as late as
 * the last byte, when the end of the attachment or its hash is not the one that [facts] give.
 */
internal fun openAttachment(sealed: Source, to: Sink, place: AttachmentPlace, fileKey: SecretBytes, facts: AttachmentFacts) {
    val opener = ChunkOpener(sealed, place, fileKey, facts)
    opener.stream.use {
        val content = opener.buffered()
        if (facts.rawSize == null) content.transferTo(to) else gunzip(content, facts.size, to, facts.rawSize)
        // Decompression stops at the end of its own data; the checks of the attachment are at the end of the attachment.
        content.transferTo(discardingSink())
    }
}

/**
 * As [openAttachment], of a compressed attachment that nothing cites: its size is read from its padding, and its end is that of [sealed]. No more
 * than [limit] bytes come out of it.
 */
internal fun openUncitedAttachment(sealed: Source, to: Sink, place: AttachmentPlace, fileKey: SecretBytes, limit: Long) {
    if (!sealed.request(1L + HEADER_BYTES)) throw RefusedBytesException(Check.LENGTH)
    if (sealed.readByte() != VERSION) throw RefusedBytesException(Check.VERSION)
    ChunkStream(fileKey, sealed.readByteArray(HEADER_BYTES), place.associatedData).use { stream ->
        val content = Buffer()
        var chunks = 0
        // Where the content ends if only zeros follow: the last byte that is not one is the mark of the padding.
        var end = -1L
        do {
            if (!sealed.request(SEALED_CHUNK_BYTES.toLong())) throw RefusedBytesException(Check.LENGTH)
            if (chunks == MOST_CHUNKS) throw RefusedBytesException(Check.TOO_LARGE)
            val bytes = sealed.readByteArray(SEALED_CHUNK_BYTES)
            val isLast = sealed.exhausted()
            val chunk = stream.pull(bytes, if (isLast) TAG_FINAL else TAG_MESSAGE)
            val last = chunk.indexOfLast { it != 0.toByte() }
            if (last >= 0) end = if (chunk[last] == PADDING_MARK) chunks * CHUNK_BYTES.toLong() + last else -1
            content.write(chunk)
            chunks++
        } while (!isLast)
        if (end < 0 || PaddingTiers.ATTACHMENT.above(end.toInt()) != chunks * CHUNK_BYTES) throw RefusedBytesException(Check.PADDING)
        val compressed = Buffer().also { content.readTo(it, end) }
        content.clear()
        gunzipUpTo(limit, compressed, end.toInt(), to)
    }
}

/** A secretstream state. Leaving it changes its key for one that the old one cannot be found from. */
private class ChunkStream(fileKey: SecretBytes, header: ByteArray, private val associatedData: ByteArray) : AutoCloseable {
    private val state: SecretStreamState

    init {
        require(fileKey.size == KEY_BYTES) { "a file key holds $KEY_BYTES bytes, not ${fileKey.size}" }
        require(header.size == HEADER_BYTES) { "a header holds $HEADER_BYTES bytes, not ${header.size}" }
        // The state is the same to write as to read. Starting it to write would draw the header, which a test has to know.
        state = fileKey.read { SecretStream.xChaCha20Poly1305InitPull(it.asUByteArray(), header.asUByteArray()).state }
    }

    fun push(chunk: ByteArray, tag: UByte): ByteArray =
        SecretStream.xChaCha20Poly1305Push(state, chunk.asUByteArray(), associatedData.asUByteArray(), tag).asByteArray()

    fun pull(sealedChunk: ByteArray, expectedTag: UByte): ByteArray {
        val opened = try {
            SecretStream.xChaCha20Poly1305Pull(state, sealedChunk.asUByteArray(), associatedData.asUByteArray())
        } catch (_: SecretStreamCorruptedOrTamperedDataException) {
            throw RefusedBytesException(Check.DECRYPTION)
        }
        if (opened.tag != expectedTag) throw RefusedBytesException(Check.LENGTH)
        return opened.decryptedData.asByteArray()
    }

    override fun close() = SecretStream.xChaCha20Poly1305Rekey(state)
}

/** Takes the content, compressed or not, and writes the sealed bytes to [to]. */
private class ChunkSealer(private val to: Sink, place: AttachmentPlace, fileKey: SecretBytes, private val header: ByteArray) : RawSink {
    val stream = ChunkStream(fileKey, header, place.associatedData)
    private val hash = Sha256()
    private val chunk = ByteArray(CHUNK_BYTES)
    private var filled = 0

    var size = 0
        private set

    fun start() = write(byteArrayOf(VERSION) + header)

    override fun write(source: Buffer, byteCount: Long) {
        var left = byteCount
        while (left > 0) {
            val read = source.readAtMostTo(chunk, filled, minOf(CHUNK_BYTES.toLong(), filled + left).toInt())
            check(read > 0) { "fewer bytes than announced" }
            left -= read
            filled += read
            size += read
            if (PaddingTiers.ATTACHMENT.above(size) == null) throw RefusedBytesException(Check.TOO_LARGE)
            // Never the last chunk: at least one byte of padding follows.
            if (filled == CHUNK_BYTES) seal(TAG_MESSAGE)
        }
    }

    fun finish() {
        val tier = checkNotNull(PaddingTiers.ATTACHMENT.above(size))
        chunk[filled] = PADDING_MARK
        chunk.fill(0, filled + 1)
        val left = (tier - size + filled) / CHUNK_BYTES
        repeat(left) {
            seal(if (it == left - 1) TAG_FINAL else TAG_MESSAGE)
            chunk.fill(0)
        }
    }

    fun sha256(): ByteArray = hash.finish()

    override fun flush() = Unit

    /** The end is written by [finish] alone, not when a failure closes what writes here. */
    override fun close() = Unit

    private fun seal(tag: UByte) {
        write(stream.push(chunk, tag))
        filled = 0
    }

    private fun write(bytes: ByteArray) {
        hash.update(bytes)
        to.write(bytes)
    }
}

/** Gives the content, still compressed if it was; its end is there only once every check passed. */
private class ChunkOpener(
    private val sealed: Source,
    place: AttachmentPlace,
    fileKey: SecretBytes,
    private val facts: AttachmentFacts,
) : RawSource {
    val stream: ChunkStream
    private val hash = Sha256()
    private val chunkCount: Int
    private var opened = 0
    private val ready = Buffer()

    init {
        val tier = facts.size.takeIf { it >= 0 }?.let { PaddingTiers.ATTACHMENT.above(it) } ?: throw RefusedBytesException(Check.TOO_LARGE)
        chunkCount = tier / CHUNK_BYTES
        if (read(1).single() != VERSION) throw RefusedBytesException(Check.VERSION)
        stream = ChunkStream(fileKey, read(HEADER_BYTES), place.associatedData)
    }

    override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
        while (ready.exhausted() && opened < chunkCount) openNext()
        return ready.readAtMostTo(sink, byteCount)
    }

    override fun close() = Unit

    private fun openNext() {
        val isLast = opened == chunkCount - 1
        val chunk = stream.pull(read(SEALED_CHUNK_BYTES), if (isLast) TAG_FINAL else TAG_MESSAGE)
        val contentEnd = (facts.size - opened * CHUNK_BYTES).coerceIn(0, CHUNK_BYTES)
        for (index in contentEnd until CHUNK_BYTES) {
            val expected = if (opened * CHUNK_BYTES + index == facts.size) PADDING_MARK else 0.toByte()
            if (chunk[index] != expected) throw RefusedBytesException(Check.PADDING)
        }
        opened++
        if (isLast) {
            if (!sealed.exhausted()) throw RefusedBytesException(Check.LENGTH)
            if (!hash.finish().contentEquals(facts.sha256)) throw RefusedBytesException(Check.HASH)
        }
        ready.write(chunk, 0, contentEnd)
    }

    private fun read(count: Int): ByteArray {
        if (!sealed.request(count.toLong())) throw RefusedBytesException(Check.LENGTH)
        return sealed.readByteArray(count).also { hash.update(it) }
    }
}
