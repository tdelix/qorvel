package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.KeptStorage
import io.github.zimbrel.qorvel.core.crypto.LanPlace
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.PairingGuest
import io.github.zimbrel.qorvel.core.crypto.ShownCodeOfGuest
import io.github.zimbrel.qorvel.core.crypto.ShownLink
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.SyncState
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** A television shows a QR code that the phone of a vault reads: it is let in over a local network or by the address of the storage, on the real server. Fictive values only. */
internal class ShownCodeTest : WordsOnServer() {
    private val pairing = PairingClient(client, base, pollMillis = 100)
    private val newcomers = HttpPairedStorage(client, base, pairing = pairing)
    private val time = TestTimeSource()
    private val home = Home()

    /** The mailboxes that the phone opened. */
    private val mailboxes = mutableListOf<String>()

    /** What the storage does to the phone. */
    private var changing: (HostStorage) -> HostStorage = { it }

    /** What the storage at an address does to the television. */
    private var storageAt: (String) -> GuestStorage = { if (it == ORIGIN) newcomers else error("nobody goes to $it") }

    /** The network that both devices are on. */
    private class Home : LocalNetwork {
        val heard = Channel<HeardMessage>(Channel.UNLIMITED)
        val sent = Channel<ByteArray>(Channel.UNLIMITED)
        var isUsable = true
        var isDelivering = true

        /** Whether the system fails on whatever is asked of it. */
        var isBroken = false

        /** Whether messages come from elsewhere without end. */
        var isFlooded = false
        var address = TELEVISION
        var closed = 0

        /** What Android does of the thread that draws the screen. */
        private fun asked() {
            check(!Thread.currentThread().name.startsWith(SCREEN)) { "the network is asked from the screen" }
            check(!isBroken) { "no network answers" }
        }

        override suspend fun listen(): LocalPort? = if (!isUsable) null else object : LocalPort {
            init {
                asked()
            }

            override val address = this@Home.address
            override val port = 40_000

            override suspend fun receive() = if (isFlooded) HeardMessage(ByteArray(10), byteArrayOf(8, 8, 8, 8)) else heard.receive()

            override fun close() {
                closed++
            }
        }

        override suspend fun send(message: ByteArray, address: ByteArray, port: Int): Boolean {
            if (!isUsable) return false
            asked()
            assertContentEquals(TELEVISION, address)
            assertEquals(40_000, port)
            sent.send(message)
            if (isDelivering) say(message)
            return true
        }

        fun say(message: ByteArray, from: ByteArray = TELEPHONE) = check(heard.trySend(HeardMessage(message, from)).isSuccess)

        override fun isBroadcast(address: ByteArray): Boolean {
            asked()
            return address.last() == 255.toByte()
        }
    }

    private inner class Phone(val app: JournalBench, val made: RigVault, scope: CoroutineScope) {
        val raw = PairingClient(client, base, made.deviceToken, pollMillis = 100)
        private val exchange = VaultExchange({ app.household }, MutableStateFlow(true), engineAt = { _, place -> app.engine(HttpJournalStorage(client, base, place.vault, place.deviceToken)) })
        val following = scope.launch { exchange.follow() }
        val devices: HouseholdDevices = DevicesOfHousehold(
            app.database, app.household, exchange, app.guard, clock, Dispatchers.IO,
            hostAt = { place ->
                val http = HttpHostStorage(client, base, place.vault, place.deviceToken, pairing = raw)
                changing(object : HostStorage by http {
                    override suspend fun open(mailbox: String) = http.open(mailbox).also { mailboxes += mailbox }
                })
            },
            recoveryAt = { real }, network = home,
        )

        suspend fun ready() = apply { exchange.state.first { it == SyncState.UP_TO_DATE } }

        suspend fun read(code: ShownCode) = assertIs<QrReading.Read>(devices.answer(code.qrCode)).code

        suspend fun names() = app.household.members().map { it.name }.toSet()
    }

