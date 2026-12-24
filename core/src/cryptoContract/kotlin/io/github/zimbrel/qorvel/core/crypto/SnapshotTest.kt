@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.secretstream.SecretStream
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

/** Snapshots against the shared vectors, which give the parts of the attachment: it is mostly padding. */
class SnapshotTest {
    private val vectors = CryptoVectors.shared

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun snapshotsOfTheVectorsAreRead() {
        assertEquals(3, vectors.snapshot.size)
        vectors.snapshot.forEach { case ->
            assertEquals(case.sha256, sha256(case.content()).toHexString(), case.name)
            val header = case.openHeader()
            assertEquals(case.epoch, header.epoch, case.name)
            assertEquals(case.epoch, signedEpoch(case.header.hexToByteArray()), case.name)
            assertEquals(case.author, header.author.toString(), case.name)
            assertEquals(case.attachment, header.attachment.identifier.toString(), case.name)
            assertEquals(case.covered, header.covered.toJson(), case.name)
            assertEquals(case.state, case.openState(header), case.name)
            assertEquals("SnapshotHeader(${case.attachment})", "$header")
        }
    }

    @Test
    fun aHeaderIsWrittenAsInTheVectors() = vectors.snapshot.forEach { case ->
        val header = case.openHeader()
        val body = snapshotBody(header.author, header.covered, header.attachment)
        assertEquals(case.body.hexToByteArray().decodeToString(), body.decodeToString(), case.name)
        val place = snapshotPlace(Identifier(case.vault.hexToByteArray()), header.attachment.identifier, case.epoch)
        val sealed = sealSigned(body, place, SecretBytes(case.vaultKey.hexToByteArray()), SecretBytes(case.authorSeed.hexToByteArray()), case.nonce.hexToByteArray())
        assertContentEquals(case.header.hexToByteArray(), sealed, case.name)
    }

    @Test
    fun whatIsNotASnapshotOfTheVaultIsRefused() {
        assertEquals(33, vectors.snapshotRefused.size)
        vectors.snapshotRefused.forEach { case ->
            if (case.at == "header") {
                assertRefused(case.error, case.name) { case.openHeader() }
            } else {
                val header = case.openHeader()
                assertRefused(case.error, case.name) { case.openState(header) }
            }
        }
    }

    @Test
    fun whatIsWrittenIsRead() = keyring().use { keyring ->
        val state = JsonArray(List(2_000) { JsonObject(mapOf("record" to JsonPrimitive("channel_meta/S/$it"), "value" to JsonPrimitive("fictive-secret-$it"))) })
        val author = keyring.body.devices.first().identifier
        val covered = mapOf(author to SeenCounters(9, listOf(2L..4L)))
        val seed = SecretBytes(vectors.keyring.first { it.signer == author.toString() }.signerSeed.hexToByteArray())
        val sealed = sealSnapshot(keyring, author, seed, covered, state)
        val header = openSnapshotHeader(sealed.header, keyring.vault, keyring.vaultKey, keyring::signingKeyOf)
        assertEquals(author, header.author)
        assertEquals(covered, header.covered)
        assertEquals(sealed.identifier, header.attachment.identifier)
        assertEquals(state, openSnapshotState(sealed.content, header, keyring.vault, keyring.vaultKey))
        assertFalse("fictive-secret" in sealed.content.decodeToString())
        assertNotEquals(sealed.identifier, sealSnapshot(keyring, author, seed, covered, state).identifier, "each has its own attachment")

        val long = JsonArray(listOf(JsonPrimitive("x".repeat(MOST_STATE_BYTES.toInt()))))
        assertRefused("tooLarge", "a state no device would read") { sealSnapshot(keyring, author, seed, covered, long) }
        val gaps = SeenCounters(100_000, (1L..20_000L).map { it * 3..it * 3 })
        assertRefused("tooLarge", "a header no storage would take") { sealSnapshot(keyring, author, seed, mapOf(author to gaps), state) }
    }

    /** As the first device of the vectors keeps it. */
    private fun keyring(): Keyring {
        val case = vectors.keyring.first()
        val reader = case.readers.first { it.id == vectors.keyring[1].signer }
        val sealed = case.sealed.hexToByteArray()
        return Keyring.reopen(
            sealed, sha256(sealed), Identifier(case.vault.hexToByteArray()),
            KeyringReader(Identifier(reader.id.hexToByteArray()), SecretBytes(reader.x25519Private.hexToByteArray())),
        )
    }

    private fun CryptoVectors.SnapshotCase.openHeader(): SnapshotHeader =
        openSnapshotHeader(header.hexToByteArray(), Identifier(vault.hexToByteArray()), SecretBytes(vaultKey.hexToByteArray())) { device ->
            authorPublic.hexToByteArray().takeIf { "$device" == author }
        }

    private fun CryptoVectors.SnapshotCase.openState(header: SnapshotHeader): JsonArray =
        openSnapshotState(content(), header, Identifier(vault.hexToByteArray()), SecretBytes(vaultKey.hexToByteArray()))

    /** The attachment, short enough to stand in one chunk. */
    private fun CryptoVectors.SnapshotCase.content(): ByteArray {
        val compressed = gzip.hexToByteArray()
        val padded = pad(compressed, PaddingTiers.ATTACHMENT)
        val place = AttachmentPlace(Identifier(vault.hexToByteArray()), Identifier(attachment.hexToByteArray()))
        val state = SecretStream.xChaCha20Poly1305InitPull(fileKey.hexToByteArray().asUByteArray(), stream.hexToByteArray().asUByteArray()).state
        val chunk = SecretStream.xChaCha20Poly1305Push(state, padded.asUByteArray(), place.associatedData.asUByteArray(), 3u)
        return byteArrayOf(1) + stream.hexToByteArray() + chunk.asByteArray()
    }
}
