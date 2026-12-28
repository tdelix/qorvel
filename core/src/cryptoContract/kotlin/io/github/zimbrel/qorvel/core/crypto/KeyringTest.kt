package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** The keyring against the shared vectors: a vault whose devices come and go, and everything that must not take their place. */
class KeyringTest {

    private val life = CryptoVectors.shared.keyring
    private val refused = CryptoVectors.shared.keyringRefused
    private val vault = Identifier(life.first().vault.hexToByteArray())

    /** The device that is there from the first version to the last. */
    private val tv = life.first().readers.single { it.id != Identifier.RECOVERY.toString() }.toReader()

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    // --- reading

    @Test
    fun everyVersionIsReadByAllItIsSealedTo() {
        assertEquals(listOf(1L to 1L, 2L to 1L, 3L to 2L, 4L to 3L, 5L to 3L), life.map { it.version to it.epoch })
        assertEquals(listOf(2, 3, 2, 2, 3), life.map { it.readers.size })
        var held = first()
        life.forEach { case ->
            case.readers.forEach { reader ->
                val keyring = if (case.version == 1L) first() else held.openNext(case.sealed.hexToByteArray(), reader.toReader())!!
                assertEquals(case.version, keyring.version, case.name)
                assertEquals(case.epoch, keyring.epoch, case.name)
                assertEquals(case.vaultKey, keyring.vaultKey.read { it.toHexString() }, case.name)
                assertEquals(case.sha256, keyring.hash.toHexString(), case.name)
                assertEquals(case.signer, keyring.body.signer.toString(), case.name)
                assertEquals(case.inside, keyring.body.toBytes(case.epoch).toHexString(), case.name)
            }
            held = heldAt(case.version.toInt())
        }
    }

    @Test
    fun whatAKeyringSaysOfItsDevices() {
        val (tvThere, lost, phone) = heldAt(5).body.devices
        assertEquals(listOf("Living room", "Bedroom", "Phone é"), listOf(tvThere, lost, phone).map { it.name })
        assertEquals(listOf("android-tv", "fire-tv", "android"), listOf(tvThere, lost, phone).map { it.platform })
        assertEquals(listOf(true, false, true), listOf(tvThere, lost, phone).map { it.isActive })
        assertEquals(listOf(Identifier.RECOVERY, tvThere.identifier, Identifier.RECOVERY), listOf(tvThere, lost, phone).map { it.addedBy })
        assertEquals(SeenCounters(12, listOf(3L..4L, 9L..9L)), lost.seen)
        assertNull(heldAt(5).signingKeyOf(lost.identifier))
        assertContentEquals(phone.signingKey, heldAt(5).signingKeyOf(phone.identifier))
    }

    @Test
    fun everythingThatDoesNotFollowIsRefusedByItsOwnCheck() {
        val errors = setOf(
            "version", "length", "content", "vault", "rollback", "fork", "gap", "chain", "epoch", "recipients", "decryption", "padding", "author",
            "signature", "returned",
        )
        assertEquals(errors, refused.map { it.error }.toSet())
        refused.forEach { case ->
            assertRefused(case.error, case.name) {
                val sealed = case.sealed.hexToByteArray()
                val reader = KeyringReader(Identifier(case.reader.hexToByteArray()), secret(case.x25519Private))
                if (case.held == 0) Keyring.openWithWords(sealed, vault, words(life[0])) else heldAt(case.held).openNext(sealed, reader)
            }
        }
    }

    /** Whoever is not among the envelopes was left out. One that is, and finds others than those listed, holds no keyring at all. */
    @Test
    fun onlyAReaderWithoutAnEnvelopeIsLeftOut() {
        val cases = refused.filter { it.error == "recipients" }
        assertEquals(setOf(true, false), cases.map { it.leftOut }.toSet())
        val branches = cases.associate { case ->
            val reader = KeyringReader(Identifier(case.reader.hexToByteArray()), secret(case.x25519Private))
            case.name to KeyringBranch.read(heldAt(case.held), listOf(case.sealed.hexToByteArray()), reader)
        }
        assertEquals(cases.associate { it.name to it.leftOut }, branches.mapValues { it.value != null })
        branches.forEach { (name, branch) -> assertNull(branch?.last, name) }
    }

    @Test
    fun whatAnotherVersionSaidIsWrittenAgain() {
        (CryptoVectors.shared.keyringLater + CryptoVectors.shared.keyringLimits).forEach { case ->
            val inside = case.inside.hexToByteArray()
            if (case.written == null) assertRefused("content", case.name) { KeyringBody.parse(inside, case.epoch) }
            else assertEquals(case.written, KeyringBody.parse(inside, case.epoch).toBytes(case.epoch).toHexString(), case.name)
        }
    }

