@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.secretstream.SecretStream
import java.security.MessageDigest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlinx.io.discardingSink
import kotlinx.io.readByteArray

private const val CHUNK = 65_536
private const val SEALED_CHUNK = 65_553
private const val MIB = 1_048_576

/** Attachments against the shared vectors, whose content is a pattern and whose sealed bytes are given by their hash. */
class AttachmentTest {

    private val vectors = CryptoVectors.shared
    private val place = AttachmentPlace(Identifier(ByteArray(16) { 1 }), Identifier(ByteArray(16) { 2 }))

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun aKnownHeaderGivesTheBytesOfTheVectors() {
        assertEquals(listOf(0, 1, 65_536, 200_000), vectors.attachment.map { it.size })
        vectors.attachment.forEach { case ->
            val sealed = Buffer()
            val facts = seal(pattern(case.size), sealed, case.place(), case.fileKey.hexToByteArray(), case.header.hexToByteArray())
            assertEquals(case.sealedSize, sealed.size, case.name)
            assertEquals(case.sha256, sha256(sealed.copy().readByteArray()).toHexString(), case.name)
            assertEquals(case.sha256, facts.sha256.toHexString(), case.name)
            assertEquals(case.size, facts.size, case.name)
            assertNull(facts.rawSize, case.name)
            assertContentEquals(pattern(case.size), open(sealed, facts, case.place(), case.fileKey.hexToByteArray()), case.name)
        }
    }

    @Test
    fun contentCompressedElsewhereIsRead() {
        val case = vectors.attachmentGzip.single()
        val sealed = Buffer()
        val key = case.fileKey.hexToByteArray()
        seal(case.gzip.hexToByteArray(), sealed, case.place(), key, case.header.hexToByteArray())
        val bytes = sealed.readByteArray()
        assertEquals(case.sha256, sha256(bytes).toHexString())
        val facts = AttachmentFacts(sha256(bytes), case.size, case.rawSize.toLong())
        assertContentEquals(pattern(case.rawSize), open(bytes, facts, case.place(), key))
        listOf(case.rawSize - 1L, case.rawSize + 1L).forEach { rawSize ->
            assertRefused("content", "$rawSize bytes announced") {
                open(bytes, AttachmentFacts(sha256(bytes), case.size, rawSize), case.place(), key)
            }
        }
    }

    /** The platform would read a second member as more content, and pass over anything else. */
    @Test
    fun nothingFollowsTheCompressedContent() {
        val case = vectors.attachmentGzip.single()
        val gzip = case.gzip.hexToByteArray()
        fun openWith(content: ByteArray, rawSize: Int) {
            val sealed = Buffer()
            val facts = seal(content, sealed)
            open(sealed, AttachmentFacts(facts.sha256, facts.size, rawSize.toLong()))
        }
        openWith(gzip, case.rawSize)
        mapOf(
            "a byte" to gzip + 1,
            "zeros" to gzip + ByteArray(100),
            "ended too early" to gzip.copyOf(gzip.size - 1),
            "a flag of no field" to gzip.copyOf().also { it[3] = 1 },
        ).forEach { (name, content) -> assertRefused("content", name) { openWith(content, case.rawSize) } }
        assertRefused("content", "a second member") { openWith(gzip + gzip, 2 * case.rawSize) }
    }

    @Test
    fun onlyWhatHoldsNoSecretIsCompressed() {
        val content = ByteArray(300_000)
        AttachmentKind.entries.forEach { kind ->
            val sealed = Buffer()
            val facts = seal(content, sealed, kind = kind)
            if (kind == AttachmentKind.SOURCE_FILE) {
                assertEquals(300_000, facts.size)
                assertNull(facts.rawSize)
                assertEquals(25L + 8 * SEALED_CHUNK, sealed.size)
            } else {
                assertTrue(facts.size < 1_000, "$kind")
                assertEquals(300_000L, facts.rawSize)
                assertEquals(25L + SEALED_CHUNK, sealed.size)
            }
            assertContentEquals(content, open(sealed, facts), "$kind")
        }
    }

