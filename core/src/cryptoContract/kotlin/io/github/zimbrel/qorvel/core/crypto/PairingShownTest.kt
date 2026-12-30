package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** Pairing by a QR code that the new device shows, against its shared vectors: over the local network, and with the address of the storage typed. */
class PairingShownTest {
    private val vectors = CryptoVectors.pairingShown
    private val attempts = vectors.attempts

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun theSameDrawsGiveTheMessagesOfTheVectorsAndOneCodeOnBothSides() {
        assertEquals(setOf(LAN, TYPED), attempts.map { it.case }.toSet())
        assertEquals(attempts[0].link, attempts[1].link, "one code for both ways")
        attempts.forEach { case ->
            val shown = case.shown()
            assertEquals(case.link, shown.link, case.name)
            val host = case.host()
            assertEquals(case.lan, host.lanMessage?.toHexString(), case.name)
            assertNull(host.link, case.name)
            assertEquals(case.mailbox, host.mailbox.toString(), case.name)
            val guest = case.guest(shown)
            assertEquals(case.mailbox, guest.mailbox.toString(), case.name)
            assertEquals(case.origin, guest.origin?.value, case.name)
            assertEquals(case.commitment, guest.commitment.toHexString(), case.name)
            val response = host.answer(guest.commitment)
            assertEquals(case.response, response.toHexString(), case.name)
            val reveal = guest.reveal(response)
            assertEquals(case.reveal, reveal.toHexString(), case.name)

            val onHost = host.agree(reveal)
            val onGuest = guest.agree()
            assertEquals(listOf(case.code, case.code), listOf(onHost.code, onGuest.code), case.name)
            assertEquals(case.enrolmentTokenSha256, onHost.accept().enrolmentTokenHash.toHexString(), case.name)
            assertTrue(onGuest.asksUser, case.name)
            assertFailsWith<IllegalStateException>(case.name) { onGuest.join() }
            assertEquals(case.enrolmentToken, onGuest.join(userSaidYes = true).enrolmentToken.read { it.toHexString() }, case.name)
        }
    }

    @Test
    fun aCodeSaysWhereItsDeviceListens() = vectors.links.forEach { case ->
        val read = ShownLink.parse(case.link)
        assertEquals(case.port to case.address, (read.at?.port ?: 0) to read.at?.address?.toHexString().orEmpty(), case.name)
        assertEquals(case.link, read.toText(), case.name)
    }

    @Test
    fun aCodeThatIsNotThatOfANewDeviceIsRefused() {
        assertEquals(setOf("content", "length", "version", "case", "port", "address", "publicKey"), vectors.linkRefused.map { it.error }.toSet())
        vectors.linkRefused.forEach { case -> assertRefused(case.error, case.name) { ShownLink.parse(case.link) } }
    }

    @Test
    fun whatIsNotTheMessageOfTheHostIsDroppedAndLeavesTheCodeGood() {
        val case = attempts[0]
        val shown = case.shown()
        assertEquals(setOf("version", "length", "publicKey", "decryption", "content"), vectors.lanRefused.map { it.error }.toSet())
        vectors.lanRefused.forEach { refused -> assertRefused(refused.error, refused.name) { shown.heard(refused.message.hexToByteArray()) } }
        vectors.lanLongest.forEach { shown.heard(it.message.hexToByteArray()).close() }
        // Given up before anything was left, they used up nothing.
        shown.typed(StorageOrigin(case.origin)).close()
        assertEquals(case.commitment, case.guest(shown).commitment.toHexString())
    }

