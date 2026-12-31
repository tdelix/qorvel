package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.crypto.ForkEnd
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEYRING_LABEL
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.KeptStorage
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
import io.github.zimbrel.qorvel.core.vault.DevicesOfHousehold
import io.github.zimbrel.qorvel.core.vault.Doubt
import io.github.zimbrel.qorvel.core.vault.HouseholdDevices
import io.github.zimbrel.qorvel.core.vault.JoinTries
import io.github.zimbrel.qorvel.core.vault.KeyringVersion
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import io.github.zimbrel.qorvel.core.vault.RecoveryStorage
import io.github.zimbrel.qorvel.core.vault.StorageAccess
import io.github.zimbrel.qorvel.core.vault.WordsFault
import io.github.zimbrel.qorvel.core.vault.letInBy
import io.github.zimbrel.qorvel.core.vault.of
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** Two keyrings that do not follow one another, and the 24 words that have the last say. Fictive values only. */
class KeyringForksTest : SyncBench() {
    private lateinit var kitchen: JournalBench

    /** What the words sign is taken by the storage, whose answer does not come. */
    private var isAnswerLost = false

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

    private fun found(reading: TakeBackReading) = assertIs<TakeBackReading.Found>(reading).devices

    @Test
    fun theUserLooksAtTheDevicesBeforeTheWordsSignAndNothingIsWritten() = household {
        steal()
        val engine = tv.engine(storage)
        val seen = found(engine.lookBeforeTakingBack(words))
        assertEquals(setOf(phone.id, kitchen.id), seen.devices.map { it.id }.toSet())
        assertEquals(DevicesFrom.STORAGE to setOf(phone.id), seen.from to seen.takenOut?.suspects)
        assertEquals(emptySet(), seen.returning)
        assertEquals(4L to "3", storage.keyrings.lastKey() to tv.texts("SELECT max(version) || '' FROM keyring").single())
        assertEquals(emptyList(), storage.dropped - tv.id)

        assertEquals(TakeBackOutcome.Taken, engine.takeBack(words, setOf(phone.id), seen, storage::takeBack))
        assertEquals(setOf(tv.id, kitchen.id), tv.active())
    }

    /** The one that took this device out was shown, and its owner answered for it. */
    @Test
    fun onlyThoseThatTheUserChoseLoseTheirPlace() = household {
        steal()
        val engine = tv.engine(storage)
        assertEquals(TakeBackOutcome.Taken, engine.takeBack(words, setOf(kitchen.id), found(engine.lookBeforeTakingBack(words)), storage::takeBack))
        assertEquals(setOf(tv.id, phone.id), tv.active())
    }

    @Test
    fun aDeviceThatThisOneTookOutIsSaidToComeBack() = household {
        tv.removeHere(kitchen)
        steal()
        assertEquals(setOf(kitchen.id), found(tv.engine(storage).lookBeforeTakingBack(words)).returning)
    }

    /** Nothing tells who wrote it: each device is for the user to answer for. */
    @Test
    fun noDeviceIsProposedToStayPastWhatNobodyReads() = household {
        storage.keyrings[4] = listOf(ByteArray(400) { 1 })
        val seen = found(tv.engine(storage).lookBeforeTakingBack(words))
        assertEquals(DevicesFrom.SPOILED_STORAGE, seen.from)
        assertEquals(setOf(phone.id, kitchen.id), seen.devices.map { it.id }.toSet())
    }

    /** This device has its place still: it is the one that changed the vault here last that was taken out. */
    @Test
    fun nobodyIsProposedToStayOnceADeviceTookOutTheOneThatThisOneFollows() = household {
        val tablet = JournalBench.launch(driver(), clock, io, OFFICE, "Tablet")
        kitchen.admit(tablet)
        check(tv.household.follow(kitchen.household.open()!!.use { it.keyring.bytes }))
        phone.engine(storage).revoke(setOf(kitchen.id))
        open(phone)
        val seen = found(tv.engine(storage).lookBeforeTakingBack(words))
        assertEquals(DevicesFrom.SPOILED_STORAGE, seen.from)
        assertEquals(setOf(phone.id, kitchen.id), seen.devices.map { it.id }.toSet())
        assertEquals(listOf(tablet.id), seen.addedSince.map { it.id }, "the words leave it out too")
        assertEquals(false, seen.mayLeaveOthersOut)
    }

