package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.PairingGuest
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.JournalStorage
import io.github.zimbrel.qorvel.core.sync.KeyringIssue
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.TakeBackOutcome
import io.github.zimbrel.qorvel.core.sync.TakeBackReading
import io.github.zimbrel.qorvel.core.sync.VaultExchange
import io.github.zimbrel.qorvel.core.sync.rig.RigVault
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.syncclient.HttpHostStorage
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpPairedStorage
import io.github.zimbrel.qorvel.syncclient.PairingClient
import io.github.zimbrel.qorvel.syncclient.PairingEnded
import io.github.zimbrel.qorvel.syncclient.PairingSlot
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** A device of the vault shows the others, takes them out and lets a new one in, on the real server. Fictive values only. */
internal class HouseholdDevicesTest : WordsOnServer() {
    private val pairing = PairingClient(client, base, pollMillis = 100)
    private val newcomers = HttpPairedStorage(client, base, pairing = pairing)

    /** The mailbox of the last code shown. */
    private var mailbox = ""

    /** What the storage does to a device that adds another one. */
    private var changing: (HostStorage) -> HostStorage = { it }

    /** What the storage does to the exchange of the television. */
    private var exchanging: (JournalStorage) -> JournalStorage = { it }
    private val time = TestTimeSource()

    private inner class Television(val app: JournalBench, val made: RigVault, scope: CoroutineScope) {
        private val inFront = MutableStateFlow(true)
        private val exchange = VaultExchange({ app.household }, inFront, engineAt = { _, place -> app.engine(exchanging(HttpJournalStorage(client, base, place.vault, place.deviceToken))) })
        val following = scope.launch { exchange.follow() }
        val devices: HouseholdDevices = DevicesOfHousehold(
            app.database, app.household, exchange, app.guard, clock, Dispatchers.IO,
            hostAt = { place ->
                val http = HttpHostStorage(client, base, place.vault, place.deviceToken, pairing = PairingClient(client, base, place.deviceToken, pollMillis = 100))
                changing(object : HostStorage by http {
                    override suspend fun open(mailbox: String) = http.open(mailbox).also { this@HouseholdDevicesTest.mailbox = mailbox }
                })
            },
            recoveryAt = { real }, time,
        )

        suspend fun ready() = apply { exchange.state.first { it == SyncState.UP_TO_DATE } }

        suspend fun names() = app.household.members().associate { it.name to it.isActive }
    }

    /** What [prepare] does is done before there is a vault. */
    private fun onTelevision(prepare: suspend (JournalBench) -> Unit = {}, body: suspend CoroutineScope.(Television) -> Unit) = run {
        val app = device(DEVICE, "Living room").also { prepare(it) }
        val made = app.makeVaultOn(client, base)
        app.household.keepingStorage(KeptStorage(base, made.deviceToken), app.device) { true }
        val tv = Television(app, made, this).ready()
        body(tv)
        tv.following.cancelAndJoin()
    }

    private suspend fun JournalBench.types(code: String) =
        JoinByShortCode(database, household, clock, Dispatchers.IO).meet(newcomers, base, code, DeviceDescription("Bedroom", "android-tv"))

    private suspend fun DeviceInvitation.met() = assertIs<InvitationReading.Met>(meet()).device

    private suspend fun assertTheMailboxIsGone() {
        assertFailsWith<PairingEnded> { pairing.read(mailbox, PairingSlot.Reveal) }
    }