    @Test
    fun chunksCutMovedOrAddedAreRefused() {
        val sealed = Buffer()
        val facts = seal(pattern(200_000), sealed)
        val bytes = sealed.readByteArray()
        val header = bytes.copyOf(25)
        val chunks = List(4) { bytes.copyOfRange(25 + it * SEALED_CHUNK, 25 + (it + 1) * SEALED_CHUNK) }
        fun of(vararg order: Int) = order.fold(header) { all, chunk -> all + chunks[chunk] }
        assertContentEquals(pattern(200_000), open(of(0, 1, 2, 3), facts))
        mapOf(
            "first two swapped" to of(1, 0, 2, 3),
            "last two swapped" to of(0, 1, 3, 2),
            "one left out" to of(0, 2, 3),
            "one twice" to of(0, 0, 1, 2, 3),
            "a bit changed" to bytes.copyOf().also { it[100_000] = (it[100_000] + 1).toByte() },
            "header changed" to bytes.copyOf().also { it[1] = (it[1] + 1).toByte() },
        ).forEach { (name, changed) -> assertRefused("decryption", name) { open(changed, facts) } }
        mapOf(
            "empty" to ByteArray(0),
            "cut in its header" to bytes.copyOf(24),
            "last chunk left out" to of(0, 1, 2),
            "last chunk cut by one byte" to bytes.copyOf(bytes.size - 1),
            "a byte after the end" to bytes + 0,
            "a chunk after the end" to of(0, 1, 2, 3, 3),
        ).forEach { (name, changed) -> assertRefused("length", name) { open(changed, facts) } }
        assertRefused("version", "another version") { open(byteArrayOf(2) + bytes.drop(1), facts) }
    }

    @Test
    fun itOpensWhereItBelongsAlone() {
        val sealed = Buffer()
        val facts = seal(pattern(10), sealed)
        val bytes = sealed.readByteArray()
        val other = Identifier(ByteArray(16) { 9 })
        assertRefused("decryption", "other vault") { open(bytes, facts, AttachmentPlace(other, place.identifier)) }
        assertRefused("decryption", "other attachment") { open(bytes, facts, AttachmentPlace(place.vault, other)) }
        assertRefused("decryption", "other key") { open(bytes, facts, key = ByteArray(32) { 9 }) }
        assertRefused("hash", "other hash") { open(bytes, AttachmentFacts(ByteArray(32), 10, null)) }
    }

    /** What only a holder of the file key can write: every chunk decrypts, but the whole is not an attachment. */
    @Test
    fun anEndOrAPaddingOutOfPlaceIsRefused() {
        val padded = ByteArray(2 * CHUNK).also { it[CHUNK] = 0x80.toByte() }
        fun with(index: Int, value: Int) = padded.copyOf().also { it[index] = value.toByte() }
        val facts = { bytes: ByteArray -> AttachmentFacts(sha256(bytes), CHUNK, null) }
        forge(padded, 0, 3).let { assertEquals(CHUNK, open(it, facts(it)).size) }
        mapOf("no end" to forge(padded, 0, 0), "an end too early" to forge(padded, 3, 3), "a tag of no use" to forge(padded, 1, 3))
            .forEach { (name, bytes) -> assertRefused("length", name) { open(bytes, facts(bytes)) } }
        mapOf(
            "no mark" to forge(with(CHUNK, 0), 0, 3),
            "another mark" to forge(with(CHUNK, 0x81), 0, 3),
            "a byte in the zeros" to forge(with(2 * CHUNK - 1, 1), 0, 3),
        ).forEach { (name, bytes) -> assertRefused("padding", name) { open(bytes, facts(bytes)) } }
        assertRefused("content", "no gzip") { forge(padded, 0, 3).let { open(it, AttachmentFacts(sha256(it), CHUNK, 5)) } }
        val larger = forge(ByteArray(2 * CHUNK).also { it[1] = 0x80.toByte() }, 0, 3)
        assertRefused("length", "a tier larger than needed") { open(larger, AttachmentFacts(sha256(larger), 1, null)) }
    }

    @Test
    fun overFiftyMebibytesOncePaddedItIsRefusedBeforeItIsSent() {
        val largest = sealAttachment(
            zeros(50L * MIB - 1), discardingSink().buffered(), AttachmentKind.SOURCE_FILE, place, SecretBytes(ByteArray(32)),
        )
        assertEquals(50 * MIB - 1, largest.size)
        assertRefused("tooLarge", "one byte more") {
            sealAttachment(zeros(50L * MIB), discardingSink().buffered(), AttachmentKind.SOURCE_FILE, place, SecretBytes(ByteArray(32)))
        }
        listOf(50 * MIB, -1).forEach { size ->
            assertRefused("tooLarge", "$size bytes announced") { open(ByteArray(100), AttachmentFacts(ByteArray(32), size, null)) }
        }
    }

