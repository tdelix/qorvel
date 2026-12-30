package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest

/** Ed25519 against RFC 8032, and against the signatures on which implementations are known to disagree. */
class Ed25519Test {

    private val vectors = CryptoVectors.shared

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun theSeedGivesThePublishedKeyAndSignature() {
        assertEquals(listOf(0, 1, 2, 1023, 64), vectors.ed25519.map { it.message.length / 2 }, "message sizes of the five cases")
        vectors.ed25519.forEach { case ->
            val seed = SecretBytes(case.seed.hexToByteArray())
            assertEquals(case.public, ed25519PublicKey(seed).toHexString(), case.name)
            assertEquals(case.signature, ed25519Sign(seed, case.message.hexToByteArray()).toHexString(), case.name)
        }
    }

    @Test
    fun signingLeavesTheSeedOfItsCallerAsItWas() {
        val seed = ByteArray(32) { it.toByte() }
        ed25519Sign(SecretBytes(seed), ByteArray(3))
        assertContentEquals(ByteArray(32) { it.toByte() }, seed)
    }

    @Test
    fun theVerdictIsTheOneEveryDeviceGives() {
        assertEquals(17, vectors.ed25519Verify.size)
        assertEquals(2, vectors.ed25519Verify.count { it.valid })
        vectors.ed25519Verify.forEach {
            val verdict = ed25519Verify(it.public.hexToByteArray(), it.message.hexToByteArray(), it.signature.hexToByteArray())
            assertEquals(it.valid, verdict, it.name)
        }
    }

    /** The native code would read past the end of a shorter one. */
    @Test
    fun aKeyOrASignatureOfAnotherSizeNeverReachesTheLibrary() {
        val case = vectors.ed25519.first()
        val (public, signature) = case.public.hexToByteArray() to case.signature.hexToByteArray()
        assertFalse(ed25519Verify(public.copyOf(31), ByteArray(0), signature))
        assertFalse(ed25519Verify(public, ByteArray(0), signature.copyOf(63)))
        assertFalse(ed25519Verify(public, ByteArray(0), signature + 0))
        assertFailsWith<IllegalArgumentException> { ed25519Sign(SecretBytes(ByteArray(64)), ByteArray(0)) }
    }
}