    /** What [prepare] does is done before there is a vault. */
    private fun onPhone(prepare: suspend (JournalBench) -> Unit = {}, body: suspend CoroutineScope.(Phone) -> Unit) = run {
        val app = device(DEVICE, NAME).also { prepare(it) }
        val made = app.makeVaultOn(client, base)
        // The one that it tells is reached at the address of the test.
        app.household.keepingStorage(KeptStorage(ORIGIN, made.deviceToken), app.device) { true }
        val phone = Phone(app, made, this).ready()
        body(phone)
        phone.following.cancelAndJoin()
    }

    private suspend fun television() = device(PHONE, "Bedroom")

    private suspend fun JournalBench.shows(network: LocalNetwork? = home, searching: Duration = 20.seconds) = assertIs<CodeToShow.Shown>(
        JoinByShownCode(database, household, clock, Dispatchers.IO, network, { storageAt(it) }, time, searching).show(DeviceDescription("Bedroom", "android-tv")),
    ).code

    /** Whatever it hears of goes to [guests] too. */
    private suspend fun JournalBench.showsTelling(guests: MutableList<PairingGuest>): ShownCode {
        Libsodium.load()
        val joining = JoinByPairing(database, household, clock, Dispatchers.IO)
        val presented = joining.present(DeviceDescription("Bedroom", "android-tv"), isAnew = true)!!
        val shown = ShownCodeOfGuest(presented.device, LanPlace(TELEVISION, 40_000))
        return ShownCode(joining, presented, shown, home.listen(), { storageAt(it) }, Dispatchers.IO, time, 20.seconds) { message -> shown.heard(message).also { guests += it } }
    }

    /** The keys that are set aside for the last code, null when there are none. */
    private suspend fun JournalBench.keysAside() = secrets.get(DevicePairStore.ASIDE_SIGNING)