    @Test
    fun aKeyringAtItsLimitsIsRead() {
        CryptoVectors.shared.keyringAccepted.forEach { case ->
            val reader = KeyringReader(Identifier(case.reader.hexToByteArray()), secret(case.x25519Private))
            val keyring = assertNotNull(heldAt(case.held).openNext(case.sealed.hexToByteArray(), reader), case.name)
            assertEquals(case.devices to case.epoch, keyring.body.devices.size to keyring.epoch, case.name)
        }
    }

    @Test
    fun aDeviceThatAnotherOneLetInStartsFromWhatThatOneSigned() {
        val cases = CryptoVectors.shared.keyringFromHost
        assertEquals(setOf(null, "vault", "recipients", "decryption", "author", "content", "signature"), cases.map { it.error }.toSet())
        cases.forEach { case ->
            val guest = case.guest.toKeys()
            val reader = KeyringReader(guest.identifier, secret(case.x25519Private))
            fun open() = Keyring.openFromHost(case.sealed.hexToByteArray(), Identifier(case.vault.hexToByteArray()), case.host.toKeys(), guest, reader)
            if (case.error == null) assertContentEquals(guest.signingKey, open().signingKeyOf(guest.identifier), case.name)
            else assertRefused(case.error, case.name) { open() }
        }
    }

    @Test
    fun theKeyringHeldIsNoNews() {
        assertNull(heldAt(3).openNext(life[2].sealed.hexToByteArray(), tv))
    }

    /** What a device that left and one that never was there have in common: nothing in the keyring is for them. */
    @Test
    fun aRevokedDeviceReadsNothingMore() {
        val lost = life[1].readers.single { reader -> life[0].readers.none { it.id == reader.id } }.toReader()
        val held = assertNotNull(heldAt(1).openNext(life[1].sealed.hexToByteArray(), lost))
        assertRefused("recipients", "revoked") { held.openNext(life[2].sealed.hexToByteArray(), lost) }
    }

    @Test
    fun theWordsInForceAreEnoughToStart() {
        val start = Keyring.openWithWords(life[3].sealed.hexToByteArray(), vault, words(life[3]))
        assertEquals(4, start.version)
        val next = assertNotNull(start.openNext(life[4].sealed.hexToByteArray(), life[4].readers.first().toReader()))
        assertEquals(5, next.version)
        assertEquals(5, Keyring.openWithWords(life[4].sealed.hexToByteArray(), vault, words(life[4])).version)
    }

    @Test
    fun everyEarlierVaultKeyIsFound() {
        val held = heldAt(5)
        val keys = life.associate { it.epoch to it.vaultKey }
        assertEquals(setOf(1L, 2L, 3L), keys.keys)
        keys.forEach { (epoch, key) -> assertEquals(key, held.vaultKeyOf(epoch)!!.use { found -> found.read { it.toHexString() } }) }
        assertNull(held.vaultKeyOf(0))
        assertNull(held.vaultKeyOf(4))
    }

    @Test
    fun theKeyringADeviceKeptIsReadAgainByItsHash() {
        val case = life[2]
        val bytes = case.sealed.hexToByteArray()
        assertEquals(3, Keyring.reopen(bytes, case.sha256.hexToByteArray(), vault, tv).version)
        assertRefused("hash", "another one") { Keyring.reopen(life[1].sealed.hexToByteArray(), case.sha256.hexToByteArray(), vault, tv) }
        assertRefused("vault", "another vault") {
            Keyring.reopen(bytes, case.sha256.hexToByteArray(), Identifier(randomBytes(16)), tv)
        }
    }

    // --- writing

    @Test
    fun theSameDrawsGiveTheBytesOfTheVectors() {
        life.forEach { case ->
            val body = KeyringBody.parse(case.inside.hexToByteArray(), case.epoch)
            val draws = case.random.iterator()
            val random = { size: Int -> draws.next().hexToByteArray().also { assertEquals(size, it.size, case.name) } }
            val written = if (case.version == 1L) {
                firstKeyring(vault, words(case), body.devices, random)
            } else {
                val signer = KeyringSigner(Identifier(case.signer.hexToByteArray()), secret(case.signerSeed))
                heldAt(case.version.toInt() - 1).next(signer, body.devices, words(case).takeIf { case.changesCode }, random)
            }
            assertEquals(case.sealed, written.toHexString(), case.name)
            assertTrue(!draws.hasNext(), case.name)
        }
    }

