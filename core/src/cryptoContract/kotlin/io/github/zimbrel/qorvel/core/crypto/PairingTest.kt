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

/** Pairing against the shared vectors: both sides of each case, and everything that must end an attempt. */
class PairingTest {

    private val cases = CryptoVectors.shared.pairing
    private val refused = CryptoVectors.shared.pairingRefused

    /** One attempt with a QR code, one without. */
    private val oneOfEach = cases.distinctBy { it.case }

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun theSameDrawsGiveTheMessagesOfTheVectorsAndOneCodeOnBothSides() {
        assertTrue(cases.isNotEmpty())
        cases.forEach { case ->
            val host = case.host()
            assertEquals(case.link, host.link, case.name)
            assertEquals(case.mailbox, host.mailbox.toString(), case.name)

            assertEquals(case.case == 3, case.link == null, case.name)
            val guest = case.guest()
            assertEquals(case.mailbox, guest.mailbox.toString(), case.name)
            assertEquals(case.origin, guest.origin?.value.orEmpty(), case.name)
            assertEquals(case.commitment, guest.commitment.toHexString(), case.name)
            val response = host.answer(guest.commitment)
            assertEquals(case.response, response.toHexString(), case.name)
            val reveal = guest.reveal(response)
            assertEquals(case.reveal, reveal.toHexString(), case.name)

            val onHost = host.agree(reveal)
            val onGuest = guest.agree()
            assertEquals(listOf(case.code, case.code), listOf(onHost.code, onGuest.code), case.name)
            assertEquals(case.guest.name, onHost.guestName, case.name)

            val added = onHost.accept()
            assertEquals(case.guest.id, added.device.identifier.toString(), case.name)
            assertEquals(case.guest.name to case.guest.platform, added.device.name to added.device.platform, case.name)
            assertEquals(case.guest.x25519, added.device.sealingKey.toHexString(), case.name)
            assertEquals(case.guest.ed25519, added.device.signingKey.toHexString(), case.name)
            assertEquals(case.host.id, added.device.addedBy.toString(), case.name)
            assertTrue(added.device.isActive, case.name)
            assertEquals(case.enrolmentTokenSha256, added.enrolmentTokenHash.toHexString(), case.name)

            assertEquals(case.case == 3, onGuest.asksUser, case.name)
            val joined = onGuest.join(userSaidYes = onGuest.asksUser)
            assertEquals(case.vault, joined.vault.toString(), case.name)
            assertEquals(case.host.id, joined.host.identifier.toString(), case.name)
            assertEquals(case.host.x25519, joined.host.sealingKey.toHexString(), case.name)
            assertEquals(case.host.ed25519, joined.host.signingKey.toHexString(), case.name)
            assertEquals(case.enrolmentToken, joined.enrolmentToken.read { it.toHexString() }, case.name)
        }
        assertTrue(cases.any { it.code.startsWith("0") }, "a code keeps its first zeros")
    }

    @Test
    fun theTranscriptIsThatOfTheVectors() = cases.forEach { case ->
        val transcript = PairingTranscript(
            place = PairingPlace(PairingCase.entries.single { it.byte.toInt() == case.case }, Identifier(case.mailbox.hexToByteArray())),
            vault = Identifier(case.vault.hexToByteArray()),
            origin = case.origin,
            hostKey = x25519PublicKey(secret(case.hostRandom[if (case.case == 3) 0 else 1])),
            hostNonce = case.hostRandom[if (case.case == 3) 1 else 3].hexToByteArray(),
            guestKey = x25519PublicKey(secret(case.guestRandom[0])),
            host = case.host.toKeys(),
            guest = case.guest.toDevice(),
        )
        assertEquals(case.transcript, transcript.bytes.toHexString(), case.name)
        assertEquals(case.code, transcript.code(), case.name)
    }

    @Test
    fun aQrCodeThatIsNotOneIsRefused() {
        val links = CryptoVectors.shared.pairingLinkRefused
        assertEquals(setOf("content", "length", "version", "publicKey"), links.map { it.error }.toSet())
        links.forEach { case -> assertRefused(case.error, case.name) { PairingGuest.scan(case.link, cases[0].guest.toDevice()) } }
    }

