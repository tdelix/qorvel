package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.ENVELOPE_BYTES
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEYRING_LABEL
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.NONCE_BYTES
import io.github.zimbrel.qorvel.core.crypto.PaddingTiers
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.aeadOpen
import io.github.zimbrel.qorvel.core.crypto.aeadSeal
import io.github.zimbrel.qorvel.core.crypto.asText
import io.github.zimbrel.qorvel.core.crypto.ed25519PublicKey
import io.github.zimbrel.qorvel.core.crypto.ed25519Sign
import io.github.zimbrel.qorvel.core.crypto.firstKeyring
import io.github.zimbrel.qorvel.core.crypto.insideData
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.pad
import io.github.zimbrel.qorvel.core.crypto.publicKeys
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.readU16
import io.github.zimbrel.qorvel.core.crypto.readU32
import io.github.zimbrel.qorvel.core.crypto.signedJson
import io.github.zimbrel.qorvel.core.crypto.u32
import io.github.zimbrel.qorvel.core.crypto.unpad
import io.github.zimbrel.qorvel.core.crypto.x25519PublicKey
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** A keyring in which a later version wrote more than this one knows, then the one that this version writes after it. */
class KeyringLaterFieldsTest {

    private val vault by lazy { Identifier(randomBytes(Identifier.SIZE)) }
    private val words by lazy { RecoveryKeys.of(SecretBytes(randomBytes(32))) }
    private val tvSealing by lazy { SecretBytes(randomBytes(KEY_BYTES)) }
    private val tvSigning by lazy { SecretBytes(randomBytes(KEY_BYTES)) }
    private val tv by lazy { device("TV", x25519PublicKey(tvSealing), ed25519PublicKey(tvSigning), Identifier.RECOVERY) }
    private val recorder by lazy { device("Recorder", addedBy = Identifier.RECOVERY) }
    private val reader by lazy { KeyringReader(tv.identifier, tvSealing) }

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun aLaterFieldIsNoReasonToRefuse() {
        held().use { assertEquals(2, it.body.devices.size) }
    }

    @Test
    fun whatALaterVersionSaysOfADeviceIsKeptWhenAnotherIsAdded() {
        held().use { held ->
            val next = held.next(signer(), held.body.devices + device("Phone", addedBy = tv.identifier))
            assertEquals(listOf("app", "recorder", null), rolesAfter(held, next))
        }
    }

    @Test
    fun whatALaterVersionSaysOfADeviceIsKeptWhenItIsRevoked() {
        held().use { held ->
            val next = held.next(signer(), held.body.devices.map { if (it.identifier == recorder.identifier) it.revoked(SeenCounters(3)) else it })
            assertEquals(listOf("app", "recorder"), rolesAfter(held, next))
        }
    }

    @Test
    fun whatALaterVersionSaysOfTheVaultIsKept() {
        held().use { held ->
            assertNotNull(held.openNext(held.next(signer()), reader)).use { assertEquals(JsonPrimitive("kept"), it.inside()["later"]) }
        }
    }

    /** Otherwise nothing would have room after it, not even what revokes the one that filled it. */
    @Test
    fun whoeverFillsTheKeyringIsRevokedAllTheSame() {
        held(filling = "x".repeat(520_000)).use { held ->
            val next = held.next(signer(), held.body.devices.map { if (it.identifier == recorder.identifier) it.revoked(SeenCounters(3)) else it })
            assertEquals(listOf("app", "recorder"), rolesAfter(held, next))
            assertTrue(next.size < 5_000, "${next.size} bytes")
        }
    }

