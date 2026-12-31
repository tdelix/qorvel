package io.github.zimbrel.qorvel.core.vault

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.crypto.CryptoVectors
import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.GuestAgreement
import io.github.zimbrel.qorvel.core.crypto.HostAgreement
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.JoinedVault
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.PairingDevice
import io.github.zimbrel.qorvel.core.crypto.PairingGuest
import io.github.zimbrel.qorvel.core.crypto.PairingHost
import io.github.zimbrel.qorvel.core.crypto.PairingKeys
import io.github.zimbrel.qorvel.core.crypto.ShortCode
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.AdmitOutcome
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.JournalStorage
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.PendingRemovals
import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.sync.SyncEngine
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.TakenOutHere
import io.github.zimbrel.qorvel.core.sync.rig.RIG_CREATION_CODE
import io.github.zimbrel.qorvel.core.sync.rig.deviceDriver
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.server.RunningServer
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.syncclient.Enrolment
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpPairedStorage
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.github.zimbrel.qorvel.syncclient.PairingClient
import io.github.zimbrel.qorvel.syncclient.PairingEnded
import io.github.zimbrel.qorvel.syncclient.PairingSlot
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.IOException
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A device of a vault lets another one in, both against the real server. Fictive values only. */
class JoinByPairingTest {
    private val data = Files.createTempDirectory("qorvel-pair-")
    private val server: RunningServer = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = RIG_CREATION_CODE), host = "127.0.0.1")
    private val base = "http://127.0.0.1:${runBlocking { server.port() }}"
    private val client = HttpClient(OkHttp)
    private val clock = SettableClock(Clock.System.now())
    private val ticking = thread(isDaemon = true) {
        try {
            while (true) {
                clock.instant = Clock.System.now()
                Thread.sleep(50)
            }
        } catch (_: InterruptedException) {
            // The test is over.
        }
    }
    private val drivers = mutableListOf<SqlDriver>()
    private val newcomers = HttpPairedStorage(client, base, pairing = PairingClient(client, base, pollMillis = 100))

    @AfterTest
    fun stop() {
        ticking.interrupt()
        client.close()
        server.stop()
        drivers.forEach { it.close() }
        data.toFile().deleteRecursively()
    }

    private fun run(body: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(120_000) { body() } }

    private suspend fun device(id: String, name: String) = JournalBench.launch(deviceDriver(data).also { drivers += it }, clock, Dispatchers.IO, id, name)

    /** A device that has its place in [vault], with what it asks the storage by. */
    private inner class Member(val app: JournalBench, val vault: String, token: String) {
        val storage = HttpJournalStorage(client, base, vault, token)
        val pairing = PairingClient(client, base, token, pollMillis = 100)
    }

    private suspend fun television(): Member {
        val app = device(DEVICE, "Living room")
        val made = app.makeVaultOn(client, base)
        return Member(app, made.vault, made.deviceToken)
    }

    /** Two devices that have shown each other who they are, in the open [mailbox]. Nobody said yes. */
    private class Met(val mailbox: Identifier, val host: HostAgreement, val guest: GuestAgreement, val presented: PresentedDevice)

    private fun joining(app: JournalBench) = JoinByPairing(app.database, app.household, clock, Dispatchers.IO)

    private suspend fun meet(host: Member, app: JournalBench, isTyped: Boolean = false, name: String = "Phone", isInPlace: Boolean = false): Met {
        val presented = joining(app).present(DeviceDescription(name, "android"), isInPlace)!!
        val origin = StorageOrigin(base)
        val code = ShortCode.draw()
        val showing = host.app.household.open()!!.use { vault ->
            val (id, devices) = vault.keyring.vault to vault.keyring.body.devices
            if (isTyped) PairingHost.showingShortCode(code, id, origin, devices, vault.author) else PairingHost.showingCode(id, origin, devices, vault.author)
        }
        val reading = if (isTyped) PairingGuest.typing(code, origin, presented.device) else PairingGuest.scan(showing.link!!, presented.device)
        val guest = PairingClient(client, base, pollMillis = 100)
        val box = "${showing.mailbox}"
        host.pairing.open(host.vault, box)
        guest.fill(box, PairingSlot.Commitment, reading.commitment)
        host.pairing.fill(box, PairingSlot.Response, showing.answer(host.pairing.waitSlot(box, PairingSlot.Commitment)))
        guest.fill(box, PairingSlot.Reveal, reading.reveal(guest.waitSlot(box, PairingSlot.Response)))
        val met = Met(showing.mailbox, showing.agree(host.pairing.waitSlot(box, PairingSlot.Reveal)), reading.agree(), presented)
        assertEquals(met.host.code, met.guest.code)
        return met
    }

    /** The user says yes on [host]. */
    private suspend fun Met.accept(host: Member, storage: JournalStorage = host.storage, approve: suspend (String, ByteArray) -> Unit = { device, hash -> host.approve(this, device, hash) }) =
        host.app.engine(storage).admit(host.host(this), approve = approve)

    private fun Member.host(met: Met) = met.host.accept().also { check(it.device.addedBy == app.household.nameOf(app.device)) }

    private suspend fun Member.approve(met: Met, device: String, hash: ByteArray) = pairing.approve(vault, "${met.mailbox}", device, hash)

    private suspend fun Met.join(app: JournalBench, storage: PairedStorage = newcomers) = joining(app).join(presented, guest.join(userSaidYes = true), mailbox, StorageOrigin(base), storage)

    private suspend fun Met.joined(host: Member, app: JournalBench): Member = Member(app, host.vault, (join(app) as JoinOutcome.Done).deviceToken)

    private suspend fun pair(host: Member, app: JournalBench, name: String = "Phone", isTyped: Boolean = false): Member {
        val met = meet(host, app, isTyped, name)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(host))
        return met.joined(host, app)
    }

    private suspend fun JournalBench.name(channel: String, name: String) = overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()

    private suspend fun JournalBench.nameOf(channel: String) = (overlay.read("channel_meta/S/$channel")["name"]?.value as? OverlayValue.Text)?.value

    private suspend fun JournalBench.keyring() = household.open()!!.use { it.keyring.version to it.keyring.body.devices.associate { device -> device.name to device.isActive } }

    /** The app of [member] is open until it has sent and read all. */
    private suspend fun CoroutineScope.settle(member: Member, revoked: Set<String> = emptySet(), engine: SyncEngine = member.app.engine(member.storage)) {
        if (revoked.isNotEmpty()) engine.revoke(revoked)
        val job = launch { engine.run() }
        var calm = 0
        while (calm < 3) {
            calm = if (engine.state.value == SyncState.UP_TO_DATE && member.app.waiting().isEmpty()) calm + 1 else 0
            delay(300)
        }
        job.cancelAndJoin()
    }

    /** Another device, or whoever has the remote meanwhile, gave an adult a PIN after both said who they are. */
    @Test
    fun aPinThatCameSinceTheDevicesMetIsNeededAsTheVaultIsWritten() = run {
        val tv = television()
        val phone = device(PHONE, "Phone")
        phone.profiles.ensureDefault()
        val met = meet(tv, phone)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        assertEquals(ProfileChange.DONE, phone.profiles.setPin(phone.profiles.current().id, phone.pins.secretOf(Pin.of("1379")!!)))
        assertEquals(JoinOutcome.Refused(RestoreOutcome.PIN_NEEDED), met.join(phone))
        assertEquals(VaultState.NONE, phone.household.state())
    }

    /** The television is of a former version, which refuses the address of a guide, then of the one of the phone. */
    @Test
    fun whatAFormerVersionRefusedIsThereAfterTheUpdateAndNothingIsPublishedBefore() = run {
        val tv = television()
        val phone = pair(tv, device(PHONE, "Phone"))
        settle(tv)
        val address = "https://example.invalid/" + "fictive-".repeat(8) + "guide.xml"
        val source = phone.app.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        phone.app.sql("UPDATE source SET last_refreshed_at = 1")
        phone.app.guides.link(source, phone.app.guides.add(address), GuideOrigin.MANUAL)
        phone.app.name("one", "One")
        settle(phone)

        suspend fun snapshot() = tv.storage.readSince(null, 1).snapshot
        repeat(2) {
            val former = tv.app.engine(tv.storage, receiver = tv.app.formerReceiver(longest = 40))
            // Much was written: a snapshot is due.
            tv.app.sql("UPDATE snapshot_read SET entry_count = 2001")
            settle(tv, engine = former)
            assertEquals(emptyList(), tv.app.guides.all())
            assertEquals("One", tv.app.nameOf("one"), "what comes with it is read")
            assertNull(snapshot())
            tv.app.name("two", "Two $it")
        }

        settle(tv, engine = tv.app.engine(tv.storage, appVersion = "2"))
        assertEquals(listOf(address), tv.app.guides.all().map { it.url })
        assertNotNull(snapshot())
        settle(phone)
        // Whoever starts from that snapshot has it all.
        val kitchen = pair(tv, device(KITCHEN, "Kitchen"), "Kitchen")
        settle(kitchen)
        listOf(tv, phone, kitchen).forEach { member ->
            assertEquals(listOf(address), member.app.guides.all().map { it.url })
            assertEquals(listOf("One", "Two 1"), listOf(member.app.nameOf("one"), member.app.nameOf("two")))
            assertEquals(listOf("Panel"), member.app.registry.all().map { it.name })
        }
    }

    private suspend fun CoroutineScope.assertReadsEveryEpoch(isTyped: Boolean) {
        val tv = television()
        val kitchen = pair(tv, device(KITCHEN, "Kitchen"), "Kitchen")
        tv.app.name("one", "One")
        settle(tv)
        settle(tv, revoked = setOf(kitchen.app.household.deviceName))
        tv.app.name("two", "Two")
        settle(tv)
        val epochs = tv.storage.readSince(null, 100).entries.map(::signedEpoch).toSet()
        assertEquals(setOf(1L, 2L), epochs)

        val phone = pair(tv, device(PHONE, "Phone"), isTyped = isTyped)
        phone.app.household.open()!!.use { vault -> epochs.forEach { epoch -> assertTrue(vault.keyring.vaultKeyOf(epoch)!!.use { true }) } }
        settle(phone)
        assertEquals(listOf("One", "Two"), listOf(phone.app.nameOf("one"), phone.app.nameOf("two")))
        phone.app.name("three", "Three")
        settle(phone)
        settle(tv)
        assertEquals("Three", tv.app.nameOf("three"))
        assertEquals(mapOf("Living room" to true, "Kitchen" to false, "Phone" to true), tv.app.keyring().second)
    }

    @Test
    fun aDeviceThatReadTheQrCodeReadsWhatEveryKeyOfTheVaultSealed() = run { assertReadsEveryEpoch(isTyped = false) }

    @Test
    fun aDeviceThatTypedTheCodeDoesToo() = run { assertReadsEveryEpoch(isTyped = true) }

    /**
     * The television lets a tablet in that had just taken the phone out with the 24 words, before it had read the snapshot of the phone: the
     * television had not read it either, and the storage has nothing else, for the entries that a snapshot stands for are deleted 30 days later.
     */
    private suspend fun CoroutineScope.assertThePairedTabletReadsTheSnapshotOfThePhone(isCut: Boolean) {
        val app = device(DEVICE, "Living room")
        val made = app.makeVaultOn(client, base)
        val tv = Member(app, made.vault, made.deviceToken)
        val phone = pair(tv, device(PHONE, "Phone"))
        settle(phone)
        phone.app.sql("UPDATE snapshot_read SET entry_count = 100000")
        phone.app.name("one", "One")
        settle(phone)
        assertNotNull(phone.storage.readSince(null, 1).snapshot)
        DriverManager.getConnection("jdbc:sqlite:${data.resolve("qorvel.db")}").use { database ->
            assertTrue(database.createStatement().use { it.executeUpdate("DELETE FROM entry") } > 0)
        }

        val tablet = device(KITCHEN, "Kitchen")
        val real = HttpRecoveryStorage(client, base)
        val cut = object : RecoveryStorage by real {
            private var isTaken = false
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = if (isTaken) throw IOException("cut") else real.keyring(vault, deviceToken, version)
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean {
                assertTrue(real.swapKeyring(vault, expected, inForce, next, recoveryToken))
                isTaken = true
                throw IOException("cut")
            }
        }
        val reading = JoinByWords(tablet.database, tablet.household, clock, Dispatchers.IO).read(if (isCut) cut else real, base, made.words)
        val joined = runCatching {
            (reading as JoinReading.Found).vault.use { it.join(DeviceDescription("Kitchen", "fire-tv"), setOf(phone.app.household.deviceName)) as JoinOutcome.Done }
        }
        assertEquals(isCut, joined.isFailure)
        joined.onSuccess { tablet.household.noteTokenRefused(it.deviceToken, isRefused = true) }
        val met = meet(tv, tablet, name = "Kitchen", isInPlace = !isCut)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        settle(met.joined(tv, tablet))
        assertEquals("One", tablet.nameOf("one"))
    }

    @Test
    fun aTabletPairedAfterAJoiningThatWasCutReadsWhatItTookOver() = run { assertThePairedTabletReadsTheSnapshotOfThePhone(isCut = true) }

    @Test
    fun aTabletPairedAgainBeforeItReadAnythingDoesToo() = run { assertThePairedTabletReadsTheSnapshotOfThePhone(isCut = false) }

    @Test
    fun withoutAYesNothingIsAddedAndTheMailboxGivesNothing() = run {
        val tv = television()
        val phone = device(PHONE, "Phone")
        val met = meet(tv, phone)
        val guest = PairingClient(client, base, pollMillis = 100)
        val token = met.guest.join().enrolmentToken.read { it.copyOf() }
        assertEquals(Enrolment.NotYet, guest.enrol("${met.mailbox}", token))
        assertEquals(1L, tv.app.keyring().first)
        assertEquals(1L, tv.storage.keyring().version)
        tv.pairing.close(tv.vault, "${met.mailbox}")
        assertFailsWith<PairingEnded> { met.join(phone) }
        assertEquals(VaultState.NONE, phone.household.state())
    }

    /** The 24 words let it in. */
    @Test
    fun aVaultOf128DevicesTakesNoneByPairing() = run {
        val tv = television()
        val met = meet(tv, device(PHONE, "Phone"))
        val next = tv.app.household.open()!!.use { vault ->
            val others = List(127) { KeyringDevice(Identifier(randomBytes(16)), "Other", "android", randomBytes(KEY_BYTES), randomBytes(KEY_BYTES), vault.author) }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), vault.keyring.body.devices + others)
        }
        assertTrue(tv.storage.replaceKeyring(1, next) && tv.app.household.follow(next))
        assertEquals(AdmitOutcome.FULL, met.accept(tv))
        assertEquals(2L, tv.storage.keyring().version)
    }

    /** The answer of the storage to the keyring is lost, then the one to the approval, while the new device already has its token. */
    @Test
    fun whatIsAskedAgainAfterALostAnswerIsDoneOnce() = run {
        val tv = television()
        val phone = device(PHONE, "Phone")
        val met = meet(tv, phone)
        val cut = object : JournalStorage by tv.storage {
            override suspend fun replaceKeyring(expected: Long, next: ByteArray): Boolean {
                check(tv.storage.replaceKeyring(expected, next))
                throw IOException("cut")
            }
        }
        var approvals = 0
        assertFailsWith<IOException> { met.accept(tv, cut) { _, _ -> approvals++ } }
        assertEquals(0, approvals, "the storage gives no token before the keyring is there")
        var token = ""
        assertFailsWith<IOException> {
            met.accept(tv) { device, hash ->
                tv.approve(met, device, hash)
                token = (met.join(phone) as JoinOutcome.Done).deviceToken
                throw IOException("cut")
            }
        }
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        assertEquals(2L, tv.storage.keyring().version)
        assertEquals(2L, HttpJournalStorage(client, base, tv.vault, token).keyring().version)
    }

    /** Another device let one in before this one read the keyring. */
    @Test
    fun aKeyringThatAnotherDeviceSignedSinceIsReachedFromThatOfTheHost() = run {
        val tv = television()
        val kitchen = pair(tv, device(KITCHEN, "Kitchen"), "Kitchen")
        val phone = device(PHONE, "Phone")
        val met = meet(tv, phone)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        pair(kitchen, device(OFFICE, "Office"), "Office")
        assertEquals(4L, tv.storage.keyring().version)
        met.joined(tv, phone)
        assertEquals(4L to setOf("Living room", "Kitchen", "Phone", "Office"), phone.keyring().let { it.first to it.second.keys })
    }

    /** The keyring that the host knew is not the one in force any more. */
    @Test
    fun aDeviceIsLetInOnTopOfWhatTheOthersChanged() = run {
        val tv = television()
        val kitchen = pair(tv, device(KITCHEN, "Kitchen"), "Kitchen")
        val met = meet(kitchen, device(PHONE, "Phone"))
        pair(tv, device(OFFICE, "Office"), "Office")
        assertEquals(AdmitOutcome.ADMITTED, met.accept(kitchen))
        assertEquals(setOf("Living room", "Kitchen", "Office", "Phone"), kitchen.app.keyring().second.keys)
        settle(tv)
        assertEquals(4L to kitchen.app.keyring().second, tv.app.keyring())
    }

    @Test
    fun aKeyringThatTheHostDidNotSignIsNotTaken() = run {
        val tv = television()
        val kitchen = pair(tv, device(KITCHEN, "Kitchen"), "Kitchen")
        val phone = device(PHONE, "Phone")
        val met = meet(tv, phone)
        // Let in by a device that shows itself as another one: the user compared the code of the television.
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        val shown = met.guest.join()
        val other = kitchen.app.household.open()!!.use { vault ->
            vault.keyring.body.devices.single { it.identifier == vault.author }.let { PairingKeys(it.identifier, it.sealingKey, it.signingKey) }
        }
        val asOther = JoinedVault(shown.vault, other, shown.enrolmentToken)
        assertEquals(JoinOutcome.NotTheVault, joining(phone).join(met.presented, asOther, met.mailbox, StorageOrigin(base), newcomers))
        assertEquals(VaultState.NONE, phone.household.state())

        // The storage gives an earlier one, where this device has no place, in the place of the last.
        val earlier = object : PairedStorage by newcomers {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = newcomers.keyring(vault, deviceToken, 2)
        }
        assertEquals(JoinOutcome.NotTheVault, met.join(phone, earlier))
        val none = object : PairedStorage by newcomers {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = null
        }
        assertEquals(JoinOutcome.NotTheVault, met.join(phone, none))
        assertEquals(VaultState.NONE, phone.household.state())
        assertTrue(met.join(phone) is JoinOutcome.Done, "the token was asked once, and is good still")
    }

    @Test
    fun aPairingThatWasCutIsStartedAgainWithOtherKeys() = run {
        val tv = television()
        val phone = device(PHONE, "Phone")
        val cut = meet(tv, phone)
        assertEquals(AdmitOutcome.ADMITTED, cut.accept(tv))
        tv.pairing.close(tv.vault, "${cut.mailbox}")

        val met = meet(tv, phone)
        assertNotEquals(cut.presented.id, met.presented.id)
        assertFalse(met.presented.device.keys.let { keys -> cut.presented.device.keys.overlaps(keys.identifier, keys.sealingKey, keys.signingKey) })
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        val joined = met.joined(tv, phone)
        assertEquals(met.presented.id, phone.device, "it signs and dates under the name that the vault knows")
        settle(joined)
        val places = phone.household.members().associate { it.id to it.isActive }
        assertEquals(mapOf(false to 1, true to 2), places.values.groupingBy { it }.eachCount(), "nobody is behind the first try")
        assertEquals(false, places["${cut.presented.device.keys.identifier}"])
        assertNull(joining(phone).present(DeviceDescription("Phone", "android")), "it has a vault")
    }

    /** The app ends as soon as the vault is written: nobody was given the outcome. The storage gives its token once. */
    @Test
    fun theTokenIsThereWheneverTheVaultIs() = run {
        val tv = television()
        val phone = device(PHONE, "Phone")
        val met = meet(tv, phone)
        met.accept(tv)
        met.join(phone)

        val next = nextLaunchOf(phone)
        assertEquals(VaultState.OPEN, next.household.state())
        val storage = assertNotNull(next.household.storage())
        assertEquals(base, storage.origin)
        assertEquals(2L, HttpJournalStorage(client, storage.origin, tv.vault, storage.deviceToken).keyring().version)
        assertTrue(storage.deviceToken in next.secrets.knownValues(), "kept out of the logs")
        assertFalse(next.everything().values.flatten().any { storage.deviceToken in it || storage.deviceToken.encodeToByteArray().toHexString().uppercase() in it })
    }

    private suspend fun nextLaunchOf(app: JournalBench) = JournalBench.launch(app.driver, clock, Dispatchers.IO, app.device, "Phone")

    /** A device that has a vault and no token of its storage, whatever took it away. */
    @Test
    fun aDeviceCutOffFromItsVaultStartsAgainWithAllItHolds() = run {
        val tv = television()
        val first = pair(tv, device(PHONE, "Phone"))
        settle(first)
        first.app.name("one", "One")
        first.app.secrets.remove(DevicePairStore.STORAGE_TOKEN)
        val phone = nextLaunchOf(first.app)
        assertEquals(true to null, phone.household.isCutOff() to phone.household.storage())
        assertNull(joining(phone).present(DeviceDescription("Phone", "android")), "nobody asked to give the vault up")

        // A first attempt that leads nowhere takes nothing away.
        assertNotNull(joining(phone).present(DeviceDescription("Phone", "android"), isInPlace = true))
        assertEquals(VaultState.OPEN, phone.household.state())
        phone.name("two", "Two")
        val met = meet(tv, phone, isInPlace = true)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        val again = met.joined(tv, phone)
        assertFalse(phone.household.isCutOff())
        settle(again)
        settle(tv)
        assertEquals(listOf("One", "Two"), listOf(tv.app.nameOf("one"), tv.app.nameOf("two")))
        val places = phone.household.members().associate { it.id to it.isActive }
        assertEquals(3 to false, places.size to places[PHONE.replace("-", "")], "its former place is given up")
        assertNull(joining(phone).present(DeviceDescription("Phone", "android"), isInPlace = true), "it exchanges with the others")
    }

    /** The storage refuses it for good, and it has its place still: it comes back as another device, and the one it was leaves. */
    @Test
    fun aDeviceThatTheStorageWasToldToRefuseIsAddedAgain() = run {
        val tv = television()
        val first = pair(tv, device(PHONE, "Phone"))
        settle(first)
        val phone = first.app
        val before = phone.household.deviceName
        tv.storage.dropDevice(before)
        assertTrue(assertFailsWith<StorageException> { first.storage.keyring() }.isTokenRefused)
        phone.household.noteTokenRefused(phone.household.storage()!!.deviceToken, isRefused = true)
        phone.name("one", "One")

        val met = meet(tv, phone, isInPlace = true)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        val again = met.joined(tv, phone)
        settle(again)
        settle(tv)
        assertEquals("One", tv.app.nameOf("one"))
        assertEquals(mapOf(before to false, phone.household.deviceName to true), tv.app.household.members().filterNot { it.isThisOne }.associate { it.id to it.isActive })
    }

    /** The user is not asked about the devices there: what was asked for before holds. */
    @Test
    fun oneThatWasToLeaveLeavesOnceThisDeviceIsAddedAgain() = run {
        val tv = television()
        val phone = pair(tv, device(PHONE, "Phone")).app
        val (tablet, kitchen) = listOf("00000000-0000-4000-8000-0000000000e5" to "Tablet", "00000000-0000-4000-8000-0000000000f6" to "Kitchen").map { (id, name) -> pair(tv, device(id, name), name).app }
        settle(tv)
        PendingRemovals(phone.database, clock, Dispatchers.IO).add(setOf(tablet.household.nameOf(tablet.device)))
        JoinTries(phone.database, clock, Dispatchers.IO).note(PlacesChosen("${tv.vault}", setOf(tablet.household.deviceName, kitchen.household.deviceName), setOf(kitchen.household.deviceName, tablet.household.deviceName)))
        phone.household.noteTokenRefused(phone.household.storage()!!.deviceToken, isRefused = true)

        val met = meet(tv, phone, isInPlace = true)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        settle(met.joined(tv, phone))
        settle(tv)
        val places = tv.app.household.members().associate { it.id to it.isActive }
        assertEquals(listOf(false, false, true), listOf(tablet, kitchen, phone).map { places[it.household.deviceName] })
    }

    /** On [phone], the user had asked that [tv] and [kitchen] leave; then [tv] lets it in again. */
    private suspend fun CoroutineScope.addedAgainByTheOneAskedToLeave(tv: Member, phone: JournalBench, kitchen: JournalBench): Member {
        val host = tv.app.household.deviceName
        TakenOutHere(phone.database, clock).note("${tv.vault}", setOf(host))
        PendingRemovals(phone.database, clock, Dispatchers.IO).add(setOf(host, kitchen.household.deviceName).mapTo(HashSet()) { Identifier.parse(it)!! })
        phone.household.noteTokenRefused(phone.household.storage()!!.deviceToken, isRefused = true)
        val met = meet(tv, phone, isInPlace = true)
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        return met.joined(tv, phone).also { settle(it) }
    }

    private fun assertTheHostIsAskedAbout(isKept: Boolean) = run {
        val tv = television()
        val phone = pair(tv, device(PHONE, "Phone")).app
        val kitchen = pair(tv, device(KITCHEN, "Kitchen"), "Kitchen").app
        settle(tv)
        val again = addedAgainByTheOneAskedToLeave(tv, phone, kitchen)
        val host = tv.app.household.deviceName
        suspend fun places() = phone.household.members().associate { it.id to it.isActive }
        assertEquals(listOf(true, false), listOf(host, kitchen.household.deviceName).map { places()[it] }, "the host alone stays")

        // As the next launch of the app asks.
        var asked = 0
        fun hosts() = HostsInQuestion(phone.database, phone.household, clock, Dispatchers.IO) { asked++ }
        assertEquals(listOf(host to "Living room"), hosts().all.first().map { it.id to it.name })
        if (isKept) hosts().keep(host) else hosts().remove(host)
        assertEquals(if (isKept) 0 else 1, asked, "the storage is asked at once")
        assertEquals(emptyList(), hosts().all.first())
        settle(again)
        assertEquals(isKept, places()[host])
        assertEquals(emptyList(), hosts().all.first())
        assertEquals(!isKept, host in TakenOutHere(phone.database, clock).of("${tv.vault}"))
    }

    /** The one that lets this device in is not to be cut off in return without the user saying so. */
    @Test
    fun theHostThatWasToLeaveStaysUntilTheUserIsAskedAgainThenIsKept() = assertTheHostIsAskedAbout(isKept = true)

    @Test
    fun theHostThatWasToLeaveStaysUntilTheUserIsAskedAgainThenLeaves() = assertTheHostIsAskedAbout(isKept = false)

    /** The user starts again while the storage is slow to answer the attempt of before. */
    @Test
    fun anAttemptThatEndsAfterAnotherBeganWritesNoVaultThatNobodyOpens() = run {
        val tv = television()
        val phone = device(PHONE, "Phone")
        val slow = meet(tv, phone)
        assertEquals(AdmitOutcome.ADMITTED, slow.accept(tv))
        var next: Met? = null
        val answering = object : PairedStorage by newcomers {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? {
                if (next == null) next = meet(tv, phone)
                return newcomers.keyring(vault, deviceToken, version)
            }
        }
        assertEquals(JoinOutcome.Refused(RestoreOutcome.KNOWN_DEVICE), slow.join(phone, answering))
        assertEquals(VaultState.NONE, phone.household.state())
        assertEquals(AdmitOutcome.ADMITTED, next!!.accept(tv))
        next!!.joined(tv, phone)
        assertEquals(VaultState.OPEN, phone.household.state())
    }

    /** Two devices started from one copied database: the same identifier, and keys of their own. */
    @Test
    fun aDeviceDoesNotTakeOutAnotherOneThatBearsTheIdentifierOfItsFormerTry() = run {
        val tv = television()
        val twin = device(PHONE, "Twin")
        assertNotNull(joining(twin).present(DeviceDescription("Twin", "android")))
        pair(tv, device(PHONE, "Phone"))
        settle(pair(tv, twin, "Twin"))
        settle(tv)
        assertEquals(mapOf("Living room" to true, "Phone" to true, "Twin" to true), tv.app.keyring().second)
    }

    /** Two attempts in which the same device showed itself: the second yes comes after the first. */
    @Test
    fun aDeviceThatTheVaultHasAlreadyIsNotAddedTwice() = run {
        val tv = television()
        val kitchen = pair(tv, device(KITCHEN, "Kitchen"), "Kitchen")
        val met = meet(tv, device(PHONE, "Phone"))
        assertEquals(AdmitOutcome.ADMITTED, met.accept(tv))
        settle(tv, revoked = setOf("${met.host.accept().device.identifier}"))
        assertEquals(AdmitOutcome.KNOWN, met.accept(tv))
        settle(kitchen)
        assertEquals(tv.app.keyring(), kitchen.app.keyring())
    }

    @Test
    fun aNameIsShownWithoutWhatTheOthersWouldRefuse() {
        assertEquals("Phone", PairingDevice.shownOf("﻿Pho‍ne‮"))
        assertEquals("ab", PairingDevice.shownOf("a\nb"))
        assertEquals("é".repeat(32), PairingDevice.shownOf("é".repeat(40)))
        assertEquals("👩".repeat(16), PairingDevice.shownOf("👩".repeat(17)))
        assertEquals(null, PairingDevice.shownOf(" ​ "))
        CryptoVectors.shared.pairingTexts.forEach { case ->
            val shown = PairingDevice.shownOf(case.text)
            if (case.isShown) assertEquals(case.text, shown, case.name)
            if (shown != null) assertEquals(shown, PairingDevice.shownOf(shown), case.name)
        }
    }

    private companion object {
        const val KITCHEN = "0c4d8e21-6b7a-4f35-91c2-3e5f7a9b1d40"
        const val OFFICE = "5e2a7c93-1f48-4d06-8b3e-9a0c6d2f4b17"
    }
}