    @Test
    fun aMessageThatIsNotTheRightOneEndsTheAttempt() {
        val errors = setOf("version", "length", "publicKey", "decryption", "content", "commitment", "known")
        refused.groupBy { cases[it.pairing].case }.also { assertEquals(setOf(1, 3), it.keys) }.values.forEach { ofCase ->
            assertEquals(errors, ofCase.map { it.error }.toSet())
            assertEquals(setOf("commitment", "response", "reveal"), ofCase.map { it.step }.toSet())
        }
        refused.forEach { case ->
            val pairing = cases[case.pairing]
            val name = "${case.step}: ${case.name}"
            val message = case.message.hexToByteArray()
            if (case.step == "response") {
                val guest = pairing.guest()
                assertRefused(case.error, name) { guest.reveal(message) }
                assertFailsWith<IllegalStateException>(name) { guest.reveal(pairing.response.hexToByteArray()) }
                assertFailsWith<IllegalStateException>(name) { guest.agree() }
            } else {
                val host = pairing.host(case.known.map { it.toKeyringDevice(addedBy = Identifier.RECOVERY) })
                if (case.step == "reveal") {
                    host.answer((case.commitment ?: pairing.commitment).hexToByteArray())
                    assertRefused(case.error, name) { host.agree(message) }
                } else {
                    assertRefused(case.error, name) { host.answer(message) }
                    assertFailsWith<IllegalStateException>(name) { host.answer(pairing.commitment.hexToByteArray()) }
                }
                assertFailsWith<IllegalStateException>(name) { host.agree(pairing.reveal.hexToByteArray()) }
            }
        }
    }

    @Test
    fun someoneInTheMiddleMakesTheCodesDiffer() {
        val attacks = CryptoVectors.shared.pairingInTheMiddle
        assertEquals(setOf(1, 3), attacks.map { cases[it.pairing].case }.toSet())
        attacks.forEach { case ->
            val pairing = cases[case.pairing]
            val (host, guest) = pairing.host() to pairing.guest()
            host.answer(case.toHost[0].hexToByteArray())
            val onHost = host.agree(case.toHost[1].hexToByteArray())
            guest.reveal(case.toGuest.hexToByteArray())
            val onGuest = guest.agree()
            assertEquals(case.hostCode to case.guestCode, onHost.code to onGuest.code, case.name)
            assertNotEquals(onHost.code, onGuest.code, case.name)
        }
    }

    @Test
    fun aRevokedDeviceDoesNotPairAgainUnderItsIdentifier() = oneOfEach.forEach { case ->
        val revoked = case.guest.toKeyringDevice(addedBy = Identifier.RECOVERY).revoked(SeenCounters(1))
        val host = case.host(listOf(revoked))
        host.answer(case.commitment.hexToByteArray())
        assertRefused("known", "revoked") { host.agree(case.reveal.hexToByteArray()) }
    }

    @Test
    fun eachStepIsTakenOnceAndInItsOrder() = oneOfEach.forEach { case ->
        val host = case.host()
        assertFailsWith<IllegalStateException>("a reveal before the commitment") { host.agree(case.reveal.hexToByteArray()) }
        val response = host.answer(case.commitment.hexToByteArray())
        assertFailsWith<IllegalStateException>("a second commitment") { host.answer(case.commitment.hexToByteArray()) }
        val guest = case.guest()
        assertFailsWith<IllegalStateException>("a code before the reveal") { guest.agree() }
        val reveal = guest.reveal(response)
        assertFailsWith<IllegalStateException>("a second response") { guest.reveal(response) }
        host.agree(reveal)
        guest.agree()
        assertFailsWith<IllegalStateException>("a second reveal") { host.agree(reveal) }
        assertFailsWith<IllegalStateException>("a second code") { guest.agree() }
    }