    @Test
    fun aDeviceThatTypedTheCodeIsInTheListOnceBothUsersSaidYes() = onTelevision { tv ->
        val bedroom = device(PHONE, "Bedroom")
        val invitation = tv.devices.invite(isTyped = true)
        assertNull(invitation.qrCode)
        val typing = async { bedroom.types(invitation.shortCode!!) }
        val here = invitation.met()
        val there = assertIs<CodeReading.Met>(typing.await()).device
        assertEquals(there.code, here.code)
        assertEquals("Bedroom", here.name)
        assertEquals(mapOf("Living room" to true), tv.names(), "nobody said yes")

        val joining = async { there.join() }
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertIs<JoinOutcome.Done>(joining.await())
        val shown = tv.devices.shown.first { it.members.size == 2 }
        assertEquals(listOf(here.id), shown.members.filterNot { it.isThisOne }.map { it.id })
        assertEquals(base, shown.origin)
    }

    @Test
    fun aDeviceThatReadTheQrCodeIsAddedToo() = onTelevision { tv ->
        val phone = device(PHONE, "Phone")
        val invitation = tv.devices.invite(isTyped = false)
        assertNull(invitation.shortCode)
        assertFalse(mailbox in "$invitation" || invitation.qrCode!! in "$invitation")
        val joining = JoinByPairing(phone.database, phone.household, clock, Dispatchers.IO)
        val presented = joining.present(DeviceDescription("Phone", "android"), isInPlace = false)!!
        val reading = PairingGuest.scan(invitation.qrCode!!, presented.device)
        val meeting = async { invitation.met() }
        pairing.fill(mailbox, PairingSlot.Commitment, reading.commitment)
        pairing.fill(mailbox, PairingSlot.Reveal, reading.reveal(pairing.waitSlot(mailbox, PairingSlot.Response)))
        val here = meeting.await()
        val guest = reading.agree()
        assertEquals(guest.code, here.code)
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertIs<JoinOutcome.Done>(joining.join(presented, guest.join(userSaidYes = true), reading.mailbox, StorageOrigin(base), newcomers))
        assertEquals(mapOf("Living room" to true, "Phone" to true), tv.names())
    }

    private suspend fun CoroutineScope.meet(tv: Television, by: List<PinPass> = emptyList()): InvitedDevice {
        val bedroom = device(PHONE, "Bedroom")
        val invitation = tv.devices.invite(isTyped = true, by)
        val typing = async { bedroom.types(invitation.shortCode!!) }
        return invitation.met().also { typing.await() }
    }

    private suspend fun JournalBench.aPin() = pins.secretOf(assertNotNull(Pin.of("1379")))

    /** The one that comes brings its own adults, whose PIN whoever has it may know: it would give another one to those who are here. */
    @Test
    fun noDeviceIsAddedWithoutThePinOfAnAdult() {
        var granny = ""
        var child = ""
        onTelevision({
            it.profiles.ensureDefault()
            granny = it.profiles.current().id
            // The clock stands still: the oldest one would be either of them.
            assertEquals(ProfileChange.DONE, it.profiles.use(granny))
            child = assertNotNull(it.profiles.createChild("Child", it.aPin()))
            assertEquals(ProfileChange.DONE, it.profiles.setPin(granny, it.aPin()))
            assertEquals(ProfileChange.DONE, it.profiles.use(child))
        }) { tv ->
            // One that comes back from having been taken out is another device as well.
            val back = KeyringIssue(KeyringIssue.Kind.RETURNED, setOf("d4"), ByteArray(32))
            for (passes in listOf(emptyList(), listOf(PinPass(child)), listOf(PinPass("gone")))) {
                assertFailsWith<PinNeededToInviteException>("$passes") { tv.devices.allow(back, passes) }
                for (isTyped in listOf(false, true)) assertFailsWith<PinNeededToInviteException>("$passes") { tv.devices.invite(isTyped, passes) }
                assertFailsWith<PinNeededToInviteException>("$passes") { tv.devices.answer("https://example.org", passes) }
            }
            assertEquals("", mailbox, "the storage is asked for nothing")
            val passes = listOf(PinPass(child), PinPass(granny))
            tv.devices.allow(back, passes)
            assertIs<QrReading.Wrong>(tv.devices.answer("https://example.org", passes))
            assertEquals(LetInOutcome.ADMITTED, meet(tv, passes).letIn())
            assertEquals(setOf("Living room", "Bedroom"), tv.names().keys)
        }
    }