    /** Whoever runs there leaves as what they waited for comes back from elsewhere. */
    private class Leaving : CoroutineDispatcher() {
        private val times = AtomicInteger()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            if (times.incrementAndGet() == 2) context[Job]!!.cancel()
            Dispatchers.Default.dispatch(context, block)
        }
    }

    private suspend fun assertAdded(phone: Phone, tv: JournalBench, here: InvitedDevice, there: MetDevice) = coroutineScope {
        assertEquals(here.code, there.code)
        assertEquals("Bedroom", here.name)
        assertEquals(ORIGIN, there.storageOrigin)
        assertTrue(there.asksUser)
        assertEquals(setOf(NAME), phone.names(), "nobody said yes")
        assertEquals(VaultState.NONE, tv.household.state())
        val joining = async { there.join() }
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertIs<JoinOutcome.Done>(joining.await())
        assertEquals(setOf(NAME, "Bedroom"), phone.names())
        assertEquals(ORIGIN, tv.household.storage()?.origin)
    }

    /** It may come from another device, between the code that was read and the yes. */
    @Test
    fun aPinThatAnAdultGotSinceTheCodeWasReadIsAskedForAsTheDeviceIsLetIn() = onPhone({ it.profiles.ensureDefault() }) { phone ->
        val code = television().shows()
        val listening = async { code.listen() }
        val here = assertIs<InvitationReading.Met>(phone.read(code).meet()).device
        assertIs<ShownReading.Met>(listening.await())
        assertNotNull(phone.app.pins.create(phone.app.profiles.current().id, assertNotNull(Pin.of("1379"))))
        assertEquals(LetInOutcome.PIN_NEEDED, here.letIn())
        assertEquals(setOf(NAME), phone.names())
    }

    @Test
    fun aTelevisionIsAddedOverTheLocalNetworkWithNothingTyped() = onPhone { phone ->
        val tv = television()
        val code = tv.shows()
        assertFalse(code.qrCode in "$code")
        val listening = async { code.listen() }
        val read = phone.read(code)
        val here = assertIs<InvitationReading.Met>(read.meet()).device
        assertNull(read.address.value)
        val there = assertIs<ShownReading.Met>(listening.await()).device
        assertTrue(code.isAnswered.value)
        assertEquals(1, home.closed, "nothing more is listened to")
        assertAdded(phone, tv, here, there)
    }

    /** The first try over the network leaves nothing behind it, and what comes late of it does not use the code up. */
    @Test
    fun theSameCodeGoesOnByTheAddressOnceTheNetworkCarriesNothing() = onPhone { phone ->
        home.isDelivering = false
        val tv = television()
        val code = tv.shows()
        val listening = launch { code.listen() }
        val read = phone.read(code)
        val meeting = async { read.meet() }
        val late = home.sent.receive()
        assertNull(read.address.value)
        read.showAddress()
        assertEquals(ORIGIN, read.address.first { it != null })
        assertEquals(2, mailboxes.toSet().size)
        assertFailsWith<PairingEnded> { pairing.read(mailboxes.first(), PairingSlot.Commitment) }
        home.say(late)
        delay(1_000)
        assertFalse(code.isAnswered.value)
        listening.cancelAndJoin()

        val there = assertIs<ShownReading.Met>(code.meetAt(ORIGIN)).device
        val here = assertIs<InvitationReading.Met>(meeting.await()).device
        assertAdded(phone, tv, here, there)
    }

    @Test
    fun aDeviceOnNoNetworkIsAddedByTheAddressAtOnce() = onPhone { phone ->
        home.isUsable = false
        val tv = television()
        val code = tv.shows()
        val read = phone.read(code)
        val meeting = async { read.meet() }
        assertEquals(ORIGIN, read.address.first { it != null })
        assertEquals(1, mailboxes.size)
        val there = assertIs<ShownReading.Met>(code.meetAt(ORIGIN)).device
        assertAdded(phone, tv, assertIs<InvitationReading.Met>(meeting.await()).device, there)
    }

    /** What a phone sends leaves from another thread than that of its screen, which the system forbids. */
    @Test
    fun theNetworkIsNeverAskedFromTheScreen() = onPhone { phone ->
        val tv = television()
        val code = tv.shows()
        val listening = async { code.listen() }
        val screen = Executors.newSingleThreadExecutor { Thread(it, SCREEN) }.asCoroutineDispatcher()
        try {
            val here = withContext(screen) {
                val read = phone.read(code)
                assertIs<InvitationReading.Met>(read.meet()).device.also { assertNull(read.address.value) }
            }
            assertAdded(phone, tv, here, assertIs<ShownReading.Met>(listening.await()).device)
        } finally {
            screen.close()
        }
    }

    /** Whatever the system says, the address is there to type, and at once. */
    @Test
    fun aNetworkThatFailsLeadsToTheAddress() = onPhone { phone ->
        val tv = television()
        val code = tv.shows()
        val read = phone.read(code)
        home.isBroken = true
        val meeting = async { read.meet() }
        assertEquals(ORIGIN, withTimeout(10.seconds) { read.address.first { it != null } })
        val there = assertIs<ShownReading.Met>(code.meetAt(ORIGIN)).device
        assertAdded(phone, tv, assertIs<InvitationReading.Met>(meeting.await()).device, there)
        assertNull(ShownLink.parse(television().shows().qrCode).at, "nor does it say where a device is that cannot listen")
    }

    /** Whoever photographed the code, or keeps a former message of it, has the television give nothing: another reading goes on. */
    @Test
    fun aMailboxThatSomebodyFilledLeavesTheCodeGood() = onPhone { phone ->
        home.isDelivering = false
        val tv = television()
        val code = tv.shows()
        val listening = async { code.listen() }
        val first = async { phone.read(code).meet() }
        val message = home.sent.receive()
        newcomers.commit(mailboxes.single(), ByteArray(33) { 1 }, ByteArray(32))
        home.say(message)
        pairing.waitSlot(mailboxes.single(), PairingSlot.Response)
        pairing.fill(mailboxes.single(), PairingSlot.Reveal, ByteArray(300) { 2 })
        assertEquals(InvitationReading.Spoiled, first.await())
        delay(1_000)
        assertFalse(code.isAnswered.value)

        home.isDelivering = true
        val here = assertIs<InvitationReading.Met>(phone.read(code).meet()).device
        assertAdded(phone, tv, here, assertIs<ShownReading.Met>(listening.await()).device)
    }

    /** Nobody has this device do more than a little, and what comes from elsewhere is not even looked at. */
    @Test
    fun whatIsSaidByOthersIsDropped() = onPhone { phone ->
        home.isDelivering = false
        val tv = television()
        val code = tv.shows()
        var looked = 0
        storageAt = { looked++; newcomers }
        val listening = async { code.listen() }
        val meeting = async { phone.read(code).meet() }
        val message = home.sent.receive()
        home.say(message, from = byteArrayOf(8, 8, 8, 8))
        home.say(message.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() })
        home.say(ByteArray(0))
        repeat(200) { home.say(ByteArray(1_500)) }
        delay(500)
        assertEquals(0, looked)
        assertFalse(code.isAnswered.value)
        home.isDelivering = true
        assertIs<ShownReading.Met>(listening.await())
        assertIs<InvitationReading.Met>(meeting.await())
    }

    /** Its secrets go with the screen, or with the time that the code had. */
    @Test
    fun whatIsLookedAtAsTheCodeEndsIsWiped() = onPhone { phone ->
        home.isDelivering = false
        val guests = mutableListOf<PairingGuest>()
        val looking = Channel<Unit>(Channel.UNLIMITED)
        storageAt = {
            object : GuestStorage by newcomers {
                override suspend fun look(mailbox: String): FirstSlot {
                    looking.send(Unit)
                    awaitCancellation()
                }
            }
        }
        suspend fun isLookedAt(code: ShownCode): Job {
            val meeting = launch { phone.read(code).meet() }
            home.say(home.sent.receive())
            return meeting
        }
        val left = television().showsTelling(guests)
        val listening = launch { left.listen() }
        val first = isLookedAt(left)
        looking.receive()
        listening.cancelAndJoin()
        first.cancelAndJoin()
        // It is over: it takes no step, where one that goes on would only find the answer wrong.
        assertFailsWith<IllegalStateException> { guests.single().reveal(ByteArray(0)) }

        while (home.sent.tryReceive().isSuccess) Unit
        val late = television().showsTelling(guests)
        val second = isLookedAt(late)
        time += 5.minutes - 1.seconds
        assertEquals(ShownReading.Expired, late.listen())
        second.cancelAndJoin()
        assertEquals(2, guests.size)
        assertFailsWith<IllegalStateException> { guests.last().reveal(ByteArray(0)) }
    }

    /** The other device came just as the screen was left: it is told so at once. */
    @Test
    fun aDeviceThatCameForNobodyIsNotLeftWaiting() = onPhone { phone ->
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun reveal(mailbox: String): ByteArray = awaitCancellation()
            }
        }
        val tv = television()
        val code = tv.shows()
        val listening = launch(Leaving()) { code.listen() }
        val meeting = launch { phone.read(code).meet() }
        listening.join()
        assertTrue(listening.isCancelled)
        assertTrue(code.isAnswered.value)
        assertFailsWith<PairingEnded> { pairing.read(mailboxes.single(), PairingSlot.Commitment) }
        assertNull(tv.keysAside())
        meeting.cancelAndJoin()
    }

    /** They were drawn for that code alone. */
    @Test
    fun theKeysOfACodeThatIsShownNoMoreAreKeptNoLonger() = run {
        val tv = television()
        val former = tv.shows()
        val next = tv.shows()
        val its = assertNotNull(tv.keysAside())
        former.giveUp()
        assertEquals(its, tv.keysAside(), "those of another code are not its own")
        next.giveUp()
        assertNull(tv.keysAside())
        val left = launch(Leaving()) { tv.shows() }
        left.join()
        assertTrue(left.isCancelled)
        assertNull(tv.keysAside(), "nobody was given it")
        val expiring = tv.shows()
        assertNotNull(tv.keysAside())
        time += 5.minutes
        assertEquals(ShownReading.Expired, expiring.listen())
        assertNull(tv.keysAside())
    }

    /** Messages that come one after the other leave the code its end, and the user theirs. */
    @Test
    fun aFloodOfMessagesKeepsNobodyListening() = run {
        home.isFlooded = true
        val tv = television()
        val code = tv.shows()
        val listening = launch { code.listen() }
        delay(300)
        assertTrue(listening.isActive)
        listening.cancelAndJoin()
        time += 5.minutes - 1.seconds
        assertEquals(ShownReading.Expired, code.listen())
    }

    /** A message would use the code up under the fingers of whoever types. */
    @Test
    fun nothingIsHeardWhileTheAddressIsTyped() = onPhone { phone ->
        val code = television().shows()
        val typing = launch { code.keep() }
        val read = phone.read(code)
        val meeting = async { read.meet() }
        home.sent.receive()
        delay(500)
        assertFalse(code.isAnswered.value)
        read.showAddress()
        read.address.first { it != null }
        typing.cancelAndJoin()
        assertIs<ShownReading.Met>(code.meetAt(ORIGIN))
        assertIs<InvitationReading.Met>(meeting.await())
    }

    /** It came as the phone gave up: the television would be left with a code that is used up. */
    @Test
    fun aDeviceThatCameAtTheLastMomentIsNotLeft() = onPhone { phone ->
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun commitment(mailbox: String): ByteArray = awaitCancellation()
            }
        }
        val tv = television()
        val code = tv.shows()
        val listening = async { code.listen() }
        val read = phone.read(code)
        val meeting = async { read.meet() }
        code.isAnswered.first { it }
        pairing.waitSlot(mailboxes.single(), PairingSlot.Commitment)
        read.showAddress()
        val here = assertIs<InvitationReading.Met>(meeting.await()).device
        assertNull(read.address.value)
        assertEquals(1, mailboxes.size)
        assertAdded(phone, tv, here, assertIs<ShownReading.Met>(listening.await()).device)
    }

    /** What anybody saw of a former code tells nothing of the next one. */
    @Test
    fun eachCodeHasKeysAndAnIdentityOfItsOwn() = run {
        val tv = television()
        val codes = List(3) { tv.shows().use { it.qrCode } }.map(ShownLink::parse)
        assertEquals(3, codes.map { it.guestKey.toHexString() }.toSet().size)
        assertEquals(3, codes.map { it.secret.toHexString() }.toSet().size)
        val joining = JoinByPairing(tv.database, tv.household, clock, Dispatchers.IO)
        val presented = List(3) { joining.present(DeviceDescription("Bedroom", "android-tv"), isAnew = true)!! }
        assertEquals(3, presented.map { it.id }.toSet().size)
        assertEquals(3, presented.map { it.device.keys.bytes.toHexString() }.toSet().size)
        assertFalse(tv.household.deviceId in presented.map { it.id }, "nor that of this device, that somebody may have seen")
    }

    @Test
    fun aCodeIsGoodForFiveMinutesOrForTenOnceTheAddressIsTyped() = run {
        val tv = television()
        val code = tv.shows()
        val link = ShownLink.parse(code.qrCode)
        assertContentEquals(TELEVISION, link.at?.address)
        time += 5.minutes
        assertEquals(ShownReading.Expired, code.listen())
        assertEquals(ShownReading.Used, code.listen(), "it is over for good")
        assertEquals(1, home.closed)

        val typed = tv.shows()
        time += 6.minutes
        val typing = launch { typed.keep() }
        delay(300)
        assertTrue(typing.isActive)
        typing.cancelAndJoin()
        time += 4.minutes
        typed.keep()
        assertEquals(ShownReading.Used, typed.meetAt(ORIGIN))
    }

    /** Nothing was left there: the user types another one, or the same again. */
    @Test
    fun anAddressThatLeadsNowhereLeavesTheCodeGood() = onPhone { phone ->
        home.isUsable = false
        val tv = television()
        val code = tv.shows()
        assertEquals(ShownReading.UnusableOrigin, code.meetAt("http://192.168.1.20"))
        storageAt = { throw IOException("cut") }
        assertFailsWith<IOException> { code.meetAt(ORIGIN) }
        storageAt = { newcomers }
        val waiting = launch { code.meetAt(ORIGIN) }
        delay(300)
        assertFalse(code.isAnswered.value, "the phone opened nothing yet")
        waiting.cancelAndJoin()
        val meeting = async { phone.read(code).meet() }
        val there = assertIs<ShownReading.Met>(code.meetAt(ORIGIN)).device
        assertAdded(phone, tv, assertIs<InvitationReading.Met>(meeting.await()).device, there)
    }

    /** One letter less, and another storage answers: the user is told before the code is over, and types it again. */
    @Test
    fun aStorageWhereNobodyWaitsIsSaidSoonAndLeavesTheCodeGood() = onPhone { phone ->
        home.isUsable = false
        val tv = television()
        // The storage answers within it on a busy machine too, once it is the right one.
        val code = tv.shows(searching = 3.seconds)
        assertEquals(ShownReading.NobodyThere, code.meetAt(ORIGIN))
        storageAt = {
            object : GuestStorage by newcomers {
                override suspend fun look(mailbox: String): FirstSlot = awaitCancellation()
            }
        }
        assertFails("it says nothing at all") { code.meetAt(ORIGIN) }
        storageAt = { newcomers }
        assertFalse(code.isAnswered.value)
        val read = phone.read(code)
        val meeting = async { read.meet() }
        read.address.first { it != null }
        val there = assertIs<ShownReading.Met>(code.meetAt(ORIGIN)).device
        assertAdded(phone, tv, assertIs<InvitationReading.Met>(meeting.await()).device, there)
    }

    @Test
    fun aCodeThatSomebodyElseAnsweredByTheAddressIsOver() = onPhone { phone ->
        home.isUsable = false
        val code = television().shows()
        val read = phone.read(code)
        val meeting = launch { read.meet() }
        read.address.first { it != null }
        newcomers.commit(mailboxes.single(), ByteArray(33) { 1 }, ByteArray(32))
        assertEquals(ShownReading.SomebodyElse, code.meetAt(ORIGIN))
        assertFalse(code.isAnswered.value)
        assertEquals(ShownReading.Used, code.meetAt(ORIGIN))
        meeting.cancelAndJoin()
    }

    /** Whoever opened it: another code settles it, and nobody is accused. */
    @Test
    fun aCodeWhoseMailboxIsThereAlreadyAsksForAnotherOne() = onPhone { phone ->
        home.isUsable = false
        val code = television().shows()
        val read = phone.read(code)
        val meeting = launch { read.meet() }
        read.address.first { it != null }
        meeting.cancelAndJoin()
        val mailbox = mailboxes.single()
        phone.raw.open(phone.made.vault, mailbox)
        assertEquals(InvitationReading.CodeUsed, phone.read(code).meet())
        assertNull(pairing.read(mailbox, PairingSlot.Commitment), "it is not closed: another device may be there")
    }

    /** The phone goes away as the television waits: that one says so, and shows another code. */
    @Test
    fun aCodeThatLedToNothingIsUsedUp() = onPhone { phone ->
        changing = { storage ->
            object : HostStorage by storage {
                override suspend fun respond(mailbox: String, response: ByteArray) = awaitCancellation()
            }
        }
        val tv = television()
        val code = tv.shows()
        val listening = async { code.listen() }
        val meeting = launch { phone.read(code).meet() }
        code.isAnswered.first { it }
        pairing.waitSlot(mailboxes.single(), PairingSlot.Commitment)
        meeting.cancelAndJoin()
        assertEquals(ShownReading.Used, listening.await())
        assertEquals(VaultState.NONE, tv.household.state())
        assertNotEquals(code.qrCode, tv.shows().qrCode)
    }

    @Test
    fun aQrCodeThatIsNotThatOfANewDeviceSaysWhichOneItIs() = onPhone { phone ->
        suspend fun wrong(text: String) = assertIs<QrReading.Wrong>(phone.devices.answer(text)).why
        assertEquals(WrongQr.FOREIGN, wrong("https://example.org/menu"))
        assertEquals(WrongQr.FOREIGN, wrong("QORVEL:"))
        assertEquals(WrongQr.OTHER_SIDE, wrong(phone.devices.invite(isTyped = false).qrCode!!))
        val tv = television()
        home.address = byteArrayOf(192.toByte(), 168.toByte(), 1, 255.toByte())
        assertEquals(WrongQr.FOREIGN, wrong(tv.shows().qrCode), "it would have this device speak to everybody")
        assertTrue(home.sent.isEmpty)
    }

    /** A device of the vault read the code, and the television has its answer. */
    private suspend fun CoroutineScope.met(phone: Phone, tv: JournalBench): Pair<InvitedDevice, MetDevice> {
        val code = tv.shows()
        val listening = async { code.listen() }
        val here = assertIs<InvitationReading.Met>(phone.read(code).meet()).device
        return here to assertIs<ShownReading.Met>(listening.await()).device
    }

    /** They were shown to a device that the user said no to: nobody is to come back with them. */
    @Test
    fun theKeysOfADeviceThatTheUserRefusedAreKeptNoLonger() = onPhone { phone ->
        val tv = television()
        val (_, there) = met(phone, tv)
        assertNotNull(tv.keysAside(), "it may join with them still")
        there.refuse()
        assertNull(tv.keysAside())
        assertEquals(VaultState.NONE, tv.household.state())
    }

    @Test
    fun theKeysOfAnAttemptThatIsOverAreKeptNoLonger() = onPhone { phone ->
        val tv = television()
        val (here, there) = met(phone, tv)
        here.refuse()
        assertFailsWith<PairingOverException> { there.join() }
        assertNull(tv.keysAside(), "the mailbox is gone, and they lead nowhere")

        val usual = storageAt
        storageAt = { origin ->
            object : GuestStorage by usual(origin) {
                override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = null
            }
        }
        val (next, met) = met(phone, tv)
        val joining = async { met.join() }
        assertEquals(LetInOutcome.ADMITTED, next.letIn())
        assertEquals(JoinOutcome.NotTheVault, joining.await())
        assertNull(tv.keysAside(), "what the storage has is not the vault")
    }

    /** A yes can be said again after it, with the same keys. */
    @Test
    fun aFailureOfTheNetworkLeavesTheKeys() = onPhone { phone ->
        val usual = storageAt
        var isCut = true
        storageAt = { origin ->
            val real = usual(origin)
            object : GuestStorage by real {
                override suspend fun enrol(mailbox: String, enrolmentToken: ByteArray): String = if (isCut) throw IOException("cut") else real.enrol(mailbox, enrolmentToken)
            }
        }
        val tv = television()
        val (here, there) = met(phone, tv)
        assertFailsWith<IOException> { there.join() }
        assertNotNull(tv.keysAside())
        isCut = false
        val joining = async { there.join() }
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertIs<JoinOutcome.Done>(joining.await())
        there.refuse()
        assertEquals(VaultState.OPEN, tv.household.state(), "those in force stay")
        assertNotNull(tv.household.open()).close()
    }

    /** The vault is written down, and the storage of the device is full right after it: these keys alone open it. */
    @Test
    fun theKeysOfAVaultThatIsWrittenDownStayWhateverFailedAfterIt() = onPhone { phone ->
        val tv = television()
        val (here, there) = met(phone, tv)
        tv.driver.execute(null, "CREATE TABLE written (at INTEGER)", 0)
        tv.driver.execute(
            null,
            "CREATE TRIGGER full BEFORE INSERT ON source_secret WHEN EXISTS (SELECT 1 FROM vault) BEGIN SELECT RAISE(ABORT, 'full') FROM written; INSERT INTO written VALUES (1); END",
            0,
        )
        val joining = async { runCatching { there.join() } }
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertTrue(joining.await().isFailure)
        assertNotNull(tv.keysAside(), "not in their place yet")

        there.refuse()
        assertNotNull(tv.keysAside(), "still full")
        tv.driver.execute(null, "DROP TRIGGER full", 0)
        there.refuse()
        assertNull(tv.keysAside(), "in their place")
        assertNotNull(tv.household.open()).close()
    }

    /** The second attempt of a device has keys of its own. */
    @Test
    fun theKeysOfAShortCodeThatLedNowhereAreKeptNoLonger() = run {
        val tablet = television()
        val joining = JoinByShortCode(tablet.database, tablet.household, clock, Dispatchers.IO)
        repeat(2) { assertEquals(CodeReading.Over, joining.meet(newcomers, ORIGIN, "K7MP2 QX4Z9", DeviceDescription("Bedroom", "android")), "nobody shows it") }
        assertNull(tablet.keysAside())
    }

    /** The other way round: the device without a vault has the camera, and only the one of the vault asks its user. */
    @Test
    fun aDeviceThatReadsTheCodeOfAVaultIsAddedByAYesOnTheOtherOne() = onPhone { phone ->
        val tablet = television()
        val joining = JoinByShortCode(tablet.database, tablet.household, clock, Dispatchers.IO)
        val description = DeviceDescription("Bedroom", "android")
        assertEquals(CodeReading.WrongQrCode(WrongQr.FOREIGN), joining.scan("https://example.org", storageAt, description))
        assertEquals(CodeReading.WrongQrCode(WrongQr.OTHER_SIDE), joining.scan(tablet.shows().qrCode, storageAt, description))
        assertEquals(OriginReading.WrongQrCode(WrongQr.FOREIGN), joining.originOf("https://example.org"))
        assertEquals(OriginReading.WrongQrCode(WrongQr.OTHER_SIDE), joining.originOf(tablet.shows().qrCode))
        val invitation = phone.devices.invite(isTyped = false)
        assertEquals(OriginReading.At(ORIGIN), joining.originOf(invitation.qrCode!!), "for the user to see before anything is asked there")
        assertNull(pairing.read(mailboxes.single(), PairingSlot.Commitment))
        val scanning = async { joining.scan(invitation.qrCode!!, storageAt, description) }
        val here = assertIs<InvitationReading.Met>(invitation.meet()).device
        val there = assertIs<CodeReading.Met>(scanning.await()).device
        assertEquals(here.code, there.code)
        assertFalse(there.asksUser)
        assertEquals(ORIGIN, there.storageOrigin)
        val yes = async { there.join() }
        assertEquals(LetInOutcome.ADMITTED, here.letIn())
        assertIs<JoinOutcome.Done>(yes.await())
        assertEquals(setOf(NAME, "Bedroom"), phone.names())
    }

    @Test
    fun aDeviceThatHasAVaultShowsNoCode() = onPhone { phone ->
        Libsodium.load()
        val showing = JoinByShownCode(phone.app.database, phone.app.household, clock, Dispatchers.IO, home, storageAt)
        assertEquals(CodeToShow.Refused(RestoreOutcome.HAS_VAULT), showing.show(DeviceDescription("Phone", "android")))
    }

    private companion object {
        /** That [JournalBench.makeVault] gives to whoever makes the vault. */
        const val NAME = "Living room"
        const val SCREEN = "screen"
        const val ORIGIN = "https://vault.example.org"
        val TELEVISION = byteArrayOf(192.toByte(), 168.toByte(), 1, 30)
        val TELEPHONE = byteArrayOf(192.toByte(), 168.toByte(), 1, 20)
    }
}
