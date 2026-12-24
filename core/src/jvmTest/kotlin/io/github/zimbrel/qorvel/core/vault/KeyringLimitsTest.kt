package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.assertRefused
import io.github.zimbrel.qorvel.core.crypto.checkFollows
import io.github.zimbrel.qorvel.core.crypto.ed25519PublicKey
import io.github.zimbrel.qorvel.core.crypto.firstKeyring
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.publicKeys
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.x25519PublicKey
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** However full a device makes the keyring, there is always one more that takes this device out, and one more that changes the 24 words. */
class KeyringLimitsTest {

    private val vault by lazy { Identifier(randomBytes(Identifier.SIZE)) }
    private val words by lazy { RecoveryKeys.of(SecretBytes(randomBytes(32))) }
    private val sealing by lazy { SecretBytes(randomBytes(KEY_BYTES)) }
    private val signing by lazy { SecretBytes(randomBytes(KEY_BYTES)) }
    private val tv by lazy { device(sealingKey = x25519PublicKey(sealing), signingKey = ed25519PublicKey(signing)) }
    private val reader by lazy { KeyringReader(tv.identifier, sealing) }

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun whoeverFillsTheKeyringIsRevokedAndTheWordsStillChange() {
        var held = Keyring.openWithWords(firstKeyring(vault, words, listOf(tv)), vault, words)
        fun take(next: ByteArray) {
            held = held.use { assertNotNull(it.openNext(next, reader)) }
        }
        // More epochs than devices could be revoked in, one by one, with as many changes of the words.
        repeat(EPOCHS - 2) { take(held.next(byWords(), isKeyDoubtful = true)) }
        take(held.next(byWords(), held.body.devices + List(DEVICES - 1) { device() }))
        val last = held.body.devices.last()
        take(held.next(byWords(), held.body.devices.map { if (it.identifier in setOf(tv.identifier, last.identifier)) it else it.revoked(MOST_SEEN) }))
        assertEquals(listOf(DEVICES, 2, EPOCHS), listOf(held.body.devices.size, held.body.devices.count { it.isActive }, held.epoch.toInt()))

        take(held.next(KeyringSigner(tv.identifier, signing), held.body.devices.map { if (it.identifier == last.identifier) it.revoked(MOST_SEEN) else it }))
        assertEquals(tv.identifier, held.body.devices.single { it.isActive }.identifier)
        val newWords = RecoveryKeys.of(SecretBytes(randomBytes(32)))
        take(held.next(byWords(), newWords = newWords))
        assertTrue(held.body.recovery.sameAs(newWords.publicKeys()))
        assertTrue(base64Of(held.bytes.size) < REQUEST_BYTES, "${held.bytes.size} bytes")
        held.close()
    }

    /** Filled to the last byte with what this version does not know: that goes first. */
    @Test
    fun whatIsUnknownGivesItsPlaceToARevocation() {
        fun sizeOf(devices: List<KeyringDevice>) = KeyringBody(Identifier.RECOVERY, devices, words.publicKeys(), oldKeys(2)).toBytes(2).size
        val each = "x".repeat(900)
        val recorder = device().saying(each)
        var devices = listOf(tv.saying(each), recorder) + List(DEVICES - 2) { device().saying(each) }
        while (true) {
            val at = devices.indexOfLast { it.isActive }
            val more = devices.mapIndexed { index, it -> if (index == at) it.revoked(MOST_SEEN) else it }
            if (sizeOf(more) > MOST_BYTES || sizeOf(more) < sizeOf(devices)) break
            devices = more
        }
        val left = MOST_BYTES - sizeOf(devices)
        val longer = left / 20 + 1
        assertTrue(longer < devices.size, "$left bytes left")
        val filled = devices.mapIndexed { index, it -> if (index >= longer) it else it.saying(each + "x".repeat(if (index == 0) left % 20 else 20)) }
        assertEquals(MOST_BYTES, sizeOf(filled))
        val first = Keyring.openWithWords(firstKeyring(vault, words, filled.map { it.active() }), vault, words)
        first.use { it.openNext(it.next(byWords(), filled), reader) }!!.use { held ->
            assertTrue(held.body.devices.none { it.later.isEmpty() })
            val next = held.next(KeyringSigner(tv.identifier, signing), held.body.devices.map { if (it.identifier == recorder.identifier) it.revoked(MOST_SEEN) else it })
            assertNotNull(held.openNext(next, reader)).use { keyring ->
                assertEquals(filled.count { it.isActive } - 1, keyring.body.devices.count { it.isActive })
                assertTrue(keyring.body.devices.all { it.later.isEmpty() })
            }
        }
    }