    @Test
    fun anAttemptGivenUpGoesNoFurtherAndLeavesNoToken() = oneOfEach.forEach { case ->
        val host = case.host()
        host.answer(case.commitment.hexToByteArray())
        host.close()
        assertFailsWith<IllegalStateException> { host.agree(case.reveal.hexToByteArray()) }
        val guest = case.guest()
        guest.close()
        assertFailsWith<IllegalStateException> { guest.reveal(case.response.hexToByteArray()) }

        val revealed = case.guest()
        revealed.reveal(case.response.hexToByteArray())
        revealed.close()
        assertFailsWith<IllegalStateException> { revealed.agree() }
        val agreed = case.guest().run {
            reveal(case.response.hexToByteArray())
            agree()
        }
        agreed.close()
        assertFailsWith<IllegalStateException> { agreed.join(userSaidYes = true).enrolmentToken.read { } }
    }

    /** What was drawn is what the attempt holds: it takes over the arrays. */
    @Test
    fun nothingDrawnStaysWhenAnAttemptIsOver() = oneOfEach.forEach { case ->
        val refusedReveal = refused.first { cases[it.pairing] == case && it.step == "reveal" }.message.hexToByteArray()
        val refusedResponse = refused.first { cases[it.pairing] == case && it.step == "response" }.message.hexToByteArray()
        val endsOfHost = mapOf<String, (PairingHost) -> Unit>(
            "agreed" to { it.agree(case.reveal.hexToByteArray()) },
            "refused" to { assertFailsWith<RefusedBytesException> { it.agree(refusedReveal) } },
            "given up" to { it.close() },
        )
        endsOfHost.forEach { (name, end) ->
            val drawn = mutableListOf<ByteArray>()
            val host = case.host(drawn = drawn)
            host.answer(case.commitment.hexToByteArray())
            // With a QR code, the mailbox comes first and the secret of the code after the key.
            val secrets = if (case.case == 3) drawn.take(1) else drawn.slice(1..2)
            assertTrue(secrets.none { it.isWiped() }, name)
            end(host)
            assertTrue(secrets.all { it.isWiped() }, name)
            if (case.case == 1) assertFailsWith<IllegalStateException>(name) { host.link }
        }
        val endsOfGuest = mapOf<String, (PairingGuest) -> Unit>(
            "revealed" to { it.reveal(case.response.hexToByteArray()) },
            "refused" to { assertFailsWith<RefusedBytesException> { it.reveal(refusedResponse) } },
            "given up" to { it.close() },
        )
        endsOfGuest.forEach { (name, end) ->
            val drawn = mutableListOf<ByteArray>()
            val guest = case.guest(drawn = drawn)
            assertTrue(!drawn[0].isWiped(), name)
            end(guest)
            assertTrue(drawn[0].isWiped(), name)
        }
    }

    /** Between the reveal and the code, the token is already there and nobody was given it: only the field shows that it goes. */
    @Test
    fun givingUpBeforeTheCodeIsShownWipesTheToken() = oneOfEach.forEach { case ->
        val guest = case.guest()
        guest.reveal(case.response.hexToByteArray())
        val waiting = PairingGuest::class.java.getDeclaredField("agreement").apply { isAccessible = true }.get(guest) as GuestAgreement
        val token = waiting.join(userSaidYes = true).enrolmentToken
        assertEquals(case.enrolmentToken, token.read { it.toHexString() }, case.name)
        guest.close()
        assertFailsWith<IllegalStateException>(case.name) { token.read { } }
    }

    @Test
    fun twoAttemptsShareNothingAndStillAgree() {
        val devices = listOf(cases[0].host.toKeyringDevice(Identifier.RECOVERY))
        val attempts = List(2) {
            PairingHost.showingCode(Identifier(cases[0].vault.hexToByteArray()), StorageOrigin(cases[0].origin), devices, devices[0].identifier)
        }
        assertNotEquals(attempts[0].link, attempts[1].link)
        assertNotEquals(attempts[0].mailbox, attempts[1].mailbox)
        val codes = attempts.map { host ->
            val guest = PairingGuest.scan(host.link!!, cases[0].guest.toDevice())
            val onHost = host.agree(guest.reveal(host.answer(guest.commitment)))
            val onGuest = guest.agree()
            assertEquals(onHost.code, onGuest.code)
            assertContentEquals(onHost.accept().enrolmentTokenHash, onGuest.join().enrolmentToken.read { sha256(it) })
            guest.commitment.toHexString()
        }
        assertNotEquals(codes[0], codes[1])
    }

