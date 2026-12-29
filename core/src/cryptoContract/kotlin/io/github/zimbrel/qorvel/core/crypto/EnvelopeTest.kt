package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Envelopes to a public key against the shared vectors, and what they stand on against RFC 7748 and the XChaCha20 draft. */
class EnvelopeTest {

    private val vectors = CryptoVectors.shared

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun x25519GivesThePublishedSecrets() {
        assertEquals(3, vectors.x25519.size)
        vectors.x25519.forEach { case ->
            assertEquals(case.shared, x25519(secret(case.private), case.public.hexToByteArray()).read { it.toHexString() }, case.name)
        }
    }

    @Test
    fun aPublicKeyOfLowOrderIsRefusedByTheWriterToo() {
        assertEquals(14, vectors.x25519LowOrder.size)
        val case = vectors.seal.first()
        assertFalse(isLowOrder(case.recipientPublic.hexToByteArray()))
        vectors.x25519LowOrder.forEach {
            assertTrue(isLowOrder(it.public.hexToByteArray()), it.name)
            assertRefused("publicKey", it.name) { sealEnvelope(secret(case.key), it.public.hexToByteArray(), case.purpose()) }
        }
    }

    @Test
    fun xChaCha20Poly1305GivesThePublishedBytes() {
        val case = vectors.xchacha20Poly1305.single()
        val sealed = aeadSeal(secret(case.key), case.nonce.hexToByteArray(), case.ad.hexToByteArray(), case.plain.hexToByteArray())
        assertEquals(case.sealed, sealed.toHexString())
        assertEquals(case.plain, aeadOpen(secret(case.key), case.nonce.hexToByteArray(), case.ad.hexToByteArray(), sealed).toHexString())
    }

    @Test
    fun knownRandomBytesGiveTheEnvelopeOfTheVectors() {
        assertEquals(setOf(1, 2, 3), vectors.seal.map { it.usage }.toSet())
        vectors.seal.forEach { case ->
            assertEquals(case.recipientPublic, x25519PublicKey(secret(case.recipientPrivate)).toHexString(), case.name)
            val envelope = sealEnvelope(
                secret(case.key), case.recipientPublic.hexToByteArray(), case.purpose(), secret(case.ephemeralPrivate),
                case.nonce.hexToByteArray(),
            )
            assertEquals(case.sealed, envelope.toHexString(), case.name)
        }
    }

    @Test
    fun thePrivateKeyOfTheRecipientOpensIt() {
        vectors.seal.forEach { case ->
            val key = openEnvelope(case.sealed.hexToByteArray(), secret(case.recipientPrivate), case.purpose())
            assertEquals(case.key, key.read { it.toHexString() }, case.name)
        }
    }

    @Test
    fun everyChangeIsRefusedByItsOwnCheck() {
        assertEquals(setOf("version", "length", "publicKey", "decryption"), vectors.sealRefused.map { it.error }.toSet())
        vectors.sealRefused.forEach { case ->
            assertRefused(case.error, case.name) {
                val purpose = purpose(case.vault, case.epoch, case.recipient, case.usage)
                openEnvelope(case.sealed.hexToByteArray(), secret(case.recipientPrivate), purpose)
            }
        }
    }

    @Test
    fun twoEnvelopesOfOneKeyShareNothing() {
        val case = vectors.seal.first()
        val (one, other) = List(2) { sealEnvelope(secret(case.key), case.recipientPublic.hexToByteArray(), case.purpose()) }
        listOf(1..32, 33..56, 57..104).forEach { assertNotEquals(one.slice(it), other.slice(it)) }
        listOf(one, other).forEach { envelope ->
            assertEquals(case.key, openEnvelope(envelope, secret(case.recipientPrivate), case.purpose()).read { it.toHexString() })
        }
    }

    /** The native code would read past the end of a shorter one. */
    @Test
    fun aKeyOrANonceOfAnotherSizeNeverReachesTheLibrary() {
        val case = vectors.seal.first()
        val short = SecretBytes(ByteArray(31))
        val public = case.recipientPublic.hexToByteArray()
        assertFailsWith<IllegalArgumentException> { sealEnvelope(short, public, case.purpose()) }
        assertFailsWith<IllegalArgumentException> { sealEnvelope(secret(case.key), public.copyOf(31), case.purpose()) }
        assertFailsWith<IllegalArgumentException> { openEnvelope(case.sealed.hexToByteArray(), short, case.purpose()) }
        assertFailsWith<IllegalArgumentException> { aeadSeal(short, ByteArray(24), ByteArray(0), ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { aeadOpen(secret(case.key), ByteArray(23), ByteArray(0), ByteArray(16)) }
        assertRefused("length", "shorter than a tag") { aeadOpen(secret(case.key), ByteArray(24), ByteArray(0), ByteArray(15)) }
    }

    @Test
    fun theIdentifierOfTheRecoveryKeyIsNoDevice() {
        assertFailsWith<IllegalArgumentException> { EnvelopePurpose.vaultKeyToDevice(Identifier.RECOVERY, 1, Identifier.RECOVERY) }
    }

    private fun CryptoVectors.SealCase.purpose() = purpose(vault, epoch, recipient, usage)

    private fun purpose(vault: String, epoch: Long, recipient: String, usage: Int): EnvelopePurpose {
        val of = Identifier(vault.hexToByteArray())
        val to = Identifier(recipient.hexToByteArray())
        return when (usage) {
            1 -> EnvelopePurpose.vaultKeyToDevice(of, epoch, to)
            2 -> EnvelopePurpose.vaultKeyToRecovery(of, epoch).also { assertEquals(Identifier.RECOVERY, to) }
            else -> EnvelopePurpose.backupKeyToRecovery(of, epoch).also { assertEquals(Identifier.RECOVERY, to) }
        }
    }

    private fun secret(hex: String) = SecretBytes(hex.hexToByteArray())
}