    @Test
    fun aMessageThatIsNotTheRightOneEndsTheAttempt() {
        val errors = setOf("version", "length", "publicKey", "decryption", "content", "commitment", "known", "shownKey")
        assertEquals(errors, vectors.refused.map { it.error }.toSet())
        assertEquals(setOf(0, 1), vectors.refused.map { it.pairing }.toSet())
        vectors.refused.forEach { case ->
            val pairing = attempts[case.pairing]
            val name = "${case.pairing}, ${case.step}: ${case.name}"
            val message = case.message.hexToByteArray()
            if (case.step == "response") {
                val guest = pairing.guest()
                assertRefused(case.error, name) { guest.reveal(message) }
                assertFailsWith<IllegalStateException>(name) { guest.reveal(pairing.response.hexToByteArray()) }
            } else {
                val host = pairing.host(others = case.known.map { it.toKeyringDevice() })
                if (case.step == "reveal") {
                    host.answer((case.commitment ?: pairing.commitment).hexToByteArray())
                    assertRefused(case.error, name) { host.agree(message) }
                } else {
                    assertRefused(case.error, name) { host.answer(message) }
                }
                assertFailsWith<IllegalStateException>(name) { host.agree(pairing.reveal.hexToByteArray()) }
            }
        }
    }

    /** A picture of the code gives all that a false host needs, and a false code all that a false device does. */
    @Test
    fun someoneInTheMiddleMakesTheCodesDiffer() {
        assertEquals(setOf(0, 1), vectors.inTheMiddle.map { it.pairing }.toSet())
        vectors.inTheMiddle.forEach { case ->
            val pairing = attempts[case.pairing]
            val host = pairing.host(link = case.link!!)
            host.answer(case.toHost[0].hexToByteArray())
            val onHost = host.agree(case.toHost[1].hexToByteArray())
            val guest = pairing.guest(lan = case.lan)
            guest.reveal(case.toGuest.hexToByteArray())
            val onGuest = guest.agree()
            assertEquals(case.hostCode to case.guestCode, onHost.code to onGuest.code, case.name)
            assertNotEquals(onHost.code, onGuest.code, case.name)
        }
    }

    /** The user reads it again as often as it takes, and no two attempts have anything in common but the code. */
    @Test
    fun oneCodeReadAgainGivesOtherKeys() {
        val case = attempts[0]
        val shown = ShownCodeOfGuest(case.guest.toDevice(), at = null)
        val (first, second) = List(2) { case.drawingHost(shown.link, isTyped = false) }
        assertNotEquals(first.mailbox, second.mailbox)
        assertNotEquals(first.lanMessage!!.slice(1..KEY_BYTES), second.lanMessage!!.slice(1..KEY_BYTES))
        val typed = List(2) { case.drawingHost(shown.link, isTyped = true) }
        assertEquals(typed[0].mailbox, typed[1].mailbox, "the code names it")
        assertNull(typed[0].lanMessage)
        for ((host, guest) in listOf(second to shown.heard(second.lanMessage!!), typed[1] to shown.typed(StorageOrigin(case.origin)))) {
            val onHost = host.agree(guest.reveal(host.answer(guest.commitment)))
            val onGuest = guest.agree()
            assertEquals(onHost.code, onGuest.code)
            assertContentEquals(onHost.accept().enrolmentTokenHash, onGuest.join(userSaidYes = true).enrolmentToken.read { sha256(it) })
        }
    }

    @Test
    fun twoCodesShareNothing() {
        val self = attempts[0].guest.toDevice()
        val (first, second) = List(2) { ShownLink.parse(ShownCodeOfGuest(self, at = null).link) }
        assertNotEquals(first.guestKey.toHexString(), second.guestKey.toHexString())
        assertNotEquals(first.secret.toHexString(), second.secret.toHexString())
    }

    @Test
    fun whatWasDrawnIsKeptUntilTheCodeIsLeftWhateverBecameOfAnAttempt() {
        val case = attempts[0]
        val drawn = mutableListOf<ByteArray>()
        val shown = case.shown(drawn)
        case.guest(shown).run {
            reveal(case.response.hexToByteArray())
            agree()
        }
        val secrets = drawn.take(2)
        assertTrue(secrets.none { bytes -> bytes.all { it == 0.toByte() } })
        shown.close()
        assertTrue(secrets.all { bytes -> bytes.all { it == 0.toByte() } })
        assertFailsWith<IllegalStateException> { shown.typed(StorageOrigin(case.origin)) }
    }

