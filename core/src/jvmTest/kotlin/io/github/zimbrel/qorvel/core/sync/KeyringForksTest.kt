package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.ForkEnd
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEYRING_LABEL
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.KeyringBranch
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.NONCE_BYTES
import io.github.zimbrel.qorvel.core.crypto.PaddingTiers
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.SealedKeyring
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.aeadSeal
import io.github.zimbrel.qorvel.core.crypto.ed25519Sign
import io.github.zimbrel.qorvel.core.crypto.endOfFork
import io.github.zimbrel.qorvel.core.crypto.insideData
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.pad
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sealEnvelope
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.crypto.u16
import io.github.zimbrel.qorvel.core.crypto.u32
import io.github.zimbrel.qorvel.core.crypto.vaultKeyPurpose
import io.github.zimbrel.qorvel.core.crypto.wrapVaultKey
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.core.vault.letInBy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** Two keyrings that do not follow one another, and the 24 words that have the last say. Fictive values only. */
class KeyringForksTest : SyncBench() {
    private lateinit var kitchen: JournalBench

    private suspend fun JournalBench.name(channel: String, name: String) = overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()

    private suspend fun JournalBench.nameOf(channel: String) = (overlay.read("channel_meta/S/$channel")["name"]?.value as? OverlayValue.Text)?.value

    private suspend fun JournalBench.active() = household.members().filter { it.isActive }.map { it.id }.toSet()

    private suspend fun JournalBench.takeBack(words: String) = engine(storage).takeBack(words, publish = storage::takeBack)

    /** Takes [other] out of the vault without telling the storage, and gives the keyring that says so. */
    private suspend fun JournalBench.removeHere(other: JournalBench): ByteArray = household.open()!!.use { vault ->
        household.without(setOf(Identifier.parse(other.id)!!), vault.keyring)!!.also { check(household.follow(it)) }
    }

    /** A third device is of the vault from its start; everybody read everything. */
    private fun household(body: suspend CoroutineScope.() -> Unit) = test {
        kitchen = JournalBench.launch(driver(), clock, io, KITCHEN, "Kitchen")
        tv.admit(kitchen)
        storage.learnFrom(tv)
        listOf(tv, phone, kitchen, tv, phone).forEach { open(it) }
        body()
    }

    /** The phone is in the wrong hands, and takes the television out. */
    private suspend fun steal() {
        phone.engine(storage).revoke(setOf(tv.id))
        open(phone)
        check(storage.keyrings.lastKey() == 4L)
    }

    private fun branch(author: Int, byWords: Boolean = false, otherWords: Boolean = false, revoked: List<Int> = emptyList(), hash: Int = author) =
        KeyringBranch(id(author), byWords, otherWords, revoked.mapTo(HashSet(), ::id), byteArrayOf(hash.toByte()), last = null)

    private fun id(at: Int) = Identifier(ByteArray(Identifier.SIZE) { at.toByte() })

    @Test
    fun theRulesOfTheFormatHoldInTheirOrder() {
        fun both(expected: ForkEnd, ours: KeyringBranch, theirs: KeyringBranch) {
            val other = when (expected) {
                ForkEnd.OURS -> ForkEnd.THEIRS
                ForkEnd.THEIRS -> ForkEnd.OURS
                ForkEnd.WORDS_NEEDED -> expected
            }
            assertEquals(listOf(expected, other), listOf(endOfFork(ours, theirs), endOfFork(theirs, ours)))
        }
        both(ForkEnd.WORDS_NEEDED, branch(1, byWords = true, otherWords = true), branch(2, revoked = listOf(1)))
        both(ForkEnd.OURS, branch(9, byWords = true), branch(2, revoked = listOf(9)))
        both(ForkEnd.OURS, branch(9, revoked = listOf(2)), branch(2))
        both(ForkEnd.WORDS_NEEDED, branch(1, revoked = listOf(2)), branch(2, revoked = listOf(1)))
        both(ForkEnd.OURS, branch(1), branch(2))
        both(ForkEnd.OURS, branch(1, hash = 1), branch(2, hash = 0x80))
        both(ForkEnd.OURS, branch(0, byWords = true, hash = 1), branch(0, byWords = true, hash = 2))
    }

