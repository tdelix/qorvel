@file:OptIn(ExperimentalUnsignedTypes::class)

package io.github.zimbrel.qorvel.core.crypto

import com.ionspin.kotlin.crypto.secretstream.SecretStream
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val CHUNK = 65_536

/** Backup files against the shared vectors, whose parts are given: a file is too long to be written there. */
class BackupTest {
    private val vectors = CryptoVectors.shared

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun theWordsAloneOpenTheFilesOfTheVectors() {
        assertEquals(5, vectors.backup.size)
        vectors.backup.forEach { case ->
            val file = case.file()
            assertEquals(case.size, file.size, case.name)
            assertEquals(case.sha256, sha256(file).toHexString(), case.name)
            case.open(file).use { backup ->
                assertEquals(case.author, backup.author.toString(), case.name)
                assertEquals(case.covered, JsonObject(backup.covered.entries.associate { (device, seen) -> "$device" to seen.toJson() }), case.name)
                assertEquals(case.state, backup.state, case.name)
                assertEquals(case.epoch, backup.keyring.epoch, case.name)
                assertEquals("Backup(hidden)", "$backup")
            }
        }
    }

    @Test
    fun whatIsNotABackupOfTheVaultIsRefused() {
        assertEquals(50, vectors.backupRefused.size)
        vectors.backupRefused.forEach { case -> assertRefused(case.error, case.name) { case.open(case.file()).close() } }
    }

    @Test
    fun whatIsWrittenIsRead() {
        val state = JsonArray(List(2_000) { JsonObject(mapOf("record" to JsonPrimitive("channel_meta/S/$it"), "value" to JsonPrimitive("fictive-secret-$it"))) })
        listOf(1 to 0, 3 to 0, 3 to 3).forEach { (version, held) ->
            keyring(version).use { keyring ->
                val file = write(keyring, state)
                words(version).use { words ->
                    openBackup(Buffer().apply { write(file) }, words, held.takeIf { it > 0 }?.let(::keyring)).use {
                        assertEquals(state, it.state)
                        assertEquals(mapOf(it.author to SeenCounters(7)), it.covered)
                        assertEquals(keyring.hash.toHexString(), it.keyring.hash.toHexString())
                    }
                }
                val other = write(keyring, state)
                assertFalse(file.copyOfRange(27, 43).contentEquals(other.copyOfRange(27, 43)), "each file has its own attachment")
                assertFalse("fictive-secret" in file.decodeToString())
            }
        }
    }

    /** Its length once compressed says nothing of what comes out. */
    @Test
    fun moreThanADeviceCanReadIsNeitherWrittenNorRead() {
        val case = vectors.backup.first()
        val zeros = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { gzip -> repeat(33) { gzip.write(ByteArray(1024 * 1024)) } } }.toByteArray()
        assertTrue(zeros.size < CHUNK)
        assertRefused("tooLarge", "33 MiB of zeros") { case.open(case.file(zeros)).close() }
        keyring(1).use { assertRefused("tooLarge", "written") { write(it, JsonArray(listOf(JsonPrimitive("x".repeat(MOST_BACKUP_BYTES.toInt()))))) } }
    }

    private fun write(keyring: Keyring, state: JsonArray): ByteArray {
        val author = keyring.body.devices.first().identifier
        val seed = vectors.keyring.first { it.signer == author.toString() }.signerSeed
        return Buffer().also { sealBackup(it, keyring, author, SecretBytes(seed.hexToByteArray()), mapOf(author to SeenCounters(7)), state) }.readByteArray()
    }

    private fun words(version: Int) = RecoveryKeys.of(SecretBytes(vectors.keyring[version - 1].words.hexToByteArray()))

    /** As the first device of the vectors keeps it. */
    private fun keyring(version: Int): Keyring {
        val case = vectors.keyring[version - 1]
        val reader = case.readers.first { it.id == vectors.keyring[1].signer }
        val sealed = case.sealed.hexToByteArray()
        return Keyring.reopen(
            sealed, sha256(sealed), Identifier(case.vault.hexToByteArray()),
            KeyringReader(Identifier(reader.id.hexToByteArray()), SecretBytes(reader.x25519Private.hexToByteArray())),
        )
    }

    private fun CryptoVectors.BackupCase.open(file: ByteArray): Backup =
        RecoveryKeys.of(SecretBytes(words.hexToByteArray())).use { keys -> openBackup(Buffer().apply { write(file) }, keys, held.takeIf { it > 0 }?.let(::keyring)) }

    /** The file whose parts these are, [content] being that of the case or another one. */
    private fun CryptoVectors.BackupCase.file(content: ByteArray = this.content.hexToByteArray()): ByteArray {
        val visible = head.hexToByteArray()
        val padded = content.copyOf(maxOf(paddedSize, content.size + 1)).also { it[content.size] = mark.toByte() }
        val place = AttachmentPlace(Identifier(visible.copyOfRange(7, 23)), Identifier(visible.copyOfRange(27, 43)))
        val state = SecretStream.xChaCha20Poly1305InitPull(fileKey.hexToByteArray().asUByteArray(), header.hexToByteArray().asUByteArray()).state
        val last = padded.size / CHUNK - 1
        val whole = (0..last).fold(visible + 1 + header.hexToByteArray()) { file, index ->
            val tag: UByte = if (index == last) 3u else 0u
            val chunk = padded.copyOfRange(index * CHUNK, (index + 1) * CHUNK)
            file + SecretStream.xChaCha20Poly1305Push(state, chunk.asUByteArray(), place.associatedData.asUByteArray(), tag).asByteArray()
        }
        flip?.let { whole[it] = (whole[it].toInt() xor 1).toByte() }
        return whole.copyOf(cut ?: whole.size) + append.hexToByteArray()
    }
}