    /** Each within what is copied of one, and all of them as much as a keyring holds. */
    @Test
    fun aDeviceIsRevokedFromAKeyringThatAllOfThemFilled() {
        fun full(device: KeyringDevice, text: String) =
            KeyringDevice(device.identifier, device.name, device.platform, device.sealingKey, device.signingKey, device.addedBy, later = JsonObject(mapOf("later" to JsonPrimitive(text))))
        fun sizeOf(devices: List<KeyringDevice>) = KeyringBody(Identifier.RECOVERY, devices, words.publicKeys(), emptyList()).toBytes(1).size
        val each = "x".repeat(900)
        val one = sizeOf(listOf(full(tv, each), full(recorder, each))) - sizeOf(listOf(full(tv, each)))
        val devices = listOf(full(tv, each), full(recorder, each)) + List((MOST_BYTES - sizeOf(listOf(full(tv, each)))) / one - 1) { full(device("Other", addedBy = Identifier.RECOVERY), each) }
        val left = MOST_BYTES - sizeOf(devices)
        assertTrue(left in 0..<one, "$left bytes left")
        // To the last byte.
        val filled = devices.dropLast(left / 20 + 1) + devices.takeLast(left / 20 + 1).map { full(it, each + "x".repeat(if (it === devices.last()) left % 20 else 20)) }
        assertEquals(MOST_BYTES, sizeOf(filled))
        Keyring.openWithWords(firstKeyring(vault, words, filled), vault, words).use { held ->
            val next = held.next(signer(), held.body.devices.map { if (it.identifier == recorder.identifier) it.revoked(SeenCounters(3)) else it })
            assertNotNull(held.openNext(next, reader)).use { keyring ->
                assertEquals(filled.size - 1, keyring.body.devices.count { it.isActive })
                assertTrue(keyring.body.devices.all { it.later.isEmpty() })
            }
        }
    }

    private fun rolesAfter(held: Keyring, next: ByteArray): List<String?> = assertNotNull(held.openNext(next, reader)).use { keyring ->
        keyring.inside().getValue("devices").jsonArray.map { it.jsonObject["role"].asText() }
    }

    /** The first keyring of the TV and the recorder, as a version that knows of roles writes it. */
    private fun held(filling: String = "kept"): Keyring {
        val first = firstKeyring(vault, words, listOf(tv, recorder))
        val known = Keyring.openWithWords(first, vault, words)
        val said = known.use { keyring ->
            val inside = keyring.inside()
            val devices = inside.getValue("devices").jsonArray.zip(listOf("app", "recorder")) { device, role ->
                JsonObject(device.jsonObject + ("role" to JsonPrimitive(role)))
            }
            keyring.withInside(JsonObject(inside + ("devices" to JsonArray(devices)) + ("later" to JsonPrimitive(filling))))
        }
        return Keyring.openWithWords(said, vault, words)
    }

    private fun signer() = KeyringSigner(tv.identifier, tvSigning)

    private fun device(
        name: String,
        sealingKey: ByteArray = x25519PublicKey(SecretBytes(randomBytes(KEY_BYTES))),
        signingKey: ByteArray = ed25519PublicKey(SecretBytes(randomBytes(KEY_BYTES))),
        addedBy: Identifier,
    ) = KeyringDevice(Identifier(randomBytes(Identifier.SIZE)), name, "android-tv", sealingKey, signingKey, addedBy)

    // --- the private part as it is written

    private val Keyring.nonceAt: Int get() = HEAD_BYTES + Short.SIZE_BYTES + readU16(bytes, HEAD_BYTES) * (Identifier.SIZE + ENVELOPE_BYTES)

    private fun Keyring.inside(): JsonObject {
        val sealedAt = nonceAt + NONCE_BYTES + Int.SIZE_BYTES
        val sealed = bytes.copyOfRange(sealedAt, sealedAt + readU32(bytes, sealedAt - Int.SIZE_BYTES).toInt())
        val nonce = bytes.copyOfRange(nonceAt, nonceAt + NONCE_BYTES)
        return assertNotNull(signedJson(unpad(aeadOpen(vaultKey, nonce, insideData(bytes.copyOf(HEAD_BYTES)), sealed), PaddingTiers.ENTRY)))
    }

    /** This keyring with another private part, signed by the 24 words. */
    private fun Keyring.withInside(body: JsonObject): ByteArray {
        val nonce = randomBytes(NONCE_BYTES)
        val sealed = aeadSeal(vaultKey, nonce, insideData(bytes.copyOf(HEAD_BYTES)), pad(body.toString().encodeToByteArray(), PaddingTiers.ENTRY))
        val unsigned = bytes.copyOf(nonceAt) + nonce + u32(sealed.size.toLong()) + sealed
        return unsigned + words.signingPair().use { ed25519Sign(it.privateKey, KEYRING_LABEL.encodeToByteArray() + unsigned) }
    }

    private companion object {
        /** What the largest size holds. */
        const val MOST_BYTES = 524_287

        /** All that comes before the count of the envelopes. */
        const val HEAD_BYTES = 57
    }
}