    /** It may come from another device, between the code and the yes. */
    @Test
    fun aPinThatAnAdultGotSinceTheCodeWasShownIsAskedForAsTheDeviceIsLetIn() = onTelevision({ it.profiles.ensureDefault() }) { tv ->
        val here = meet(tv)
        assertNotNull(tv.app.pins.create(tv.app.profiles.current().id, assertNotNull(Pin.of("1379"))))
        assertEquals(LetInOutcome.PIN_NEEDED, here.letIn())
        assertEquals(setOf("Living room"), tv.names().keys)
        assertTheMailboxIsGone()
        assertEquals(LetInOutcome.OVER, here.letIn())
        assertEquals(setOf("Living room"), tv.names().keys)
    }

    @Test
    fun aNoAddsNothingWhateverComesNext() = onTelevision { tv ->
        val here = meet(tv)
        here.refuse()
        assertTheMailboxIsGone()
        assertEquals(LetInOutcome.OVER, here.letIn())
        assertEquals(setOf("Living room"), tv.names().keys)
    }

    /** The other device said no, or the five minutes are over, while the question is on the screen. */
    @Test
    fun aYesThatComesTooLateAddsNothing() = onTelevision { tv ->
        val here = meet(tv)
        PairingClient(client, base, tv.made.deviceToken).close(tv.made.vault, mailbox)
        here.awaitEnd()
        assertEquals(LetInOutcome.OVER, here.letIn())
        assertEquals(setOf("Living room"), tv.names().keys)
    }