    /** What the other device would refuse is not sent: the user types it there. */
    @Test
    fun anOriginOfThisVeryDeviceDoesNotGoOverTheLocalNetwork() {
        for (origin in listOf("http://localhost:8080", "https://localhost", "https://127.0.0.1", "https://[::1]")) {
            assertNull(attempts[0].drawingHost(attempts[0].link!!, isTyped = false, origin).lanMessage, origin)
        }
        assertNull(attempts[0].drawingHost(attempts[0].link!!, isTyped = false, "https://" + "a".repeat(LanMessage.LONGEST)).lanMessage)
    }

    @Test
    fun anAddressIsOneOfTheHomeOrNot() {
        fun isAtHome(vararg address: Int) = isAddressAtHome(ByteArray(address.size) { address[it].toByte() })
        assertTrue(isAtHome(10, 255, 0, 1) && isAtHome(172, 16, 0, 1) && isAtHome(172, 31, 9, 9) && isAtHome(192, 168, 0, 1) && isAtHome(169, 254, 1, 1))
        assertTrue(!isAtHome(11, 0, 0, 1) && !isAtHome(172, 32, 0, 1) && !isAtHome(192, 169, 0, 1) && !isAtHome(127, 0, 0, 1) && !isAtHome(255, 255, 255, 255) && !isAtHome(10, 0, 0))
    }

    @Test
    fun noTextShowsACodeOrASecret() {
        val shown = attempts[0].shown()
        assertEquals("ShownCodeOfGuest(hidden)", "$shown")
        assertEquals("ShownLink(hidden)", "${ShownLink.parse(shown.link)}")
        assertEquals("LanPlace(hidden)", "${ShownLink.parse(shown.link).at}")
    }

    private fun CryptoVectors.PairingCase.host(link: String = this.link!!, others: List<KeyringDevice> = emptyList()): PairingHost {
        val self = host.toKeyringDevice()
        return PairingHost.answeringCode(
            ShownLink.parse(link), isAddressTyped = case == TYPED, Identifier(vault.hexToByteArray()), StorageOrigin(origin), listOf(self) + others, self.identifier, draws(hostRandom),
        )
    }

    private fun CryptoVectors.PairingCase.drawingHost(link: String, isTyped: Boolean, at: String = origin): PairingHost {
        val self = host.toKeyringDevice()
        return PairingHost.answeringCode(ShownLink.parse(link), isTyped, Identifier(vault.hexToByteArray()), StorageOrigin(at), listOf(self), self.identifier)
    }

    private fun CryptoVectors.PairingCase.shown(drawn: MutableList<ByteArray> = mutableListOf()): ShownCodeOfGuest =
        ShownCodeOfGuest(guest.toDevice(), ShownLink.parse(link!!).at, draws(guestRandom, drawn))

    private fun CryptoVectors.PairingCase.guest(shown: ShownCodeOfGuest = shown(), lan: String? = this.lan): PairingGuest =
        if (case == TYPED) shown.typed(StorageOrigin(origin)) else shown.heard(lan!!.hexToByteArray())

    private fun draws(all: List<String>, drawn: MutableList<ByteArray> = mutableListOf()): (Int) -> ByteArray {
        val draws = all.iterator()
        return { size -> draws.next().hexToByteArray().also { assertEquals(size, it.size) }.also(drawn::add) }
    }

    private fun CryptoVectors.DeviceCase.toDevice() = PairingDevice(PairingKeys(Identifier(id.hexToByteArray()), x25519.hexToByteArray(), ed25519.hexToByteArray()), name, platform)

    private fun CryptoVectors.DeviceCase.toKeyringDevice() =
        KeyringDevice(Identifier(id.hexToByteArray()), name, platform, x25519.hexToByteArray(), ed25519.hexToByteArray(), addedBy = Identifier.RECOVERY)

    private companion object {
        const val LAN = 2
        const val TYPED = 4
    }
}