    @Test
    fun aNameTakesNoMoreThan64Bytes() {
        val shown = listOf("x".repeat(64), "é".repeat(32), "\"".repeat(64), "Living room")
        val refused = listOf("", "x".repeat(65), "é".repeat(32) + "x", "x".repeat(500_000), "a\u0000", " ")
        shown.forEach { text -> assertEquals(listOf(text, text), parsed(tv.named(text, text)).devices.single().run { listOf(name, platform) }) }
        refused.forEach { text ->
            listOf(tv.named(text, "android"), tv.named("TV", text)).forEach { assertRefused("content", "${text.length} characters") { parsed(it) } }
        }
        // Half of a character is lost as soon as it is written.
        listOf("\ud800", "TV\udc00", "\udcfa\ud83d").forEach { text ->
            assertFalse(KeyringBody(Identifier.RECOVERY, listOf(tv.named(text, "android")), words.publicKeys(), emptyList()).isSound())
        }
        held(tv).use { held -> assertRefused("content", "written") { held.next(byWords(), held.body.devices + tv.named("x".repeat(65), "android").withOtherKeys()) } }
    }

    @Test
    fun aKeyringHasNoMoreThan256Devices() {
        val devices = listOf(tv) + List(DEVICES - 1) { device() }
        assertEquals(DEVICES, parsed(*devices.toTypedArray()).devices.size)
        assertRefused("content", "active") { parsed(*(devices + device()).toTypedArray()) }
        assertRefused("content", "revoked") { parsed(*(devices + device().revoked(SeenCounters(0))).toTypedArray()) }
    }

    @Test
    fun aRevokedDeviceHasNoMoreThan32Gaps() {
        assertEquals(MOST_SEEN, parsed(tv, device(seen = MOST_SEEN)).devices.last().seen)
        assertRefused("content", "33 gaps") { parsed(tv, device(seen = SeenCounters(HIGHEST, gapsOf(33)))) }
    }

    /** What comes after the gap that is one too many does not count: nothing says that it was missing. */
    @Test
    fun aRevocationStopsBeforeTheGapThatIsTooMany() {
        val gaps = List(40) { 10L * (it + 1)..10L * (it + 1) + 2 }
        assertEquals(SeenCounters(329, gaps.take(32)), device().revoked(SeenCounters(1_000, gaps)).seen)
        assertEquals(SeenCounters(1_000, gaps.take(32)), device().revoked(SeenCounters(1_000, gaps.take(32))).seen)
    }

    /** What the keyring does not count is left aside, and the rest is not lost with it. */
    @Test
    fun whatWasReadOfARevokedDeviceCountsAsFarAsTheKeyringSays() {
        val read = SeenCounters(1_000, List(40) { 10L * (it + 1)..10L * (it + 1) + 2 })
        val (lost, silent, active) = List(3) { device() }
        val said = lost.revoked(read)
        val all = listOf(lost, active).associate { it.identifier to read }
        assertEquals(mapOf(lost.identifier to said.seen), readOfTheRevoked(listOf(said, silent.revoked(SeenCounters(0)), active), all))
        assertEquals(emptyMap(), readOfTheRevoked(listOf(lost.revoked(SeenCounters(0))), all))
    }