    @Test
    fun aYesCanBeSaidAgainAfterAFailureOfTheNetwork() = onTelevision { tv ->
        val failing = mutableSetOf("isOpen", "approve")
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun isOpen(mailbox: String) = if (failing.remove("isOpen")) throw IOException("cut") else storage.isOpen(mailbox)

                override suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray) =
                    if (failing.remove("approve")) throw IOException("cut") else storage.approve(mailbox, device, enrolmentTokenHash)
            }
        }
        val here = meet(tv)
        assertEquals(LetInOutcome.UNANSWERED, here.letIn())
        assertEquals(setOf("Living room"), tv.names().keys, "nothing told that the other device was there still")
        assertEquals(LetInOutcome.UNANSWERED, here.letIn())
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertEquals(setOf("Living room", "Bedroom"), tv.names().keys)
    }

    /** Something else answered in the place of the storage, which is left alone since: whoever says yes again does not wait for that to be over. */
    @Test
    fun aYesSaidAgainIsAskedOfAStorageThatWasLeftAlone() = onTelevision { tv ->
        var isAway = false
        var isLeftAlone = false
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun isOpen(mailbox: String): Boolean {
                    if (isAway) isLeftAlone = true
                    if (isLeftAlone) throw IOException("left alone")
                    return storage.isOpen(mailbox)
                }

                override fun askAgain() {
                    isLeftAlone = false
                }
            }
        }
        val here = meet(tv)
        isAway = true
        assertEquals(LetInOutcome.UNANSWERED, here.letIn())
        isAway = false
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
    }

    /** The five minutes are over since the yes that was not answered: another one adds nothing. */
    @Test
    fun aYesSaidAgainTooLateOnlyLooksAtWhatTheFirstOneDid() = onTelevision { tv ->
        var isCut = false
        exchanging = { storage ->
            object : JournalStorage by storage {
                override suspend fun replaceKeyring(expected: Long, next: ByteArray): Boolean {
                    if (isCut) throw IOException("cut")
                    return storage.replaceKeyring(expected, next)
                }
            }
        }
        tv.following.cancelAndJoin()
        val cut = Television(tv.app, tv.made, this).ready()
        val here = meet(cut)
        isCut = true
        assertEquals(LetInOutcome.UNANSWERED, here.letIn())
        isCut = false
        time += 5.minutes
        assertEquals(LetInOutcome.OVER, here.letIn())
        assertEquals(setOf("Living room"), cut.names().keys)
        cut.following.cancelAndJoin()
    }

    @Test
    fun aDeviceThatHasItsPlaceAndNoTokenOnceTheTimeIsUpGetsNoneAnyMore() = onTelevision { tv ->
        changing = { storage ->
            object : HostStorage by storage {
                private var isCut = true

                override suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray) {
                    if (isCut) throw IOException("cut").also { isCut = false }
                    storage.approve(mailbox, device, enrolmentTokenHash)
                }
            }
        }
        val here = meet(tv)
        assertEquals(LetInOutcome.UNANSWERED, here.letIn())
        time += 5.minutes
        assertEquals(LetInOutcome.ADMITTED_WITHOUT_TOKEN, here.letIn())
    }

    /** The answer to the yes was lost, and the other device went on by itself. */
    @Test
    fun aDeviceThatHasItsTokenAlreadyIsAdded() = onTelevision { tv ->
        changing = { storage ->
            object : HostStorage by storage {
                private var isCut = true

                override suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray) {
                    storage.approve(mailbox, device, enrolmentTokenHash)
                    if (isCut) throw IOException("cut").also { isCut = false }
                }
            }
        }
        val bedroom = device(PHONE, "Bedroom")
        val invitation = tv.devices.invite(isTyped = true)
        val typing = async { bedroom.types(invitation.shortCode!!) }
        val here = invitation.met()
        val there = assertIs<CodeReading.Met>(typing.await()).device
        val joining = async { there.join() }
        assertEquals(LetInOutcome.UNANSWERED, here.letIn())
        assertIs<JoinOutcome.Done>(joining.await())
        time += 5.minutes
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertEquals(mapOf("Living room" to true, "Bedroom" to true), tv.names())
    }

    /** A request that takes too long is no reason to leave: whoever said yes is told. */
    @Test
    fun aRequestThatTakesTooLongIsAFailureLikeAnother() = onTelevision { tv ->
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray): Unit = withTimeout(1) { awaitCancellation() }

                override suspend fun close(mailbox: String): Unit = withTimeout(1) { awaitCancellation() }
            }
        }
        val here = meet(tv)
        assertEquals(LetInOutcome.UNANSWERED, here.letIn())
        here.refuse()
    }

    /** One code at a time: the storage waits for the device of the last one still. */
    @Test
    fun aSecondCodeWhileAnotherDeviceIsAwaitedSaysWhy() = onTelevision { tv ->
        tv.devices.invite(isTyped = true)
        assertFailsWith<PairingUnderWayException> { tv.devices.invite(isTyped = true) }
    }

    /** The app is left, or Back pressed, and a new code asked for at once: the storage lets go of the former one first. */
    @Test
    fun aNewCodeWaitsForTheFormerOneToBeGone() = onTelevision { tv ->
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun close(mailbox: String) {
                    delay(500)
                    storage.close(mailbox)
                }
            }
        }
        repeat(3) {
            val invitation = tv.devices.invite(isTyped = true)
            val meeting = launch(start = CoroutineStart.UNDISPATCHED) { invitation.meet() }
            meeting.cancel()
        }
        meet(tv).refuse()
        assertIs<InvitedDevice>(meet(tv))
    }

    /** Somebody else had it known by the storage before the yes: this device cannot say what token it has. */
    @Test
    fun aDeviceThatTheStorageKnewBeforeTheYesIsHalfThere() = onTelevision { tv ->
        lateinit var joining: Deferred<JoinOutcome>
        val raw = PairingClient(client, base, tv.made.deviceToken)
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray) {
                    raw.approve(tv.made.vault, mailbox, device, enrolmentTokenHash)
                    assertIs<JoinOutcome.Done>(joining.await())
                    raw.close(tv.made.vault, mailbox)
                    storage.approve(mailbox, device, enrolmentTokenHash)
                }
            }
        }
        val bedroom = device(PHONE, "Bedroom")
        val invitation = tv.devices.invite(isTyped = true)
        val typing = async { bedroom.types(invitation.shortCode!!) }
        val here = invitation.met()
        val there = assertIs<CodeReading.Met>(typing.await()).device
        joining = async { there.join() }
        assertEquals(LetInOutcome.ADMITTED_WITHOUT_TOKEN, here.letIn())
    }

    /** Its place comes before its token: the user is to take it out and to begin again. */
    @Test
    fun aDeviceThatTheStorageGivesNoTokenIsSaidToBeHalfThere() = onTelevision { tv ->
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray): Unit = throw PairingEnded()
            }
        }
        val here = meet(tv)
        assertEquals(LetInOutcome.ADMITTED_WITHOUT_TOKEN, here.letIn())
        assertEquals(mapOf("Living room" to true, "Bedroom" to true), tv.names())
        tv.devices.remove(here.id)
        tv.devices.shown.first { shown -> shown.leaving.isEmpty() && shown.members.any { it.id == here.id && !it.isActive } }
    }

    @Test
    fun whatNoDeviceSendsClosesTheMailbox() = onTelevision { tv ->
        val invitation = tv.devices.invite(isTyped = true)
        val meeting = async { invitation.meet() }
        pairing.fill(mailbox, PairingSlot.Commitment, ByteArray(33) { 1 })
        pairing.waitSlot(mailbox, PairingSlot.Response)
        pairing.fill(mailbox, PairingSlot.Reveal, ByteArray(300) { 2 })
        assertEquals(InvitationReading.Spoiled, meeting.await())
        assertTheMailboxIsGone()
    }

    /** The app is left while the code is on the screen. */
    @Test
    fun aCodeThatIsLeftIsWorthNothing() = onTelevision { tv ->
        val invitation = tv.devices.invite(isTyped = true)
        val waiting = CompletableDeferred<Unit>()
        val meeting = launch {
            waiting.complete(Unit)
            invitation.meet()
        }
        waiting.await()
        assertNull(pairing.read(mailbox, PairingSlot.Commitment))
        meeting.cancelAndJoin()
        assertTheMailboxIsGone()
        assertEquals(CodeReading.Over, device(PHONE, "Bedroom").types(invitation.shortCode!!))
    }

    @Test
    fun aDeviceDoesNotTakeItselfOut() = onTelevision { tv ->
        assertFailsWith<IllegalArgumentException> { tv.devices.remove(tv.app.household.members().single().id) }
        assertEquals(emptySet(), tv.devices.shown.first().leaving)
    }

    /** The storage does not answer: the list says that it is leaving, at the next launch too. */
    @Test
    fun aDeviceLeavesOnceTheStorageAnswers() = onTelevision { tv ->
        val here = meet(tv)
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        tv.following.cancelAndJoin()
        tv.devices.remove(here.id)
        assertEquals(setOf(here.id), tv.devices.shown.first().leaving)
        val next = Television(tv.app, tv.made, this)
        val shown = next.devices.shown.first { shown -> shown.members.any { !it.isActive } }
        assertEquals(emptySet(), shown.leaving)
        next.following.cancelAndJoin()
    }

    @Test
    fun wordsThatAreNotThoseOfTheVaultAskTheStorageForNothing() = onTelevision { tv ->
        val reading = tv.devices.lookBeforeTakingBack("abandon")
        assertIs<TakeBackOutcome.WrongWords>(assertIs<TakeBackReading.Refused>(reading).why)
        assertEquals(TakeBackOutcome.NothingToTake, assertIs<TakeBackReading.Refused>(tv.devices.lookBeforeTakingBack(tv.made.words)).why)
    }
}