    /** What came after this device was taken out is not for it to read. */
    @Test
    fun devicesThatNobodyCanNameAreSaidToBeLeftOut() = household {
        steal()
        val seen = found(tv.engine(storage).lookBeforeTakingBack(words))
        assertEquals(emptyList(), seen.addedSince)
        assertEquals(true, seen.mayLeaveOthersOut)
    }

    /** The user is told of it: an exception that means to leave would leave the screen as it is. */
    @Test
    fun aStorageThatDoesNotAnswerInTimeIsAFailureLikeAnother() = household {
        steal()
        val hanging = object : RecoveryStorage by HttpRecoveryStorage(HttpClient(OkHttp), "http://127.0.0.1:1") {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = awaitCancellation()

            override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = awaitCancellation()
        }
        val access = StorageAccess(hanging, "v1", "fictive-token", ByteArray(32))
        val failure = runCatching { tv.engine(storage).takeBack(words, publish = access::publish) }.exceptionOrNull()
        assertIs<StorageException>(failure)
    }

    /** The storage refuses them already: at the next try, at another launch of the app as well, they are to leave still. */
    @Test
    fun thoseThatWereCutOffAreKeptInMindUntilTheVaultIsTakenBack() = household {
        steal()
        takingBack { cut, look, device ->
            val first = look()
            assertNull(first.formerChoice)
            assertFailsWith<StorageException> { device().takeBack(words, first.devices, setOf(phone.id)) }
            val second = look()
            val ids = second.devices.devices.mapTo(HashSet()) { it.id }
            assertEquals(setOf(phone.id), second.formerChoice?.leavingAmong(second.devices.vault, ids))
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, second.devices, setOf(phone.id)))
            assertNull(JoinTries(tv.database, clock, io).chosen(), "it is done")
        }
    }

    /** The user took the phone out before, and keeps it by the last word: nothing takes it out afterwards. The answer given for it is in mind until the vault is taken back. */
    @Test
    fun oneThatTheUserKeepsAfterAllIsNotTakenOutAfterwards() = household {
        steal()
        takingBack { cut, look, device ->
            device().remove(phone.id)
            val first = look()
            assertEquals(setOf(phone.id), first.devices.leaving)
            val confirmed = mapOf(phone.id to setOf(Doubt.REMOVER))
            assertFailsWith<StorageException> { device().takeBack(words, first.devices, setOf(kitchen.id), confirmed, along = setOf(kitchen.id)) }
            val second = look()
            assertEquals(confirmed, second.formerChoice?.confirmed)
            assertEquals(setOf(kitchen.id), second.formerChoice?.along)
            // Its own first word was enough for the storage to refuse it, and the last one changes nothing of that.
            assertEquals(setOf(phone.id, kitchen.id), second.devices.cut)
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, second.devices, emptySet(), confirmed))
            delay(5.seconds)
            assertEquals(setOf(tv.id, phone.id, kitchen.id), tv.active())
            assertEquals(setOf(phone.id, kitchen.id), device().shown.first().cut)
            assertEquals(SyncState.REFUSED, exchangeOf(phone))
        }
    }

    /** It is the last word of the user, which is not asked again: it is not proposed to leave, nor is taken out, until the vault is taken back. */
    @Test
    fun oneThatWasToLeaveIsNotProposedToAgainOnceATryThatKeptItCameToNothing() = household {
        steal()
        takingBack { cut, look, device ->
            device().remove(phone.id)
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, emptySet(), mapOf(phone.id to setOf(Doubt.REMOVER))) }
            val seen = look().devices
            assertEquals(emptySet(), seen.leaving)
            assertEquals(emptySet(), device().shown.first().leaving)
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, seen, emptySet(), mapOf(phone.id to setOf(Doubt.REMOVER))))
            assertEquals(emptySet(), PendingRemovals(tv.database, clock, io).current())
        }
    }

    /** The app is left, which has the screens of the vault closed: what the words do goes on to its end, and is told to whoever still waits for it. */
    @Test
    fun theVaultIsTakenBackEvenForACallerThatIsGone() = household {
        steal()
        takingBack { cut, look, device ->
            val seen = look().devices
            cut(false)
            var outcome: TakeBackOutcome? = null
            val asking = launch { outcome = device().takeBack(words, seen, setOf(phone.id)) }
            storage.before = { if (it == FakeStorage.DROP) asking.cancel() }
            asking.join()
            storage.before = {}
            assertEquals(TakeBackOutcome.Taken, outcome)
            assertEquals(setOf(tv.id, kitchen.id), tv.active())
        }
    }

    /** The storage took what the words signed, and nobody heard of it: the exchange that finds it takes nobody out. */
    @Test
    fun oneThatIsKeptStaysWhenTheAnswerOfTheStorageIsLost() = keepsAll(setOf(Doubt.REMOVER))

    /** The same when nothing was asked about it. */
    @Test
    fun keepingThemAllHoldsWhenTheAnswerOfTheStorageIsLost() = keepsAll(emptySet())

    private fun keepsAll(doubts: Set<Doubt>) = household {
        steal()
        takingBack { cut, look, device ->
            device().remove(phone.id)
            val confirmed = if (doubts.isEmpty()) emptyMap() else mapOf(phone.id to doubts)
            delay(5.minutes)
            val dropped = storage.dropped.size
            cut(false)
            isAnswerLost = true
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, emptySet(), confirmed) }
            delay(5.minutes)
            assertEquals(setOf(tv.id, phone.id, kitchen.id), tv.active())
            assertEquals(4, storage.keyrings.lastKey(), "nothing is signed after what the words did")
            assertEquals(dropped, storage.dropped.size)
            assertEquals(emptySet(), PendingRemovals(tv.database, clock, io).current())
            assertNull(JoinTries(tv.database, clock, io).chosen(), "it is done")

            device().remove(phone.id)
            delay(5.minutes)
            assertEquals(setOf(tv.id, kitchen.id), tv.active(), "what is asked for afterwards is done")
        }
    }

    /** The one that asked for it, while the storage has yet to tell what became of the words. */
    @Test
    fun oneThatWasKeptIsTakenOutWhenTheUserAsksForItAfterwards() = household {
        steal()
        takingBack { cut, look, device ->
            device().remove(phone.id)
            cut(false)
            isAnswerLost = true
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, emptySet()) }
            device().remove(phone.id)
            assertEquals(setOf(phone.id), device().shown.first().leaving)
            delay(5.minutes)
            assertEquals(setOf(tv.id, kitchen.id), tv.active())
        }
    }

    /** The storage has the keyring of this device again, and there is nothing to take back: the last word holds both ways, and what was asked for before it is forgotten. */
    @Test
    fun whatWasSaidOfTheDevicesHoldsOnceTheVaultIsNotToBeTakenBackAnyMore() = household {
        steal()
        takingBack { _, look, device ->
            device().remove(phone.id)
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, setOf(kitchen.id)) }
            delay(5.minutes)
            assertEquals(setOf(tv.id, phone.id, kitchen.id), tv.active())
            storage.keyrings.remove(4)
            storage.before = { if (it == FakeStorage.REPLACE) throw StorageException() }
            delay(5.minutes)
            assertEquals(setOf(kitchen.id), device().shown.first().leaving)
            storage.before = {}
            delay(5.minutes)
            assertEquals(setOf(tv.id, phone.id), tv.active())
            assertEquals(emptySet(), PendingRemovals(tv.database, clock, io).current())

            device().remove(phone.id)
            delay(5.minutes)
            assertEquals(setOf(tv.id), tv.active(), "what is asked for afterwards is done")
        }
    }

    /** The phone let this device in, though the user had asked from here that it leave: nobody answered yet whether it still is to. */
    private suspend fun aHostInQuestion() = "${tv.household.place()!!.vault}".let { vault ->
        AskedOutHosts(tv.database, clock).add(vault, phone.id)
        TakenOutHere(tv.database, clock).note(vault, setOf(phone.id))
    }

    private suspend fun traces() = TakenOutHere(tv.database, clock).of("${tv.household.place()!!.vault}").keys

    /** It was in the list as any other, and stayed by itself: that is no answer. */
    @Test
    fun aHostThatNothingWasSaidOfIsStillAskedAboutOnceTheVaultIsTakenBack() = household {
        steal()
        takingBack { cut, look, device ->
            aHostInQuestion()
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, look().devices, setOf(kitchen.id)))
            delay(5.seconds)
            assertEquals(setOf(tv.id, phone.id), tv.active())
            assertEquals(listOf(phone.id), device().shown.first().hosts.map { it.id })
            assertEquals(setOf(phone.id, kitchen.id), traces())
        }
    }

    @Test
    fun aHostThatTheWordsTakeOutIsNotAskedAboutAnyMore() = household {
        steal()
        takingBack { cut, look, device ->
            aHostInQuestion()
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, look().devices, setOf(phone.id)))
            delay(5.seconds)
            assertEquals(setOf(tv.id, kitchen.id), tv.active())
            assertEquals(emptyList(), device().shown.first().hosts)
            assertEquals(emptySet(), AskedOutHosts(tv.database, clock).of("${tv.household.place()!!.vault}"))
        }
    }

    /** The storage has the keyring of this device again: nothing came of the words, and nothing was said of the host. */
    @Test
    fun aHostThatNothingWasSaidOfIsStillAskedAboutOnceTheVaultIsNotToBeTakenBackAnyMore() = household {
        steal()
        takingBack { _, look, device ->
            aHostInQuestion()
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, setOf(kitchen.id)) }
            storage.keyrings.remove(4)
            delay(5.minutes)
            assertEquals(setOf(tv.id, phone.id), tv.active())
            assertEquals(listOf(phone.id), device().shown.first().hosts.map { it.id })
            assertEquals(setOf(phone.id, kitchen.id), traces())
        }
    }

    /** The last word of the user holds, whatever the words were to do before it. */
    @Test
    fun aHostThatIsKeptAfterAllStaysThoughTheWordsWereToTakeItOut() = household {
        steal()
        takingBack { _, look, device ->
            aHostInQuestion()
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, setOf(phone.id, kitchen.id), along = setOf(kitchen.id)) }
            device().keepHost(phone.id)
            assertEquals(emptyList(), device().shown.first().hosts)
            storage.keyrings.remove(4)
            delay(5.minutes)
            assertEquals(setOf(tv.id, phone.id, kitchen.id), tv.active())
            assertEquals(emptyList(), device().shown.first().hosts)
            assertEquals(emptySet(), traces())
        }
    }

    /** The phone had let the office in, which had let the attic in: a yes for the attic was about the phone alone, and says nothing of it once the office is out too. */
    @Test
    fun aGuestThatWasKeptByATryThatFailedIsAskedAboutOnceTheNextOneIsTakenOut() = household {
        val office = anOfficeByThePhone()
        val attic = JournalBench.launch(driver(), clock, io, ATTIC, "Attic")
        office.admit(attic)
        val last = office.household.open()!!.use { it.keyring.bytes }
        listOf(tv, phone).forEach { check(it.household.follow(last)) }
        storage.learnFrom(tv)
        open(phone)
        open(tv)
        phone.engine(storage).revoke(setOf(tv.id))
        open(phone)
        takingBack { cut, look, device ->
            val guests = mapOf(office.id to setOf(Doubt.GUEST), attic.id to setOf(Doubt.GUEST))
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, setOf(phone.id), guests) }
            assertEquals(guests, look().formerChoice?.confirmed, "nothing changed")
            device().remove(office.id)
            val again = look()
            assertEquals(setOf(attic.id) to emptySet(), again.devices.cameBy - again.devices.leaving to again.formerChoice?.confirmed.orEmpty().of(Doubt.GUEST))

            // The place that this device had is good after all.
            storage.keyrings.remove(storage.keyrings.lastKey())
            cut(false)
            delay(10.minutes)
            assertEquals(setOf(tv.id, kitchen.id, attic.id), tv.active())
            assertEquals(listOf(office.id to listOf(attic.id)), device().shown.first().guests.map { asked -> asked.from.id to asked.devices.map { it.id } })
        }
    }

    /** Nothing else would have it exchange: it does not wait for the next change to take out the one that the user took out. */
    @Test
    fun whatIsSaidOfTheDevicesWakesAnExchangeThatIsUpToDate() = household {
        val engine = tv.engine(storage)
        val app = launch { engine.run() }
        delay(1.minutes)
        assertEquals(SyncState.UP_TO_DATE, engine.state.value)
        JoinTries(tv.database, clock, io).note(PlacesChosen(tv.household.open()!!.use { "${it.keyring.vault}" }, setOf(phone.id, kitchen.id), setOf(phone.id)))
        delay(1.minutes)
        app.cancelAndJoin()
        assertEquals(setOf(tv.id, kitchen.id), tv.active())
    }

    /** The user said nothing of it: that try came to nothing, and nobody asked for it to leave. */
    @Test
    fun oneThatWasOnlyProposedToLeaveStaysOnceTheVaultIsNotToBeTakenBackAnyMore() = household {
        steal()
        takingBack { _, look, device ->
            assertFailsWith<StorageException> { device().takeBack(words, look().devices, setOf(phone.id, kitchen.id), along = setOf(kitchen.id)) }
            storage.keyrings.remove(4)
            delay(10.minutes)
            assertEquals(setOf(tv.id, kitchen.id), tv.active())
            assertNull(JoinTries(tv.database, clock, io).chosen())
            assertEquals(setOf(phone.id), TakenOutHere(tv.database, clock).of(tv.household.place()!!.vault).keys)
        }
    }

    /** It would be proposed again to whoever joins by the words. */
    @Test
    fun whatWasSaidOfTheDevicesIsForgottenOnceThereIsNothingToTakeBack() = household {
        steal()
        takingBack { _, look, device ->
            val seen = look().devices
            suspend fun chosen() = JoinTries(tv.database, clock, io).chosen()
            assertFailsWith<StorageException> { device().takeBack(words, seen, setOf(phone.id)) }
            assertEquals(setOf(phone.id), chosen()?.leaving)
            assertEquals(TakeBackOutcome.Taken, tv.takeBack(words))
            assertEquals(TakeBackOutcome.NothingToTake, assertIs<TakeBackReading.Refused>(device().lookBeforeTakingBack(words)).why)
            assertNull(chosen())
            assertEquals(TakeBackOutcome.NothingToTake, device().takeBack(words, seen, setOf(phone.id)))
            assertNull(chosen())

            val elsewhere = PlacesChosen("another-vault", setOf(phone.id), setOf(phone.id))
            JoinTries(tv.database, clock, io).note(elsewhere)
            device().lookBeforeTakingBack(words)
            assertEquals(elsewhere, chosen())
        }
    }

    /** What the exchange of [device] comes to, once the storage answers it as it does a device that it was told to refuse. */
    private suspend fun CoroutineScope.exchangeOf(device: JournalBench): SyncState {
        storage.before = { if (device.id in storage.dropped) throw StorageException(isTokenRefused = true) }
        val engine = device.engine(storage)
        val app = launch { engine.run() }
        delay(60.seconds)
        return engine.state.value.also {
            app.cancelAndJoin()
            storage.before = {}
        }
    }

    /** A first try took it out and was cut short: it has its place still, and no access any more. */
    @Test
    fun oneThatAFormerTryCutOffIsSaidToBeSoOnceItIsKept() = household {
        steal()
        takingBack { cut, look, device ->
            val first = look()
            assertEquals(emptySet(), first.devices.cut)
            assertFailsWith<StorageException> { device().takeBack(words, first.devices, setOf(phone.id, kitchen.id)) }
            val second = look()
            assertEquals(setOf(phone.id, kitchen.id), second.devices.cut)
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, second.devices, setOf(phone.id)))
            delay(5.seconds)
            assertEquals(setOf(tv.id, kitchen.id), tv.active())
            assertEquals(setOf(kitchen.id), device().shown.first().cut, "one that is out is no news")
        }
    }

    /** The storage was asked to refuse the phone, and did not answer. */
    @Test
    fun oneThatTheStorageDidNotAnswerForIsNotSaidToBeCutOff() = household {
        steal()
        takingBack { cut, look, device ->
            val first = look()
            storage.before = { if (it == FakeStorage.DROP) throw StorageException() }
            assertFailsWith<StorageException> { device().takeBack(words, first.devices, setOf(phone.id)) }
            storage.before = {}
            val second = look().devices
            assertEquals(emptySet<String>() to setOf(phone.id), second.cut to second.mayBeCut)
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, second, emptySet()))
            device().shown.first().let { assertEquals(emptySet<String>() to setOf(phone.id), it.cut to it.mayBeCut) }

            device().remove(phone.id)
            delay(5.seconds)
            val refused = CutOffDevices(tv.database, clock)
            assertEquals(setOf(phone.id) to emptySet(), refused.of(second.vault) to refused.doubtful(second.vault), "it answered")
        }
    }

    /** One request each: the answer for the first one is sure, whatever becomes of the next. */
    @Test
    fun oneThatTheStorageAnsweredForIsToldApartFromTheNext() = household {
        steal()
        takingBack { _, look, device ->
            val first = look()
            storage.dropped.clear()
            storage.before = { if (it == FakeStorage.DROP && storage.dropped.isNotEmpty()) throw StorageException() }
            assertFailsWith<StorageException> { device().takeBack(words, first.devices, setOf(phone.id, kitchen.id)) }
            storage.before = {}
            val second = look().devices
            assertEquals(storage.dropped.toSet(), second.cut)
            assertEquals(setOf(phone.id, kitchen.id) - second.cut, second.mayBeCut)
            assertEquals(1, second.cut.size)
        }
    }

    /** Whoever took it out had the storage refuse it. */
    @Test
    fun oneThatComesBackByTheWordsIsSaidToBeCutOff() = household {
        tv.removeHere(kitchen)
        steal()
        takingBack { cut, look, device ->
            cut(false)
            val seen = look().devices
            assertEquals(setOf(kitchen.id) to setOf(kitchen.id), seen.returning to seen.cut)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, seen, setOf(phone.id), mapOf(kitchen.id to setOf(Doubt.RETURNING))))
            assertEquals(setOf(kitchen.id), device().shown.first().cut)
        }
    }

    /** The television takes the vault back by its list, each time as at another launch of the app, from a storage that is cut at first. */
    private suspend fun CoroutineScope.takingBack(body: suspend (cut: (Boolean) -> Unit, look: suspend () -> TakeBackReading.Found, device: () -> HouseholdDevices) -> Unit) {
        var isCut = true
        val recovery = object : RecoveryStorage by HttpRecoveryStorage(HttpClient(OkHttp), "http://127.0.0.1:1") {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean =
                if (isCut) throw StorageException() else storage.takeBack(expected, inForce, next).also { if (isAnswerLost) throw StorageException() }

            override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = throw StorageException()
        }
        tv.household.keepingStorage(KeptStorage("https://coffre.example.org", "fictive-token"), tv.device) { true }
        val exchange = VaultExchange({ tv.household }, MutableStateFlow(true), engineAt = { _, _ -> tv.engine(storage) })
        val following = launch { exchange.follow() }
        exchange.engine.first { it != null }
        delay(5.seconds)
        fun launched() = DevicesOfHousehold(tv.database, tv.household, exchange, tv.guard, clock, io, hostAt = { error("nobody is added") }, recoveryAt = { recovery })
        body({ isCut = it }, { assertIs<TakeBackReading.Found>(launched().lookBeforeTakingBack(words)) }, ::launched)
        following.cancelAndJoin()
    }

    /** Whoever had the phone may have let another one in: the user is asked until there is an answer, at another launch of the app too, and again once the phone is taken out again. */
    @Test
    fun thoseThatADeviceHadLetInAreAskedAboutUntilTheUserAnswers() = household {
        val office = anOfficeByThePhone()
        takingBack { _, _, device ->
            suspend fun asked() = device().shown.first().guests.associate { asked -> asked.from.id to asked.devices.map { it.id } }
            val question = mapOf(phone.id to listOf(office.id))
            assertEquals(emptyMap(), asked())
            device().remove(phone.id)
            assertEquals(question, asked(), "it is on its way out")
            delay(5.seconds)
            assertEquals(setOf(tv.id, kitchen.id, office.id), tv.active())
            assertEquals(question, asked(), "it is out")

            device().keepGuests(setOf(kitchen.id))
            assertEquals(question, asked(), "nothing was said of this one")
            device().keepGuests(setOf(office.id))
            assertEquals(emptyMap(), asked())
            device().remove(phone.id)
            assertEquals(question, asked())
        }
    }

    /** The same once the vault was taken back without the phone. */
    @Test
    fun aGuestThatIsThereOnceTheVaultWasTakenBackIsAskedAbout() = asksAboutTheGuest(Doubt.SUSPECT, isAsked = true)

    @Test
    fun aGuestThatWasKeptAsTheVaultWasTakenBackIsNotAskedAboutAgain() = asksAboutTheGuest(Doubt.GUEST, isAsked = false)

    /** The user said of the guest that it stays, for that [doubt] of it. */
    private fun asksAboutTheGuest(doubt: Doubt, isAsked: Boolean) = household {
        val office = anOfficeByThePhone()
        phone.engine(storage).revoke(setOf(tv.id))
        open(phone)
        takingBack { cut, look, device ->
            cut(false)
            assertEquals(TakeBackOutcome.Taken, device().takeBack(words, look().devices, setOf(phone.id), mapOf(office.id to setOf(doubt))))
            delay(5.seconds)
            assertEquals(setOf(tv.id, kitchen.id, office.id), tv.active())
            assertEquals(if (isAsked) listOf(office.id) else emptyList(), device().shown.first().guests.flatMap { it.devices }.map { it.id })
        }
    }

    private suspend fun CoroutineScope.anOfficeByThePhone(): JournalBench {
        val office = JournalBench.launch(driver(), clock, io, OFFICE, "Office")
        phone.admit(office)
        check(tv.household.follow(phone.household.open()!!.use { it.keyring.bytes }))
        storage.learnFrom(tv)
        open(phone)
        open(tv)
        return office
    }

    /** The user took the phone out, and the storage has yet to hear of it: it is to leave here too, with the one that it let in. */
    @Test
    fun thoseThatTheUserTakesOutAlreadyAreToLeaveWithTheirGuests() = household {
        val office = anOfficeByThePhone()
        phone.engine(storage).revoke(setOf(tv.id))
        open(phone)
        tv.engine(storage).revoke(setOf(phone.id))
        val seen = found(tv.engine(storage).lookBeforeTakingBack(words))
        assertEquals(setOf(phone.id), seen.leaving)
        assertEquals(setOf(office.id), seen.cameBy)
        assertEquals(phone.id, seen.members.single { it.id == office.id }.addedBy)
    }

    /** Another device took it out before this one did: whoever it let in is there still, and the user has yet to hear of it. */
    @Test
    fun oneThatIsOutAlreadyIsStillToldToLeaveForThoseThatItLetIn() = household {
        val office = anOfficeByThePhone()
        open(kitchen)
        kitchen.engine(storage).revoke(setOf(phone.id))
        open(kitchen)
        open(tv)
        PendingRemovals(tv.database, clock, io).add(setOf(phone.identifier()))
        kitchen.engine(storage).revoke(setOf(tv.id))
        open(kitchen)
        val seen = found(tv.engine(storage).lookBeforeTakingBack(words))
        assertEquals(setOf(kitchen.id, office.id), seen.devices.map { it.id }.toSet())
        assertEquals(setOf(phone.id) to setOf(office.id), seen.leaving to seen.cameBy)
    }

    @Test
    fun whatCameSinceTheUserLookedIsNotSetAsideUnseen() = household {
        steal()
        val engine = tv.engine(storage)
        val seen = found(engine.lookBeforeTakingBack(words))
        storage.keyrings[5] = listOf(unsignedAfter(storage.keyrings.getValue(4).single()))
        assertEquals(TakeBackOutcome.Refused, engine.takeBack(words, setOf(phone.id), seen) { _, _, _ -> error("asked") })
        assertEquals("3", tv.texts("SELECT max(version) || '' FROM keyring").single())
    }

    @Test
    fun wordsThatTakeNothingBackAreSaidBeforeAnyDeviceIsShown() = household {
        val engine = tv.engine(storage)
        fun refusal(reading: TakeBackReading) = assertIs<TakeBackReading.Refused>(reading).why
        assertEquals(TakeBackOutcome.NothingToTake, refusal(engine.lookBeforeTakingBack(words)))
        steal()
        assertEquals(TakeBackOutcome.WrongWords(WordsFault.WrongCount(1)), refusal(engine.lookBeforeTakingBack("abandon")))
        assertEquals(TakeBackOutcome.OtherWords, refusal(engine.lookBeforeTakingBack("abandon ".repeat(23) + "art")))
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