    @Test
    fun aWrittenKeyringIsReadWhateverIsDrawn() {
        val held = heldAt(1)
        val pair = randomDevice(addedBy = tv.identifier)
        val added = held.next(tvSigner(), held.body.devices + pair)
        assertEquals(listOf(true, true), held.openNext(added, tv)!!.body.devices.map { it.isActive })
        assertTrue(!added.contentEquals(held.next(tvSigner(), held.body.devices + pair)), "two keyrings never draw the same")
        val two = held.openNext(added, tv)!!
        val revoked = two.openNext(two.next(tvSigner(), listOf(two.body.devices[0], pair.revoked(SeenCounters(0)))), tv)!!
        assertEquals(two.epoch + 1, revoked.epoch)
        assertEquals(two.vaultKey.read { it.toHexString() }, revoked.vaultKeyOf(two.epoch)!!.read { it.toHexString() })
    }

    @Test
    fun aWriterIsRefusedWhatAReaderWouldRefuse() {
        val held = heldAt(3)
        val (device, lost) = held.body.devices
        val old = words(life[2])
        val bySignature = old.signingPair()
        val words = KeyringSigner(Identifier.RECOVERY, bySignature.privateKey)
        assertRefused("author", "a device changes the words") { held.next(tvSigner(), newWords = words(life[3])) }
        assertRefused("author", "the key of another") { held.next(KeyringSigner(tv.identifier, bySignature.privateKey)) }
        assertRefused("author", "a revoked device") { held.next(KeyringSigner(lost.identifier, bySignature.privateKey)) }
        assertRefused("returned", "a revoked device comes back") {
            held.next(words, listOf(device, KeyringDevice(lost.identifier, lost.name, lost.platform, lost.sealingKey, lost.signingKey, lost.addedBy)))
        }
        assertRefused("content", "a device goes without a trace") { held.next(words, listOf(device)) }
        assertRefused("content", "a device revokes itself") {
            held.next(tvSigner(), listOf(device.revoked(SeenCounters(1)), lost, randomDevice(tv.identifier)))
        }
        val zero = randomDevice(tv.identifier).run { KeyringDevice(identifier, name, platform, ByteArray(KEY_BYTES), signingKey, addedBy) }
        assertRefused("content", "a key to which nothing can be sealed") { held.next(tvSigner(), listOf(device, lost, zero)) }
        assertRefused("content", "added by another") { held.next(tvSigner(), listOf(device, lost, randomDevice(Identifier.RECOVERY))) }
        assertRefused("content", "no device left") { held.next(words, listOf(device.revoked(SeenCounters(1)), lost)) }
        assertFailsWith<IllegalArgumentException>("the same words again") { held.next(words, newWords = words(life[2])) }
        assertFailsWith<IllegalArgumentException> { firstKeyring(vault, old, emptyList()) }
        val zeroFirst = KeyringDevice(zero.identifier, zero.name, zero.platform, zero.sealingKey, zero.signingKey, Identifier.RECOVERY)
        assertFailsWith<IllegalArgumentException> { firstKeyring(vault, old, listOf(zeroFirst)) }
        assertFailsWith<IllegalArgumentException> { firstKeyring(vault, old, listOf(randomDevice(tv.identifier))) }
    }

    @Test
    fun countersSeenHaveOneForm() {
        listOf(
            5L to listOf(5L..5L), 5L to listOf(0L..1L), 5L to listOf(3L..2L), 9L to listOf(4L..5L, 1L..2L), 9L to listOf(1L..2L, 3L..4L),
            -1L to emptyList(), (1L shl 53) to emptyList(),
        ).forEach { (max, gaps) -> assertFailsWith<IllegalArgumentException>("$max $gaps") { SeenCounters(max, gaps) } }
    }

    @Test
    fun closingWipesTheVaultKeyAndTheTextTellsNothing() {
        val keyring = heldAt(2)
        assertEquals("Keyring($vault, version 2)", keyring.toString())
        assertEquals("KeyringDevice(${tv.identifier})", keyring.body.devices.first().toString())
        keyring.close()
        assertFailsWith<IllegalStateException> { keyring.vaultKey.read { } }
    }

    private fun first() = Keyring.openWithWords(life[0].sealed.hexToByteArray(), vault, words(life[0]))

    /** What the TV holds after [version], every one before having been read in turn. */
    private fun heldAt(version: Int): Keyring =
        life.subList(1, version).fold(first()) { held, case -> held.openNext(case.sealed.hexToByteArray(), tv)!! }

    private fun tvSigner() = KeyringSigner(tv.identifier, secret(life[1].signerSeed))

    private fun randomDevice(addedBy: Identifier) =
        KeyringDevice(Identifier(randomBytes(16)), "New", "android", randomBytes(32), randomBytes(32), addedBy)

    private fun words(case: CryptoVectors.KeyringCase) = secret(case.words).use { RecoveryKeys.of(it) }

    private fun CryptoVectors.ReaderCase.toReader() = KeyringReader(Identifier(id.hexToByteArray()), secret(x25519Private))

    private fun secret(hex: String) = SecretBytes(hex.hexToByteArray())
}