    @Test
    fun theTiersAreThoseOfTheVectors() {
        val cases = vectors.padding.filter { it.tiers == "attachment" }
        assertEquals(11, cases.size)
        cases.forEach { assertEquals(it.padded, PaddingTiers.ATTACHMENT.above(it.size), "${it.size} bytes") }
    }

    @Test
    fun theFileKeyIsBoundToItsAttachmentAndEpoch() {
        val case = vectors.fileKey.single()
        val vaultKey = { SecretBytes(case.vaultKey.hexToByteArray()) }
        val of = place(case.vault, case.attachment)
        val wrapped = wrapFileKey(SecretBytes(case.fileKey.hexToByteArray()), vaultKey(), of, case.epoch, case.nonce.hexToByteArray())
        assertEquals(case.wrapped, wrapped.toHexString())
        assertEquals(case.fileKey, unwrapFileKey(wrapped, vaultKey(), of, case.epoch).read { it.toHexString() })
        assertRefused("decryption", "other epoch") { unwrapFileKey(wrapped, vaultKey(), of, case.epoch + 1) }
        assertRefused("decryption", "other attachment") {
            unwrapFileKey(wrapped, vaultKey(), AttachmentPlace(of.vault, of.vault), case.epoch)
        }
        assertRefused("decryption", "other vault") {
            unwrapFileKey(wrapped, vaultKey(), AttachmentPlace(of.identifier, of.identifier), case.epoch)
        }
        assertRefused("length", "cut") { unwrapFileKey(wrapped.copyOf(71), vaultKey(), of, case.epoch) }
        assertFailsWith<IllegalArgumentException> { wrapFileKey(SecretBytes(ByteArray(31)), vaultKey(), of, case.epoch) }
    }

    private fun seal(
        content: ByteArray,
        to: Buffer,
        place: AttachmentPlace = this.place,
        key: ByteArray = ByteArray(32) { 7 },
        header: ByteArray = randomBytes(24),
        kind: AttachmentKind = AttachmentKind.SOURCE_FILE,
    ) = sealAttachment(Buffer().apply { write(content) }, to, kind, place, SecretBytes(key), header)

    private fun open(
        sealed: Buffer,
        facts: AttachmentFacts,
        place: AttachmentPlace = this.place,
        key: ByteArray = ByteArray(32) { 7 },
    ): ByteArray = Buffer().also { openAttachment(sealed, it, place, SecretBytes(key), facts) }.readByteArray()

    private fun open(sealed: ByteArray, facts: AttachmentFacts, place: AttachmentPlace = this.place, key: ByteArray = ByteArray(32) { 7 }) =
        open(Buffer().apply { write(sealed) }, facts, place, key)

    /** Two chunks of [padded] encrypted as they should be, under the [tags] the case wants. */
    private fun forge(padded: ByteArray, vararg tags: Int): ByteArray {
        val header = ByteArray(24) { 5 }
        val state = SecretStream.xChaCha20Poly1305InitPull(ByteArray(32) { 7 }.asUByteArray(), header.asUByteArray()).state
        return tags.foldIndexed(byteArrayOf(1) + header) { index, all, tag ->
            val chunk = padded.copyOfRange(index * CHUNK, (index + 1) * CHUNK)
            val data = place.associatedData.asUByteArray()
            all + SecretStream.xChaCha20Poly1305Push(state, chunk.asUByteArray(), data, tag.toUByte()).asByteArray()
        }
    }

    private fun CryptoVectors.AttachmentCase.place() = place(vault, attachment)

    private fun CryptoVectors.GzipCase.place() = place(vault, attachment)

    private fun place(vault: String, attachment: String) =
        AttachmentPlace(Identifier(vault.hexToByteArray()), Identifier(attachment.hexToByteArray()))

    private fun pattern(size: Int) = ByteArray(size) { (it % 251).toByte() }

    private fun zeros(size: Long) = object : RawSource {
        private var left = size

        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
            if (left == 0L) return -1
            val count = minOf(left, byteCount, 8_192)
            sink.write(ByteArray(count.toInt()))
            left -= count
            return count
        }

        override fun close() = Unit
    }.buffered()

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
