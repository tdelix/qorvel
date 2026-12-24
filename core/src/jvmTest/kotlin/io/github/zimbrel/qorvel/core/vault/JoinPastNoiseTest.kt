package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.JournalPage
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.rig.RIG_CREATION_CODE
import io.github.zimbrel.qorvel.core.sync.rig.RigVault
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.server.RunningServer
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpRecoveryStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * The 24 words against the real server, once somebody who had the token of a device put there a keyring that is framed as one and that nobody reads, or once
 * the storage shows less than it did. Fictive words and tokens only.
 */
class JoinPastNoiseTest {
    private val data = Files.createTempDirectory("qorvel-noise-")
    private val server: RunningServer = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = RIG_CREATION_CODE), host = "127.0.0.1")
    private val base = "http://127.0.0.1:${runBlocking { server.port() }}"
    private val client = HttpClient(OkHttp)
    private val real = HttpRecoveryStorage(client, base)
    private val clock = SettableClock(Clock.System.now())
    private val ticking = thread(isDaemon = true) {
        while (true) {
            clock.instant = Clock.System.now()
            Thread.sleep(50)
        }
    }
    private val drivers = mutableListOf<app.cash.sqldelight.db.SqlDriver>()

    @AfterTest
    fun stop() {
        ticking.interrupt()
        client.close()
        server.stop()
        drivers.forEach { it.close() }
        data.toFile().deleteRecursively()
    }

    private fun run(body: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(120_000) { body() } }

    private suspend fun device(id: String, name: String) = JournalBench.launch(inMemoryDriver().also { drivers += it }, clock, Dispatchers.IO, id, name)

    /** The household: a television that made the vault, and a phone that the words added. The phone is the one that will be in the wrong hands. */
    private inner class Household(val tv: JournalBench, val made: RigVault, val phone: JournalBench, val phoneToken: String) {
        val tvStorage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        val phoneName get() = phone.household.deviceName
    }

    private suspend fun CoroutineScope.household(): Household {
        val tv = device(DEVICE, "Living room")
        val made = tv.makeVaultOn(client, base)
        val phone = device(PHONE, "Phone")
        val token = assertIs<JoinOutcome.Done>(read(phone, made.words).use { it.join(DeviceDescription("Phone", "android"), emptySet()) }).deviceToken
        return Household(tv, made, phone, token).also {
            tv.name("one", "One")
            settle(tv, it.tvStorage)
        }
    }

    private suspend fun reading(device: JournalBench, words: String, storage: RecoveryStorage = real, isInPlace: Boolean = false) =
        JoinByWords(device.database, device.household, clock, Dispatchers.IO).read(storage, base, words, isInPlace)

    private suspend fun read(device: JournalBench, words: String, storage: RecoveryStorage = real, isInPlace: Boolean = false) =
        assertIs<JoinReading.Found>(reading(device, words, storage, isInPlace)).vault

    private suspend fun tablet() = device("00000000-0000-4000-8000-0000000000d4", "Bedroom")

    private suspend fun JoinableVault.joinWithout(vararg names: String) =
        use { it.join(DeviceDescription("Bedroom", "fire-tv"), it.devices.filter { device -> device.name in names }.map { device -> device.id }.toSet()) }

    private suspend fun JournalBench.name(channel: String, name: String) {
        overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()
    }

    private suspend fun JournalBench.nameOf(channel: String) = overlay.read("channel_meta/S/$channel")["name"]?.value

    private suspend fun JournalBench.places() = household.members().map { it.name to it.isActive }

    /** Runs the exchange of [device] until it has sent and read all. */
    private suspend fun CoroutineScope.settle(device: JournalBench, storage: HttpJournalStorage) {
        val engine = device.engine(storage)
        val job = launch { engine.run() }
        var calm = 0
        while (calm < 3) {
            calm = if (engine.state.value == SyncState.UP_TO_DATE && device.waiting().isEmpty()) calm + 1 else 0
            delay(300)
        }
        job.cancel()
        job.join()
    }

    /**
     * What the storage takes for a keyring, and no device does: it follows [previous], and names whoever put it there. The first byte of its envelopes, that the
     * storage does not look at, may claim another format.
     */
    private fun noise(vault: String, previous: ByteArray, recipients: List<String>, envelopeFormat: Int): ByteArray {
        val before = ByteBuffer.wrap(previous)
        val privatePart = 272
        return ByteBuffer.allocate(59 + 121 * recipients.size + 24 + 4 + privatePart + 64).apply {
            put(1)
            put(vault.hexToByteArray())
            putInt(before.getInt(17) + 1)
            putInt(before.getInt(21))
            put(sha256(previous))
            putShort(recipients.size.toShort())
            recipients.forEach { put(it.hexToByteArray()).put(envelopeFormat.toByte()).put(Random.nextBytes(104)) }
            put(Random.nextBytes(24))
            putInt(privatePart)
            put(Random.nextBytes(privatePart + 64))
        }.array()
    }

    /** What anybody may do with the token of the phone, which then alone reaches the storage. */
    private suspend fun Household.putNoise(times: Int = 1, envelopeFormat: Int = 1) {
        val store = HttpSyncStore(client, base, made.vault, phoneToken)
        repeat(times) {
            val last = store.keyring()
            assertTrue(store.swapKeyring(last.version, noise(made.vault, last.value, listOf(phoneName), envelopeFormat)))
        }
        assertTrue(runCatching { tvStorage.keyring() }.isFailure, "nobody else has a token")
    }

    private suspend fun Household.assertThePhoneIsOut() = assertTrue(runCatching { HttpSyncStore(client, base, made.vault, phoneToken).keyring() }.isFailure)

    private suspend fun CoroutineScope.theWordsAddADevicePast(noises: Int, envelopeFormat: Int = 1) {
        val home = household()
        home.putNoise(noises, envelopeFormat)
        val tablet = tablet()
        val found = read(tablet, home.made.words)
        assertEquals(listOf("Living room", "Phone"), found.devices.map { it.name })
        assertTrue(found.isEndUnreadable && !found.isUnlikeHeld)
        assertEquals(found.devices.map { it.id }.toSet(), found.leaving, "whoever put it there may be any of them")
        val token = assertIs<JoinOutcome.Done>(found.joinWithout("Phone")).deviceToken
        home.assertThePhoneIsOut()
        assertEquals(listOf("Living room" to true, "Phone" to false, "Bedroom" to true), tablet.places())
        settle(tablet, HttpJournalStorage(client, base, home.made.vault, token))
        assertEquals(OverlayValue.Text("One"), tablet.nameOf("one"))
    }

    @Test
    fun theWordsAddANewDevicePastAKeyringThatNobodyReads() = run { theWordsAddADevicePast(noises = 1) }

    @Test
    fun theWordsAddANewDevicePastSeveralOfThem() = run { theWordsAddADevicePast(noises = 3) }

    /** Nothing vouches for the format that an envelope claims: it is not that of an app to be updated. */
    @Test
    fun anEnvelopeThatClaimsAnotherFormatIsNoiseToo() = run { theWordsAddADevicePast(noises = 1, envelopeFormat = 2) }

    @Test
    fun aDeviceThatTheNoiseCutOffComesBackWithAllItHolds() = run {
        val home = household()
        home.putNoise()
        home.tv.name("two", "Two")
        val found = read(home.tv, home.made.words, isInPlace = true)
        assertTrue(found.isEndUnreadable)
        assertEquals(found.devices.map { it.id }.toSet(), found.leaving, "it knows of nothing that says who put it there")
        val token = assertIs<JoinOutcome.Done>(found.joinWithout("Phone")).deviceToken
        home.assertThePhoneIsOut()
        assertEquals(listOf("Living room" to false, "Phone" to false, "Bedroom" to true), home.tv.places())
        settle(home.tv, HttpJournalStorage(client, base, home.made.vault, token))

        val tablet = tablet()
        val tabletToken = assertIs<JoinOutcome.Done>(read(tablet, home.made.words).joinWithout()).deviceToken
        settle(tablet, HttpJournalStorage(client, base, home.made.vault, tabletToken))
        assertEquals(listOf("One", "Two").map { OverlayValue.Text(it) }, listOf("one", "two").map { tablet.nameOf(it) })
    }

    /** A token that the words give, as whoever had them once may have taken for later. */
    private suspend fun Household.tokenOf(device: String): String {
        val keys = assertIs<RecoveryCode.Reading.Valid>(RecoveryCode.read(made.words)).entropy.use(RecoveryKeys::of)
        val token = keys.use { it.storeToken(StorageOrigin(base)).use { secret -> secret.read { bytes -> bytes.copyOf() } } }
        return assertNotNull(real.addDevice(made.vault, device, token))
    }

    /** The keyring that nobody reads names an accomplice, which puts another one there just before it is cut off itself, naming a second. */
    @Test
    fun moreNoiseThatComesWhileItsAuthorsAreCutOffIsPassedToo() = run {
        val home = household()
        val (first, second) = listOf("a1", "a2").map { it.repeat(16) }
        val tokens = listOf(first, second).map { home.tokenOf(it) }
        suspend fun putNoise(token: String, vararg names: String) {
            val store = HttpSyncStore(client, base, home.made.vault, token)
            val last = store.keyring()
            assertTrue(store.swapKeyring(last.version, noise(home.made.vault, last.value, names.toList(), envelopeFormat = 1)))
        }
        putNoise(home.phoneToken, home.phoneName, first)
        val dropped = mutableListOf<String>()
        val raced = object : RecoveryStorage by real {
            override suspend fun dropDevice(vault: String, deviceToken: String, id: String) {
                if (id == first && id !in dropped) putNoise(tokens[0], first, second)
                dropped += id
                real.dropDevice(vault, deviceToken, id)
            }
        }
        val tablet = tablet()
        assertIs<JoinOutcome.Done>(read(tablet, home.made.words, raced).joinWithout("Phone"))
        assertTrue(dropped.containsAll(listOf(home.phoneName, first, second)), "$dropped")
        home.assertThePhoneIsOut()
        tokens.forEach { token -> assertTrue(runCatching { HttpSyncStore(client, base, home.made.vault, token).keyring() }.isFailure) }
        assertEquals(listOf("Living room" to true, "Phone" to false, "Bedroom" to true), tablet.places())
    }

    /** The television comes back by the words, past the same noise, while the user of the tablet looks at the list. */
    @Test
    fun whatHoldsAndCameOnTopOfTheNoiseMeanwhileIsNotSetAside() = run {
        val home = household()
        home.putNoise()
        val tablet = tablet()
        val found = read(tablet, home.made.words)
        val token = assertIs<JoinOutcome.Done>(read(home.tv, home.made.words, isInPlace = true).joinWithout("Phone")).deviceToken
        val store = HttpSyncStore(client, base, home.made.vault, token)
        val inForce = store.keyring().value

        assertTrue(runCatching { found.joinWithout("Phone") }.getOrNull() !is JoinOutcome.Done)
        assertContentEquals(inForce, store.keyring().value)
        assertEquals(VaultState.NONE, tablet.household.state())
        assertIs<JoinOutcome.Done>(read(tablet, home.made.words).joinWithout())
    }

    /** The words changed while a device was away: it types the new ones, and what it holds of the vault names those of before. */
    @Test
    fun aDeviceThatWasAwayWhileTheWordsChangedComesBackWithTheNewOnes() = run {
        val home = household()
        assertIs<JoinOutcome.Done>(read(home.tv, home.changeWords(), isInPlace = true).joinWithout())
        assertEquals(VaultState.OPEN, home.tv.household.state())
    }

    @Test
    fun itDoesSoPastAKeyringThatNobodyReadsToo() = run {
        val home = household()
        val words = home.changeWords()
        home.putNoise()
        assertIs<JoinOutcome.Done>(read(home.tv, words, isInPlace = true).joinWithout("Phone"))
        home.assertThePhoneIsOut()
        assertEquals(VaultState.OPEN, home.tv.household.state())
    }

    /** A copy of the storage was put back, then the words were changed there, as they had been on this device: those typed are in force, and not the former ones. */
    @Test
    fun theWordsInForceAreTakenThoughThisDeviceKnowsOfOthers() = run {
        val home = household()
        home.changeWords(home.tv, storage = null)
        val words = home.changeWords()
        val found = read(home.tv, words, isInPlace = true)
        assertTrue(found.isUnlikeHeld)
        assertIs<JoinOutcome.Done>(found.joinWithout())
        assertEquals(VaultState.OPEN, home.tv.household.state())
    }

    private suspend fun Household.changeWords(device: JournalBench = phone, storage: CodeStorage? = CodeStorage(real, base)): String =
        assertIs<NewCodeReading.Ready>(device.household.prepareNewCode(made.words, storage)).code.use { code ->
            val words = code.words
            assertEquals(WordsCheck.MADE, code.confirm(code.asked.map { words[it - 1] }))
            words.joinToString(" ")
        }

    /** The storage gives again the vault of before a device was taken out: the one that knows of it does not have it back unasked. */
    @Test
    fun aStorageThatShowsLessDoesNotBringBackWhoeverWasTakenOut() = run {
        val home = household()
        home.phone.name("late", "Late")
        home.phone.seal()
        val late = home.phone.journal.sealed(10).map { it.bytes }
        home.takeThePhoneOut()
        val known = home.tv.seenOfThePhone()
        val outcome = read(home.tv, home.made.words, home.showingLess(late), isInPlace = true).use {
            assertTrue(it.isUnlikeHeld && !it.isEndUnreadable)
            assertEquals(it.devices.filter { device -> device.name == "Phone" }.map { device -> device.id }.toSet(), it.returning)
            assertEquals(it.returning, it.leaving)
            it.join(DeviceDescription("Living room", "android-tv"))
        }
        assertIs<JoinOutcome.Done>(outcome)
        assertTrue("Phone" to false in home.tv.places(), home.tv.places().toString())
        assertEquals(known, home.tv.seenOfThePhone(), "what it wrote once out does not count")
    }

    /** Whoever took it out may be the one in the wrong hands: the user has the last word. */
    @Test
    fun whoeverIsShownAgainKeepsItsPlaceWhenTheUserSaysSo() = run {
        val home = household()
        home.takeThePhoneOut()
        val found = read(home.tv, home.made.words, home.showingLess(emptyList()), isInPlace = true)
        assertEquals(setOf(home.phoneName), found.returning)
        assertIs<JoinOutcome.Done>(found.joinWithout())
        assertTrue("Phone" to true in home.tv.places(), home.tv.places().toString())
    }

    /** Nothing says any more what this device knew: nobody is taken for one of the household unasked. */
    @Test
    fun aDeviceThatLostItsKeysVouchesForNobodyThen() = run {
        val home = household()
        home.takeThePhoneOut()
        listOf(DevicePairStore.SEALING, DevicePairStore.SIGNING).forEach { home.tv.secrets.remove(it) }
        assertEquals(VaultState.UNREADABLE, home.tv.household.state())
        read(home.tv, home.made.words, home.showingLess(emptyList()), isInPlace = true).use {
            assertTrue(it.isUnlikeHeld)
            assertEquals(it.devices.map { device -> device.id }.toSet(), it.leaving)
        }
        read(home.tv, home.made.words, isInPlace = true).use { assertTrue(!it.isUnlikeHeld && it.leaving.isEmpty(), "the storage has the very bytes that it holds") }
    }

    /** A copy of the storage from before the words changed was put back: it finds the vault by the former ones still. */
    @Test
    fun theFormerWordsSignNothingOnceThisDeviceKnowsOfTheNewOnes() = run {
        val tv = device(DEVICE, "Living room")
        val made = tv.makeVaultOn(client, base)
        val first = HttpSyncStore(client, base, made.vault, made.deviceToken).keyring()
        assertIs<NewCodeReading.Ready>(tv.household.prepareNewCode(made.words, CodeStorage(real, base))).code.use { code ->
            val words = code.words
            assertEquals(WordsCheck.MADE, code.confirm(code.asked.map { words[it - 1] }))
        }
        val before = object : RecoveryStorage by real {
            override suspend fun findVault(recoveryToken: ByteArray) = made.vault
            override suspend fun addDevice(vault: String, device: String, recoveryToken: ByteArray) = made.deviceToken
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = KeyringVersion(1, first.value).takeIf { version == null || version == 1L }
        }
        assertEquals(JoinReading.FormerWords, reading(tv, made.words, before, isInPlace = true))
        assertEquals(VaultState.OPEN, tv.household.state())
    }

    @Test
    fun aKeyringOfALaterFormatAsksForALaterApp() = run {
        val home = household()
        val later = object : RecoveryStorage by real {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) =
                real.keyring(vault, deviceToken, version)?.let { if (it.version == 2L) KeyringVersion(2, it.bytes.copyOf().also { bytes -> bytes[0] = 2 }, it.wordsVersion) else it }
        }
        assertEquals(JoinReading.NewerFormat, reading(tablet(), home.made.words, later))
    }

    private suspend fun JournalBench.seenOfThePhone() = household.open()!!.use { vault -> vault.keyring.body.devices.single { it.name == "Phone" }.seen }

    /** The storage as it was with the phone in it, and with the entries [late] of the phone, that nobody had read. It takes a keyring from the words. */
    private suspend fun Household.showingLess(late: List<ByteArray>): RecoveryStorage {
        val before = HttpSyncStore(client, base, made.vault, made.deviceToken).keyringVersion(2)!!
        return object : RecoveryStorage by real {
            private var shown = KeyringVersion(2, before)
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = when (version) {
                null, shown.version -> shown
                1L -> real.keyring(vault, deviceToken, version)
                else -> null
            }

            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean {
                if (expected != shown.version) return false
                shown = KeyringVersion(expected + 1, next)
                return true
            }

            override suspend fun entries(vault: String, deviceToken: String, position: String?, limit: Int): JournalPage =
                real.entries(vault, deviceToken, position, limit).let { JournalPage(late + it.entries, it.position, it.hasMore, it.snapshot) }
        }
    }

    private suspend fun Household.takeThePhoneOut() = coroutineScope {
        tv.engine(tvStorage).revoke(setOf(phoneName))
        settle(tv, tvStorage)
        assertEquals(listOf("Living room" to true, "Phone" to false), tv.places())
    }

    /** Taken out by another device while the user of this one looks at the list. */
    @Test
    fun whoeverIsTakenOutWhileTheWordsAreTypedStaysOut() = run {
        val home = household()
        val tablet = tablet()
        val found = read(tablet, home.made.words)
        home.takeThePhoneOut()
        val store = HttpSyncStore(client, base, home.made.vault, home.made.deviceToken)
        val inForce = store.keyring().value

        assertEquals(JoinOutcome.Refused(RestoreOutcome.NOT_PUBLISHED), found.joinWithout())
        assertContentEquals(inForce, store.keyring().value)
        assertEquals(VaultState.NONE, tablet.household.state())
        assertEquals(listOf("Living room"), read(tablet, home.made.words).use { again -> again.devices.map { it.name } })
    }

    /** A version that the storage does not give is no noise: nothing is signed on top of what comes before it. */
    @Test
    fun aVersionThatIsMissingStopsTheWords() = run {
        val home = household()
        home.takeThePhoneOut()
        val holed = object : RecoveryStorage by real {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = if (version == 2L) null else real.keyring(vault, deviceToken, version)
        }
        val tablet = tablet()
        assertEquals(JoinReading.NotTheVault, reading(tablet, home.made.words, holed))
        assertEquals(VaultState.NONE, tablet.household.state())
    }

    /** [device] makes a snapshot of all it knows, and that is then all the storage has: the entries that a snapshot stands for are deleted 30 days later. */
    private suspend fun CoroutineScope.leaveASnapshotAlone(device: JournalBench, storage: HttpJournalStorage) {
        settle(device, storage)
        device.sql("UPDATE snapshot_read SET entry_count = 100000")
        device.name("two", "Two")
        settle(device, storage)
        assertNotNull(storage.readSince(null, 1).snapshot)
        DriverManager.getConnection("jdbc:sqlite:${data.resolve("qorvel.db")}").use { database ->
            assertTrue(database.createStatement().use { it.executeUpdate("DELETE FROM entry") } > 0)
        }
    }

    /** The app stops once the storage took the keyring, before this device wrote anything of it. */
    private fun cutOnceTaken(): RecoveryStorage {
        var isCut = false
        return object : RecoveryStorage by real {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = if (isCut) throw IOException("cut") else real.keyring(vault, deviceToken, version)
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean {
                assertTrue(real.swapKeyring(vault, expected, inForce, next, recoveryToken))
                isCut = true
                throw IOException("cut")
            }
        }
    }

    private suspend fun CoroutineScope.assertBothNamesReach(device: JournalBench, vault: String, token: String) {
        settle(device, HttpJournalStorage(client, base, vault, token))
        assertEquals(listOf("One", "Two").map { OverlayValue.Text(it) }, listOf("one", "two").map { device.nameOf(it) })
    }

    /** The one device there was is lost, and a new one joins, twice. */
    @Test
    fun whatALostDeviceAloneHadToldIsTakenOverAfterACutToo() = run {
        val tv = device(DEVICE, "Living room")
        val made = tv.makeVaultOn(client, base)
        tv.name("one", "One")
        leaveASnapshotAlone(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))

        val tablet = tablet()
        assertTrue(runCatching { read(tablet, made.words, cutOnceTaken()).joinWithout("Living room") }.isFailure)
        assertBothNamesReach(tablet, made.vault, assertIs<JoinOutcome.Done>(read(tablet, made.words).joinWithout()).deviceToken)
    }

    /** The same for a device that comes back in the place of the one it was, and gives up what it held of the vault. */
    @Test
    fun aDeviceThatComesBackTakesItOverAfterACutToo() = run {
        val home = household()
        leaveASnapshotAlone(home.phone, HttpJournalStorage(client, base, home.made.vault, home.phoneToken))
        home.putNoise()

        assertTrue(runCatching { read(home.tv, home.made.words, cutOnceTaken(), isInPlace = true).joinWithout("Phone") }.isFailure)
        assertEquals(null, home.tv.nameOf("two"))
        val token = assertIs<JoinOutcome.Done>(read(home.tv, home.made.words, isInPlace = true).joinWithout()).deviceToken
        assertBothNamesReach(home.tv, home.made.vault, token)
    }

    /** It joined, and lost its token before it read anything: whoever made the snapshot was taken out by the joining before. */
    @Test
    fun aDeviceCutOffBeforeItReadTheSnapshotStillTakesItOver() = run {
        val tv = device(DEVICE, "Living room")
        val made = tv.makeVaultOn(client, base)
        tv.name("one", "One")
        leaveASnapshotAlone(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))

        val tablet = tablet()
        val first = assertIs<JoinOutcome.Done>(read(tablet, made.words).joinWithout("Living room")).deviceToken
        tablet.household.noteTokenRefused(first, isRefused = true)
        val token = assertIs<JoinOutcome.Done>(read(tablet, made.words, isInPlace = true).joinWithout()).deviceToken
        assertBothNamesReach(tablet, made.vault, token)
    }
}