    @Test
    fun withoutAQrCodeNothingIsJoinedBeforeAYesOnTheNewDevice() {
        val case = cases.first { it.case == 3 }
        val guest = case.guest()
        guest.reveal(case.response.hexToByteArray())
        val agreement = guest.agree()
        assertTrue(agreement.asksUser)
        assertFailsWith<IllegalStateException> { agreement.join() }
        assertEquals(case.enrolmentToken, agreement.join(userSaidYes = true).enrolmentToken.read { it.toHexString() })
    }

    @Test
    fun noMessageWithoutAQrCodeHoldsTheTokenNorItsHash() = cases.filter { it.case == 3 }.forEach { case ->
        val messages = case.commitment + case.response + case.reveal
        listOf(case.enrolmentToken, case.enrolmentTokenSha256, case.hostRandom[0], case.guestRandom[0]).forEach { secret ->
            assertTrue(secret !in messages, case.name)
        }
    }

    @Test
    fun aShortCodeIsReadAsPeopleTypeIt() {
        val typed = CryptoVectors.shared.pairingShortCode
        assertTrue(typed.isNotEmpty())
        typed.forEach { case ->
            val code = ShortCode.read(case.typed)!!
            assertEquals(case.code.chunked(5).joinToString(" "), code.shown, case.name)
            assertEquals(case.mailbox, code.mailbox().toString(), case.name)
            assertEquals("ShortCode(hidden)", code.toString())
        }
        val refused = CryptoVectors.shared.pairingShortCodeRefused
        assertTrue(refused.isNotEmpty())
        refused.forEach { assertNull(ShortCode.read(it.typed), it.name) }
    }

    @Test
    fun aDrawnShortCodeUsesEveryCharacterAlike() {
        val all = ByteArray(256) { it.toByte() }.toList().chunked(10).dropLast(1).map { bytes -> ShortCode.draw { bytes.toByteArray() }.shown }
        val used = all.joinToString("").filter { it != ' ' }.groupingBy { it }.eachCount()
        assertEquals("23456789ABCDEFGHJKLMNPQRSTUVWXYZ".toSet(), used.keys)
        assertEquals(setOf(7, 8), used.values.toSet())
        val drawn = ShortCode.draw()
        assertEquals(drawn.mailbox(), ShortCode.read(drawn.shown)!!.mailbox())
        assertNotEquals(drawn.shown, ShortCode.draw().shown)
    }

    @Test
    fun aNameNobodyWouldAcceptIsNotSent() {
        val keys = cases[0].guest.toKeys()
        listOf("", "a".repeat(65), "é".repeat(33), "a\nb", "a\u007fb", "a\u0085b", "a\u2028b", "a\u202eb", "a\u2066b", "\ud83d").forEach { name ->
            assertFailsWith<IllegalArgumentException>(name) { PairingDevice(keys, name, "android") }
            assertFailsWith<IllegalArgumentException>(name) { PairingDevice(keys, "Phone", name) }
        }
        PairingDevice(keys, "👩‍👩‍👧 é", "a".repeat(64))
        assertFailsWith<IllegalArgumentException> { PairingKeys(Identifier.RECOVERY, keys.sealingKey, keys.signingKey) }
        assertFailsWith<IllegalArgumentException> { PairingKeys(keys.identifier, ByteArray(KEY_BYTES), keys.signingKey) }
        assertFailsWith<IllegalArgumentException> { PairingKeys(keys.identifier, keys.sealingKey, keys.sealingKey) }
    }