    /** The other half is for the 24 words: they let a device in and take another one out, whatever the devices did before. */
    @Test
    fun aDeviceAddsNoneAbove128AndTheWordsDo() {
        val full = listOf(tv) + List(127) { device() }
        val byDevice = KeyringSigner(tv.identifier, signing)
        fun added() = device().addedBy(tv.identifier)
        held(*full.dropLast(1).toTypedArray()).use { held ->
            assertNotNull(held.openNext(held.next(byDevice, held.body.devices + added()), reader)).close()
            assertRefused("content", "two at once") { held.next(byDevice, held.body.devices + added() + added()) }
        }
        held(*full.toTypedArray()).use { held ->
            val more = held.body.devices + added()
            assertRefused("content", "written") { held.next(byDevice, more) }
            assertRefused("content", "read") {
                KeyringBody(tv.identifier, more, held.body.recovery, emptyList()).checkFollows(held.body, sameEpoch = true)
            }
            val revoked = held.body.devices.map { if (it.identifier == full.last().identifier) it.revoked(SeenCounters(3)) else it }
            assertRefused("content", "in the place of a revoked one") { held.next(byDevice, revoked + added()) }
            assertNotNull(held.openNext(held.next(byWords(), revoked + device()), reader)).use { next ->
                assertEquals(129, next.body.devices.size)
                // Above that, a device still takes others out.
                val one = next.body.devices.last { it.identifier != tv.identifier && it.isActive }
                val without = next.body.devices.map { if (it.identifier == one.identifier) it.revoked(SeenCounters(0)) else it }
                assertNotNull(next.openNext(next.next(byDevice, without), reader)).close()
            }
        }
    }

    /** Each new vault key leaves the one before in the keyring, for good. */
    @Test
    fun aDeviceDrawsAKeyOnlyToRevoke() {
        held(tv, device()).use { held ->
            assertRefused("epoch", "written") { held.next(KeyringSigner(tv.identifier, signing), isKeyDoubtful = true) }
            assertRefused("epoch", "read") {
                KeyringBody(tv.identifier, held.body.devices, held.body.recovery, oldKeys(2)).checkFollows(held.body, sameEpoch = false)
            }
            assertNotNull(held.openNext(held.next(byWords(), isKeyDoubtful = true), reader)).close()
        }
    }

    private fun held(vararg devices: KeyringDevice) = Keyring.openWithWords(firstKeyring(vault, words, devices.toList()), vault, words)

    private fun byWords() = KeyringSigner(Identifier.RECOVERY, words.signingPair().privateKey)

    /** The private part that lists [devices], as it is read. */
    private fun parsed(vararg devices: KeyringDevice) =
        KeyringBody.parse(KeyringBody(Identifier.RECOVERY, devices.toList(), words.publicKeys(), emptyList()).toBytes(1), 1)

    private fun oldKeys(epoch: Int) = List(epoch - 1) { ByteArray(72) }

    /** A name and a platform as long as they get, once in JSON. */
    private fun device(
        sealingKey: ByteArray = randomBytes(KEY_BYTES),
        signingKey: ByteArray = randomBytes(KEY_BYTES),
        seen: SeenCounters? = null,
    ) = KeyringDevice(Identifier(randomBytes(Identifier.SIZE)), "\"".repeat(64), "\\".repeat(64), sealingKey, signingKey, Identifier.RECOVERY, seen)

    private fun KeyringDevice.named(name: String, platform: String) = KeyringDevice(identifier, name, platform, sealingKey, signingKey, addedBy, seen)

    private fun KeyringDevice.withOtherKeys() = device().named(name, platform)

    private fun KeyringDevice.addedBy(device: Identifier) = KeyringDevice(identifier, name, platform, sealingKey, signingKey, device)

    private fun KeyringDevice.active() = KeyringDevice(identifier, name, platform, sealingKey, signingKey, addedBy, later = later)

    private fun KeyringDevice.saying(text: String) =
        KeyringDevice(identifier, name, platform, sealingKey, signingKey, addedBy, seen, JsonObject(mapOf("later" to JsonPrimitive(text))))

    private fun base64Of(bytes: Int) = (bytes * 4 + 2) / 3

    private companion object {
        const val DEVICES = 256
        const val EPOCHS = 512
        const val HIGHEST = (1L shl 53) - 1

        /** What the largest size holds. */
        const val MOST_BYTES = 524_287

        /** What a storage takes in one request. */
        const val REQUEST_BYTES = 1_048_576

        /** As many digits as they get. */
        fun gapsOf(count: Int) = List(count) { HIGHEST - 4L * (count - it)..HIGHEST - 4L * (count - it) + 1 }

        val MOST_SEEN = SeenCounters(HIGHEST, gapsOf(32))
    }
}