    @Test
    fun theWordsTakeTheVaultBackFromAStolenDevice() = household {
        steal()
        tv.name("one", "One")
        val before = storage.entries.size
        val engine = tv.engine(storage)
        val app = launch { engine.run() }
        delay(1.seconds)
        assertEquals(SyncState.KEYRING_BEHIND, engine.state.value)
        assertEquals(KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf(phone.id)), engine.issue.value)
        assertEquals(before, storage.entries.size)

        assertEquals(TakeBackOutcome.WrongWords(WordsFault.WrongCount(1)), engine.takeBack("abandon") { _, _, _ -> error("asked") })
        assertEquals(TakeBackOutcome.OtherWords, engine.takeBack("abandon ".repeat(23) + "art") { _, _, _ -> error("asked") })
        assertEquals(TakeBackOutcome.Refused, engine.takeBack(words) { _, _, _ -> false })
        assertEquals("3", tv.texts("SELECT max(version) || '' FROM keyring").single())
        assertEquals(TakeBackOutcome.Taken, engine.takeBack(words, publish = storage::takeBack))
        delay(1.seconds)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value, "it goes on at once")
        assertNull(engine.issue.value)
        app.cancelAndJoin()
        assertEquals(setOf(tv.id, kitchen.id), tv.active())
        assertEquals(setOf(phone.id), storage.dropped.toSet() - tv.id)
        assertEquals(listOf(2L), storage.entries.drop(before).map(::signedEpoch))

        // The stolen one has the key of its own branch, not this one.
        val stolen = phone.engine(storage)
        val other = launch { stolen.run() }
        phone.name("two", "Two")
        delay(1.seconds)
        assertEquals(KeyringIssue(KeyringIssue.Kind.LEFT_OUT), stolen.issue.value)
        other.cancelAndJoin()
        assertEquals(before + 1, storage.entries.size)
        assertNull(phone.nameOf("one"))
        assertEquals(TakeBackOutcome.NothingToTake, tv.takeBack(words))
    }

    /** It followed the stolen one, wrote under its key, and knows the television as taken out. */
    @Test
    fun whoeverFollowedTheOtherBranchAsksThenTellsAgainWhatItWroteThere() = household {
        steal()
        kitchen.name("one", "One")
        open(kitchen)
        assertEquals("4", kitchen.texts("SELECT max(version) || '' FROM keyring").single())
        kitchen.name("two", "Two")
        kitchen.seal()
        val counters = kitchen.texts("SELECT last_counter || '' FROM vault").single().toLong()
        assertEquals(TakeBackOutcome.Taken, tv.takeBack(words))
        open(tv)
        assertNull(tv.nameOf("one"), "nobody has that key any more")

        val before = storage.entries.size
        val engine = kitchen.engine(storage)
        val app = launch { engine.run() }
        delay(1.seconds)
        val issue = engine.issue.value!!
        assertEquals(KeyringIssue.Kind.RETURNED to setOf(tv.id), issue.kind to issue.devices)
        assertEquals(before, storage.entries.size)
        engine.allow(issue)
        delay(2.seconds)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
        assertEquals(setOf(tv.id, kitchen.id), kitchen.active())
        assertEquals("$counters", kitchen.texts("SELECT last_counter || '' FROM vault").single(), "the numbers are those of before")
        open(tv)
        assertEquals(listOf("One", "Two"), listOf(tv.nameOf("one"), tv.nameOf("two")))
        assertEquals(kitchen.nameOf("one"), tv.nameOf("one"))
    }

    /** Each took the other out: nothing tells the thief from the user. */
    @Test
    fun twoThatTakeEachOtherOutStopUntilTheWordsAreTyped() = household {
        tv.name("one", "One")
        tv.removeHere(phone)
        steal()
        val before = storage.entries.size
        val engine = tv.engine(storage)
        val app = launch { engine.run() }
        delay(1.seconds)
        assertEquals(KeyringIssue(KeyringIssue.Kind.WORDS_NEEDED), engine.issue.value)
        assertEquals(before, storage.entries.size)
        assertEquals(TakeBackOutcome.Taken, engine.takeBack(words, publish = storage::takeBack))
        delay(1.seconds)
        app.cancelAndJoin()
        assertEquals(setOf(tv.id, kitchen.id), tv.active())
        open(kitchen)
        assertEquals("One", kitchen.nameOf("one"), "it never knew of either branch")
    }

    /** Another keyring comes while the words sign: they did not see that one. */
    @Test
    fun whatCameWhileTheWordsSignedIsNotSetAsideUnseen() = household {
        steal()
        val last = storage.keyrings.getValue(4).single()
        val meanwhile = unsignedAfter(last)
        val outcome = tv.engine(storage).takeBack(words) { expected, inForce, next ->
            storage.keyrings[5] = listOf(meanwhile)
            storage.takeBack(expected, inForce, next)
        }
        assertEquals(TakeBackOutcome.Refused, outcome)
        assertContentEquals(meanwhile, storage.keyrings.getValue(5).single())
        assertEquals("3", tv.texts("SELECT max(version) || '' FROM keyring").single())
        assertEquals(TakeBackOutcome.Taken, tv.takeBack(words))
    }

    /** Whoever has a token and no key can still put anything there. */
    @Test
    fun theWordsPutTheRightKeyringBackInThePlaceOfNoise() = household {
        storage.keyrings[4] = listOf(ByteArray(400) { 1 })
        val engine = tv.engine(storage)
        val app = launch { engine.run() }
        delay(1.seconds)
        assertEquals(KeyringIssue(KeyringIssue.Kind.UNREADABLE), engine.issue.value)
        assertEquals(TakeBackOutcome.Taken, engine.takeBack(words, without = setOf(phone.id), publish = storage::takeBack))
        delay(1.seconds)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        app.cancelAndJoin()
        assertEquals(setOf(tv.id, kitchen.id), tv.active())
        assertEquals(3L + 1, storage.keyrings.lastKey())
    }

    /** The phone says that the television is out, and still gives it the key: a keyring sealed to others than those it lists is none. */
    @Test
    fun anEnvelopeForADeviceThatIsTakenOutMakesNoKeyring() = household {
        storage.keyrings[4] = listOf(phone.takesOutButStillSealsTo(tv))
        val engine = open(tv)
        assertEquals(KeyringIssue(KeyringIssue.Kind.UNREADABLE), engine.issue.value)
        assertEquals("3", tv.texts("SELECT max(version) || '' FROM keyring").single())
    }

    /** The keyring that takes [other] out, signed by this device, where [other] keeps its envelope. */
    private suspend fun JournalBench.takesOutButStillSealsTo(other: JournalBench): ByteArray = household.open()!!.use { vault ->
        val held = vault.keyring
        val epoch = held.epoch + 1
        val key = SecretBytes(randomBytes(KEY_BYTES))
        val devices = held.body.devices.map { if (it.identifier == other.identifier()) it.revoked(SeenCounters(0)) else it }
        val body = KeyringBody(vault.author, devices, held.body.recovery, listOf(wrapVaultKey(held.vaultKey, key, held.vault, epoch)) + held.body.oldKeys)
        val head = byteArrayOf(1) + held.vault.toByteArray() + u32(held.version + 1) + u32(epoch) + held.hash
        val envelopes = held.body.recipients.entries.sortedBy { "${it.key}" }.map { (recipient, publicKey) ->
            recipient.toByteArray() + sealEnvelope(key, publicKey, vaultKeyPurpose(held.vault, epoch, recipient))
        }
        val nonce = randomBytes(NONCE_BYTES)
        val inside = aeadSeal(key, nonce, insideData(head), pad(body.toBytes(epoch), PaddingTiers.ENTRY))
        val unsigned = envelopes.fold(head + u16(envelopes.size)) { all, one -> all + one } + nonce + u32(inside.size.toLong()) + inside
        unsigned + ed25519Sign(vault.pairs.signing.privateKey, KEYRING_LABEL.encodeToByteArray() + unsigned)
    }

    private fun JournalBench.identifier() = Identifier.parse(id)!!

    /** Whoever can write to the storage adds one that looks like a change of the words, and that nobody signed. */
    @Test
    fun whatNobodySignedAfterTheOneThatLeavesTheReaderOutSaysNothing() = household {
        tv.removeHere(kitchen)
        steal()
        val last = storage.keyrings.getValue(4).single()
        storage.keyrings[5] = listOf(unsignedAfter(last))
        assertEquals(KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf(phone.id)), open(tv).issue.value)

        val branch = tv.branchAfter(3, last, unsignedAfter(last))
        assertEquals(listOf(false, false), listOf(branch.isByWords, branch.hasOtherWords))
        assertEquals(setOf(tv.identifier()), branch.revoked, "the kitchen is only missing from what nobody signed")
    }

    /** The words had the last say on the other side, even if this device cannot read what they signed. */
    @Test
    fun whatTheWordsSignedAfterTheOneThatLeavesTheReaderOutCounts() = household {
        tv.removeHere(phone)
        steal()
        val last = storage.keyrings.getValue(4).single()
        val signed = phone.household.open()!!.use { vault ->
            val devices = vault.keyring.body.devices.map { if (it.identifier == kitchen.identifier()) it.revoked(SeenCounters(0)) else it }
            (RecoveryCode.read(words) as RecoveryCode.Reading.Valid).entropy.use(RecoveryKeys::of).use { keys ->
                keys.signingPair().use { vault.keyring.next(KeyringSigner(Identifier.RECOVERY, it.privateKey), devices) }
            }
        }
        val branch = tv.branchAfter(3, last, signed)
        assertEquals(listOf(true, false), listOf(branch.isByWords, branch.hasOtherWords))
        assertEquals(setOf(tv.identifier(), kitchen.identifier()), branch.revoked)
        storage.keyrings[5] = listOf(signed)
        assertEquals(KeyringIssue(KeyringIssue.Kind.LEFT_OUT, setOf(phone.id)), open(tv).issue.value)
    }

    private suspend fun JournalBench.branchAfter(version: Long, vararg chain: ByteArray): KeyringBranch = household.open()!!.use { vault ->
        val bytes = household.keyringOf(version)!!
        val reader = KeyringReader(vault.author, vault.pairs.sealing.privateKey)
        Keyring.reopen(bytes, sha256(bytes), vault.keyring.vault, reader).use { KeyringBranch.read(it, chain.toList(), reader)!! }
    }

    /** Follows [last] by its version and its hash, is sealed to the words alone, and its signatures are those of nothing. */
    private fun unsignedAfter(last: ByteArray): ByteArray {
        val recipients = SealedKeyring(last).recipients
        val envelope = 121
        val start = 59
        val words = start + recipients.indexOf(Identifier.RECOVERY) * envelope
        val head = last.copyOf(17) + u32(SealedKeyring(last).version + 1) + last.copyOfRange(21, 25) + sha256(last) + u16(1)
        val bytes = head + last.copyOfRange(words, words + envelope) + last.copyOfRange(start + recipients.size * envelope, last.size)
        return bytes + ByteArray(64)
    }

    /** Whoever is let in by a device in the wrong hands is in them too. */
    @Test
    fun thoseThatALostDeviceLetInAreTold() = household {
        val fourth = JournalBench.launch(driver(), clock, io, OFFICE, "Office")
        val fifth = JournalBench.launch(driver(), clock, io, ATTIC, "Attic")
        phone.admit(fourth)
        fourth.admit(fifth)
        val members = fifth.household.members()
        assertEquals(listOf(tv.id, phone.id, kitchen.id, fourth.id, fifth.id), members.map { it.id })
        assertEquals(listOf(null, tv.id, tv.id, phone.id, fourth.id), members.map { it.addedBy })
        assertEquals(listOf(false, false, false, false, true), members.map { it.isThisOne })
        assertEquals(listOf(fourth.id, fifth.id), members.letInBy(setOf(phone.id)).map { it.id })
        assertEquals(emptyList(), members.letInBy(setOf(kitchen.id)))
    }

    private companion object {
        const val KITCHEN = "00000000-0000-4000-8000-0000000000d4"
        const val OFFICE = "00000000-0000-4000-8000-0000000000e5"
        const val ATTIC = "00000000-0000-4000-8000-0000000000f6"
    }
}