    @Test
    fun aNameShowsAsItIsOrIsRefused() {
        val keys = cases[0].guest.toKeys()
        val texts = CryptoVectors.shared.pairingTexts
        assertEquals(setOf(true, false), texts.map { it.isShown }.toSet())
        texts.forEach { case ->
            assertEquals(case.isShown, runCatching { PairingDevice(keys, case.text, "android") }.isSuccess, case.name)
            assertEquals(case.isShown, runCatching { PairingDevice(keys, "Phone", case.text) }.isSuccess, case.name)
        }
    }

    @Test
    fun onlyAnActiveDeviceOfTheVaultAddsAnother() {
        val case = cases[0]
        val host = case.host.toKeyringDevice(Identifier.RECOVERY)
        listOf(emptyList(), listOf(host.revoked(SeenCounters(1)))).forEach { devices ->
            assertFailsWith<IllegalArgumentException> {
                PairingHost.showingCode(Identifier(case.vault.hexToByteArray()), StorageOrigin(case.origin), devices, host.identifier)
            }
            assertFailsWith<IllegalArgumentException> {
                PairingHost.showingShortCode(ShortCode.draw(), Identifier(case.vault.hexToByteArray()), null, devices, host.identifier)
            }
        }
    }

    @Test
    fun noTextShowsACodeOrASecret() = oneOfEach.forEach { case ->
        val (host, guest) = case.host() to case.guest()
        val onHost = host.agree(guest.reveal(host.answer(guest.commitment)))
        val onGuest = guest.agree()
        assertEquals("PairingHost(hidden)", host.toString())
        assertEquals("PairingGuest(hidden)", guest.toString())
        assertEquals("HostAgreement(hidden)", onHost.toString())
        assertEquals("GuestAgreement(hidden)", onGuest.toString())
        assertEquals("AcceptedGuest(hidden)", onHost.accept().toString())
        assertEquals("JoinedVault(hidden)", onGuest.join(userSaidYes = true).toString())
        case.link?.let { assertEquals("PairingLink(hidden)", PairingLink.parse(it).toString()) }
    }

    private fun CryptoVectors.PairingCase.host(
        others: List<KeyringDevice> = emptyList(),
        drawn: MutableList<ByteArray> = mutableListOf(),
    ): PairingHost {
        val self = host.toKeyringDevice(addedBy = Identifier.RECOVERY)
        val (id, devices, random) = Triple(Identifier(vault.hexToByteArray()), listOf(self) + others, draws(hostRandom, drawn))
        return if (link != null) {
            PairingHost.showingCode(id, StorageOrigin(origin), devices, self.identifier, random)
        } else {
            PairingHost.showingShortCode(ShortCode.read(shortCode!!)!!, id, storage(), devices, self.identifier, random)
        }
    }

    private fun CryptoVectors.PairingCase.guest(drawn: MutableList<ByteArray> = mutableListOf()): PairingGuest = if (link != null) {
        PairingGuest.scan(link, guest.toDevice(), draws(guestRandom, drawn))
    } else {
        PairingGuest.typing(ShortCode.read(shortCode!!)!!, storage(), guest.toDevice(), draws(guestRandom, drawn))
    }

    private fun CryptoVectors.PairingCase.storage() = origin.takeIf { it.isNotEmpty() }?.let(::StorageOrigin)

    private fun draws(all: List<String>, drawn: MutableList<ByteArray>): (Int) -> ByteArray {
        val draws = all.iterator()
        return { size -> draws.next().hexToByteArray().also { assertEquals(size, it.size) }.also(drawn::add) }
    }

    private fun ByteArray.isWiped() = all { it == 0.toByte() }

    private fun CryptoVectors.DeviceCase.toKeys() =
        PairingKeys(Identifier(id.hexToByteArray()), x25519.hexToByteArray(), ed25519.hexToByteArray())

    private fun CryptoVectors.DeviceCase.toDevice() = PairingDevice(toKeys(), name, platform)

    private fun CryptoVectors.DeviceCase.toKeyringDevice(addedBy: Identifier) =
        KeyringDevice(Identifier(id.hexToByteArray()), name, platform, x25519.hexToByteArray(), ed25519.hexToByteArray(), addedBy)

    private fun secret(hex: String) = SecretBytes(hex.hexToByteArray())
}
