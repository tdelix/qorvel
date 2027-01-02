package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.SealedKeyring
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.JournalPage
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.StoredSnapshots
import io.github.zimbrel.qorvel.core.sync.SyncState
import io.github.zimbrel.qorvel.core.sync.rig.RIG_CREATION_CODE
import io.github.zimbrel.qorvel.core.sync.rig.RigVault
import io.github.zimbrel.qorvel.core.sync.rig.deviceDriver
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
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.encodedPath
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Instances of `core` against the real server: one joins the vault of another with the 24 words alone, and the words change. Fictive words and tokens only. */
class JoinByWordsTest {
    private val data = Files.createTempDirectory("qorvel-join-")
    private val server: RunningServer = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = RIG_CREATION_CODE), host = "127.0.0.1")
    private val base = "http://127.0.0.1:${runBlocking { server.port() }}"
    private val client = HttpClient(OkHttp)
    private val clock = SettableClock(Clock.System.now())
    private val ticking = thread(isDaemon = true) {
        while (true) {
            clock.instant = Clock.System.now()
            Thread.sleep(50)
        }
    }
    private val seen = mutableListOf<String>()
    private val drivers = mutableListOf<app.cash.sqldelight.db.SqlDriver>()

    init {
        client.plugin(HttpSend).intercept { request ->
            seen += describe(request)
            execute(request)
        }
    }

    @AfterTest
    fun stop() {
        ticking.interrupt()
        client.close()
        server.stop()
        drivers.forEach { it.close() }
        data.toFile().deleteRecursively()
    }

    private fun describe(request: HttpRequestBuilder) = buildString {
        append(request.method.value).append(' ').append(request.url.buildString()).append('\n')
        append(request.headers.entries().joinToString("\n") { (name, values) -> "$name: ${values.joinToString()}" }).append('\n')
        append((request.body as? TextContent)?.text.orEmpty())
    }

    private suspend fun device(id: String = DEVICE, name: String = "Living room") =
        JournalBench.launch(deviceDriver(data).also { drivers += it }, clock, Dispatchers.IO, id, name)

    private fun run(body: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(120_000) { body() } }

    private suspend fun read(device: JournalBench, words: String, origin: String = base, storage: RecoveryStorage = HttpRecoveryStorage(client, base), isInPlace: Boolean = false) =
        JoinByWords(device.database, device.household, clock, Dispatchers.IO).read(storage, origin, words, isInPlace)

    /** What stopped it, or how it ended, the user having taken no place away but those of [without], by their names. */
    private fun join(device: JournalBench, words: String, origin: String = base, storage: RecoveryStorage = HttpRecoveryStorage(client, base), without: Set<String> = emptySet(), by: List<PinPass> = emptyList()): Any = runBlocking {
        when (val reading = read(device, words, origin, storage)) {
            is JoinReading.Found -> reading.vault.use { found ->
                found.join(DeviceDescription("Phone", "android"), found.devices.filter { it.name in without }.map { it.id }.toSet(), by = by)
            }
            else -> reading
        }
    }

    private suspend fun JournalBench.name(channel: String, name: String) {
        overlay.write("channel_meta/S/$channel", mapOf("name" to OverlayValue.Text(name))).issued()
    }

    private suspend fun JournalBench.nameOf(channel: String) = overlay.read("channel_meta/S/$channel")["name"]?.value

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

    private suspend fun joined(): Triple<JournalBench, RigVault, JournalBench> {
        val tv = device()
        val made = tv.makeVaultOn(client, base)
        return Triple(tv, made, device(PHONE, "Phone"))
    }

    private fun wordsOfAnotherVault(): String = runBlocking { device(PHONE).makeVault() }

    @Test
    fun aDeviceJoinsWithTheWordsAndBothConverge() = run {
        val (tv, made, phone) = joined()
        tv.name("one", "One")
        settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))

        // Sealed under the key of before the phone, which the storage takes no more once the phone has its place.
        tv.name("three", "Three")
        tv.seal()

        val outcome = join(phone, made.words)
        val phoneToken = (outcome as JoinOutcome.Done).deviceToken
        assertEquals(VaultState.OPEN, phone.household.state())
        val tvStore = HttpSyncStore(client, base, made.vault, made.deviceToken)
        assertEquals(2L, tvStore.keyring().version, "the storage took the keyring that adds the phone")

        val tvStorage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        val phoneStorage = HttpJournalStorage(client, base, made.vault, phoneToken)
        settle(phone, phoneStorage)
        assertEquals(OverlayValue.Text("One"), phone.nameOf("one"))
        settle(tv, tvStorage)
        assertEquals(2L, SealedKeyring(tvStore.keyring().value).epoch, "whoever knew the words may know the key of before")
        settle(phone, phoneStorage)
        assertEquals(OverlayValue.Text("Three"), phone.nameOf("three"))
        phone.name("two", "Two")
        settle(phone, phoneStorage)
        settle(tv, tvStorage)
        assertEquals(OverlayValue.Text("Two"), tv.nameOf("two"))
        tv.name("one", "Uno")
        settle(tv, tvStorage)
        settle(phone, phoneStorage)
        assertEquals(OverlayValue.Text("Uno"), phone.nameOf("one"))
    }

    private suspend fun JournalBench.lock(): PinPass {
        profiles.ensureDefault()
        val adult = profiles.current().id
        assertEquals(ProfileChange.DONE, profiles.setPin(adult, pins.secretOf(Pin.of("1379")!!)))
        return PinPass(adult)
    }

    /** It is looked at before the storage is asked for a place, and again as the vault is written. */
    @Test
    fun whereAnAdultHasAPinItIsNeededToJoin() = run {
        val (_, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        val late = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean {
                phone.lock()
                return real.swapKeyring(vault, expected, inForce, next, recoveryToken)
            }
        }
        assertEquals(JoinOutcome.Refused(RestoreOutcome.PIN_NEEDED), join(phone, made.words, storage = late), "it got one meanwhile")
        assertEquals(VaultState.NONE, phone.household.state())

        val asked = seen.size
        assertEquals(JoinOutcome.Refused(RestoreOutcome.PIN_NEEDED), join(phone, made.words))
        assertTrue(seen.drop(asked).none { it.startsWith("PUT") }, "nothing of the vault changes on the storage")
        assertEquals(VaultState.NONE, phone.household.state())
        assertIs<JoinOutcome.Done>(join(phone, made.words, by = listOf(PinPass(phone.profiles.current().id))))
        assertEquals(VaultState.OPEN, phone.household.state())
    }

    @Test
    fun nothingOfTheWordsOrTheKeysGoesToTheStorageButTheTokenOfItsOwnOrigin() = run {
        val (_, made, phone) = joined()
        assertTrue(join(phone, made.words) is JoinOutcome.Done)
        val phrase = made.words
        val b64 = Base64.getUrlEncoder().withoutPadding()
        val token = (RecoveryCode.read(phrase) as RecoveryCode.Reading.Valid).entropy.use { entropy ->
            RecoveryKeys.of(entropy).use { keys -> keys.storeToken(StorageOrigin(base)).use { it.read(b64::encodeToString) } }
        }
        val words = phrase.split(" ")
        val joinRequests = seen.drop(seen.indexOfFirst { it.startsWith("GET $base/api/v1/recovery") })
        assertTrue(joinRequests.isNotEmpty())
        joinRequests.forEach { request ->
            assertFalse(words.zipWithNext().any { (a, b) -> "$a $b" in request || "$a$b" in request }, "the words are in a request")
        }
        // The token of the words is shown where the contract asks for it, and there alone.
        val withToken = joinRequests.filter { token in it }.map { it.lineSequence().first().let { line -> line.substringBefore(' ') + " " + line.substringBefore('?').substringAfterLast('/') } }
        assertEquals(listOf("GET recovery", "POST devices", "PUT kept-devices", "PUT keyring"), withToken)
        assertTrue(joinRequests.none { it.startsWith("GET") && "/keyring" in it && token in it })
    }

    @Test
    fun wordsTheStorageDoesNotKnowLeaveNothing() = run {
        val (_, _, phone) = joined()
        assertEquals(JoinReading.UnknownWords, join(phone, wordsOfAnotherVault()))
        assertEquals(VaultState.NONE, phone.household.state())
    }

    @Test
    fun aPointerToAVaultThatTheWordsDidNotSignIsRefused() = run {
        val tv = device()
        val others = wordsOfAnotherVault()
        val made = tv.makeVaultOn(client, base, pointedBy = others)
        val phone = device(PHONE, "Phone")
        assertEquals(JoinReading.NotTheVault, join(phone, others))
        assertEquals(VaultState.NONE, phone.household.state())
        assertTrue(made.vault.isNotEmpty())
    }

    @Test
    fun wordsThatAreNoCodeAndOriginsThatAreNoPlaceForTheTokenNeverReachTheStorage() = run {
        val (_, made, phone) = joined()
        val untouched = object : RecoveryStorage {
            override suspend fun findVault(recoveryToken: ByteArray): String? = error("asked")
            override suspend fun addDevice(vault: String, device: String, recoveryToken: ByteArray): String? = error("asked")
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = error("asked")
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = error("asked")
            override suspend fun entries(vault: String, deviceToken: String, position: String?, limit: Int): JournalPage = error("asked")
            override suspend fun snapshots(vault: String, deviceToken: String): StoredSnapshots = error("asked")
            override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices = error("asked")
            override suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean = error("asked")
        }
        assertEquals(JoinReading.WrongWords(WordsFault.WrongCount(2)), join(phone, "only two", storage = untouched))
        assertEquals(JoinReading.WrongWords(WordsFault.UnknownWord(1)), join(phone, "zzzz " + made.words.substringAfter(' '), storage = untouched))
        assertEquals(JoinReading.UnusableOrigin, join(phone, made.words, origin = "http://192.168.1.20:8080", storage = untouched))
        assertEquals(JoinReading.UnusableOrigin, join(phone, made.words, origin = "https://Vault.Example.org/", storage = untouched))
        assertEquals(VaultState.NONE, phone.household.state())
    }

    @Test
    fun aKeyringTheStorageDoesNotTakeLeavesTheDeviceWithoutVault() = run {
        val (_, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        val refusing = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray) = false
        }
        assertEquals(JoinOutcome.Refused(RestoreOutcome.NOT_PUBLISHED), join(phone, made.words, storage = refusing))
        assertEquals(VaultState.NONE, phone.household.state())
        assertTrue(join(phone, made.words) is JoinOutcome.Done, "the storage keeps the token it gave: another identifier is taken")
        assertNotEquals(PHONE, phone.device)
        assertEquals(listOf("Living room", "Phone"), phone.household.members().map { it.name })
    }

    /** Whoever leaves it there would think that nothing was done, and have no vault while the others lost theirs. */
    @Test
    fun whatStopsAJoiningOnceTheOthersAreCutOffSaysThatTheyAre() = run {
        val (_, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        val refused = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray) = false
        }
        val silent = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = throw IOException("cut")
        }
        val unread = object : RecoveryStorage by real {
            override suspend fun entries(vault: String, deviceToken: String, position: String?, limit: Int): JournalPage = throw IOException("cut")
        }
        val late = object : RecoveryStorage by real {
            override suspend fun entries(vault: String, deviceToken: String, position: String?, limit: Int): JournalPage = withTimeout(1) { awaitCancellation() }
        }
        val out = setOf("Living room")
        for (storage in listOf(refused, silent, unread, late)) assertEquals(JoinOutcome.Refused(RestoreOutcome.OTHERS_OUT), join(phone, made.words, storage = storage, without = out))
        assertTrue(runCatching { HttpSyncStore(client, base, made.vault, made.deviceToken).keyring() }.isFailure, "the television is out")
        assertEquals(VaultState.NONE, phone.household.state())
        assertTrue(join(phone, made.words, without = out) is JoinOutcome.Done)
        assertEquals(listOf("Living room" to false, "Phone" to true), phone.household.members().map { it.name to it.isActive })
    }

    @Test
    fun whatStopsAJoiningThatCutsNobodyOffDoesNotSaySo() = run {
        val (_, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        val away = object : RecoveryStorage by real {
            override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices = throw IOException("cut")
        }
        val silent = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = throw IOException("cut")
        }
        assertTrue(runCatching { join(phone, made.words, storage = away) }.exceptionOrNull() is IOException)
        assertEquals(JoinOutcome.Refused(RestoreOutcome.NOT_PUBLISHED), join(phone, made.words, storage = silent))
        assertTrue(HttpSyncStore(client, base, made.vault, made.deviceToken).keyring().version > 0)
    }

    /** Whether the storage did it before it stopped answering is not known: the user is told that it may have. */
    @Test
    fun anAnswerThatIsLostAsTheOthersAreCutOffSaysThatTheyMayBeOut() = run {
        val (_, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        for (isDone in listOf(false, true)) {
            val lost = object : RecoveryStorage by real {
                override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices {
                    if (isDone) real.keepOnly(vault, kept, version, hash, noise, recoveryToken)
                    throw IOException("cut")
                }
            }
            assertEquals(JoinOutcome.Refused(RestoreOutcome.OTHERS_MAY_BE_OUT), join(phone, made.words, storage = lost, without = setOf("Living room")))
        }
        assertEquals(VaultState.NONE, phone.household.state())
    }

    /** The Keystore stops keeping keys while the storage cuts the others off. */
    @Test
    fun aKeystoreThatFailsMeanwhileHasTheOthersSaidToBeOutToo() = run {
        val tv = device()
        val made = tv.makeVaultOn(client, base)
        var isBroken = false
        val phone = JournalBench.launch(deviceDriver(data).also { drivers += it }, clock, Dispatchers.IO, PHONE, "Phone", onSeal = { check(!isBroken) { "the Keystore fails" } })
        val real = HttpRecoveryStorage(client, base)
        val storage = object : RecoveryStorage by real {
            override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray) =
                real.keepOnly(vault, kept, version, hash, noise, recoveryToken).also { isBroken = true }
        }
        assertEquals(JoinOutcome.Refused(RestoreOutcome.OTHERS_OUT), join(phone, made.words, storage = storage, without = setOf("Living room")))
        isBroken = false
        assertEquals(VaultState.NONE, phone.household.state())
    }

    /** This device got a vault, or its place in its own one again, while its user looked at the list: nobody is to lose a place for a joining that cannot be. */
    @Test
    fun aVaultThatCameMeanwhileCutsNobodyOff() = run {
        val (_, made, phone) = joined()
        val found = (read(phone, made.words) as JoinReading.Found).vault
        phone.makeVault()
        assertEquals(JoinOutcome.Refused(RestoreOutcome.HAS_VAULT), found.use { it.join(DeviceDescription("Phone", "android"), setOf("Living room").idsIn(it)) })

        val tablet = device("5d2f9e31-7c4b-4a86-8e1d-3b6a9c0f7e24")
        val token = (join(tablet, made.words) as JoinOutcome.Done).deviceToken
        val kept = tablet.household.storage()!!
        tablet.secrets.remove(DevicePairStore.STORAGE_TOKEN)
        val again = (read(tablet, made.words, isInPlace = true) as JoinReading.Found).vault
        tablet.household.keepingStorage(kept, tablet.device) { true }
        assertEquals(JoinOutcome.Refused(RestoreOutcome.HAS_VAULT), again.use { it.join(DeviceDescription("Phone", "android"), setOf("Living room").idsIn(it)) })

        for (of in listOf(made.deviceToken, token)) assertTrue(HttpSyncStore(client, base, made.vault, of).keyring().version > 0, "it has its place still")
        assertEquals(VaultState.OPEN, phone.household.state())
    }

    private fun Set<String>.idsIn(found: JoinableVault) = found.devices.filter { it.name in this }.mapTo(HashSet()) { it.id }

    /** They may have no access any more: they are not to be given their place back unasked. */
    @Test
    fun theDevicesToTakeOutAreStillSoAtTheNextTryEvenOnceTheAppWasClosed() = run {
        val (_, made, phone) = joined()
        val cut = cut()
        suspend fun proposed(on: JournalBench) = (read(on, made.words) as JoinReading.Found).vault.use { found -> found.devices.filter { it.id in found.leaving }.map { it.name } to (found.chosen == found.leaving) }
        assertEquals(emptyList<String>() to true, proposed(phone))
        join(phone, made.words, storage = cut, without = setOf("Living room"))
        assertEquals(listOf("Living room") to true, proposed(phone))
        val later = JournalBench.launch(phone.driver, clock, Dispatchers.IO, phone.device, "Phone")
        assertEquals(listOf("Living room") to true, proposed(later))
        join(later, made.words, storage = cut)
        assertEquals(emptyList<String>() to true, proposed(later), "the user said otherwise")
        join(later, made.words, storage = cut, without = setOf("Living room"))
        assertTrue(join(later, made.words) is JoinOutcome.Done)
        assertEquals(emptyList(), later.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_join%'"))
    }

    /** A device keeps its identifier from a vault to the next one. */
    @Test
    fun whatWasChosenForAVaultIsNotForAnotherOneThatHasTheSameDevice() = run {
        val (_, made, phone) = joined()
        val other = device().makeVaultOn(client, base)
        join(phone, made.words, storage = cut(), without = setOf("Living room"))
        (read(phone, other.words) as JoinReading.Found).vault.use { found ->
            assertEquals(listOf(made.device), found.devices.map { it.id }, "the same device")
            assertEquals(emptySet(), found.leaving)
        }
        assertEquals(setOf(made.device), (read(phone, made.words) as JoinReading.Found).vault.use { it.leaving }, "it is still so for the first one")
    }

    private fun cut(real: RecoveryStorage = HttpRecoveryStorage(client, base)) = object : RecoveryStorage by real {
        override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = throw IOException("cut")
    }

    /** The storage gave a token, and the answer was lost. */
    @Test
    fun aDeviceWhoseTokenWasLostJoinsAtTheNextTry() = run {
        val (_, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        val cut = object : RecoveryStorage by real {
            override suspend fun addDevice(vault: String, device: String, recoveryToken: ByteArray): String? {
                real.addDevice(vault, device, recoveryToken)
                throw IOException("cut")
            }
        }
        repeat(2) { assertTrue(runCatching { join(phone, made.words, storage = cut) }.exceptionOrNull() is IOException) }
        assertTrue(join(phone, made.words) is JoinOutcome.Done)
        assertEquals(VaultState.OPEN, phone.household.state())
        assertEquals(phone.device, phone.texts("SELECT value FROM device_setting WHERE key = 'device_id'").single(), "the next launch is the same device")
    }

    /** The storage took the keyring that adds the device, and nothing answers from then on. */
    @Test
    fun aJoiningThatWasCutOnceTakenLeavesNoDeviceBehind() = run {
        val (tv, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        var isCut = false
        val cut = object : RecoveryStorage by real {
            override suspend fun keyring(vault: String, deviceToken: String, version: Long?) = if (isCut) throw IOException("cut") else real.keyring(vault, deviceToken, version)
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean {
                real.swapKeyring(vault, expected, inForce, next, recoveryToken)
                isCut = true
                throw IOException("cut")
            }
        }
        assertTrue(runCatching { join(phone, made.words, storage = cut) }.exceptionOrNull() is IOException)
        assertEquals(VaultState.NONE, phone.household.state())

        val found = (read(phone, made.words) as JoinReading.Found).vault
        assertEquals(listOf("Living room"), found.devices.map { it.name }, "its former try is not one to choose about")
        val token = (found.use { it.join(DeviceDescription("Phone", "android")) } as JoinOutcome.Done).deviceToken
        assertEquals(listOf("Living room" to true, "Phone" to false, "Phone" to true), phone.household.members().map { it.name to it.isActive })
        tv.name("one", "One")
        settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))
        settle(phone, HttpJournalStorage(client, base, made.vault, token))
        assertEquals(OverlayValue.Text("One"), phone.nameOf("one"))
    }

    /** The app ends as soon as the vault is written: nobody was given the outcome. The storage gives its token once. */
    @Test
    fun theTokenIsThereWheneverTheVaultIs() = run {
        val (_, made, phone) = joined()
        join(phone, made.words)
        val next = JournalBench.launch(phone.driver, clock, Dispatchers.IO, phone.device, "Phone")
        val storage = next.household.storage()!!
        assertEquals(base, storage.origin)
        assertEquals(2L, HttpJournalStorage(client, base, made.vault, storage.deviceToken).keyring().version)
    }

    /** A device that has a vault and no token of its storage, whatever took it away. */
    @Test
    fun aDeviceCutOffFromItsVaultStartsAgainWithAllItHolds() = run {
        val (tv, made, first) = joined()
        join(first, made.words)
        first.name("one", "One")
        first.secrets.remove(DevicePairStore.STORAGE_TOKEN)
        val phone = JournalBench.launch(first.driver, clock, Dispatchers.IO, first.device, "Phone")
        assertEquals(JoinReading.Refused(RestoreOutcome.HAS_VAULT), read(phone, made.words), "nobody asked to give the vault up")

        val found = (read(phone, made.words, isInPlace = true) as JoinReading.Found).vault
        assertEquals(listOf("Living room"), found.devices.map { it.name }, "its former place goes by itself")
        val token = (found.use { it.join(DeviceDescription("Phone", "android"), emptySet()) } as JoinOutcome.Done).deviceToken
        assertEquals(token, phone.household.storage()?.deviceToken)
        assertEquals(listOf("Living room" to true, "Phone" to false, "Phone" to true), phone.household.members().map { it.name to it.isActive })
        settle(phone, HttpJournalStorage(client, base, made.vault, token))
        settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))
        assertEquals(OverlayValue.Text("One"), tv.nameOf("one"))
        assertEquals(JoinReading.Refused(RestoreOutcome.HAS_VAULT), read(phone, made.words, isInPlace = true), "it exchanges with the others")
    }

    /** The place in the vault it joins is not there yet: the one it has stays open, and all it does goes on. */
    @Test
    fun aVaultThatOpensStaysSoWhenLeavingItFails() = run {
        val (_, made, first) = joined()
        join(first, made.words)
        first.secrets.remove(DevicePairStore.STORAGE_TOKEN)
        val phone = JournalBench.launch(first.driver, clock, Dispatchers.IO, first.device, "Phone")
        val real = HttpRecoveryStorage(client, base)
        val cut = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = throw IOException("cut")
        }
        val refused = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = false
        }
        for (storage in listOf(cut, refused)) {
            val found = (JoinByWords(phone.database, phone.household, clock, Dispatchers.IO).read(storage, base, made.words, isInPlace = true) as JoinReading.Found).vault
            assertTrue(found.use { runCatching { it.join(DeviceDescription("Phone", "android"), emptySet()) } }.getOrNull() !is JoinOutcome.Done)
            assertEquals(VaultState.OPEN, phone.household.state())
            assertEquals(VaultState.OPEN, JournalBench.launch(phone.driver, clock, Dispatchers.IO, phone.device, "Phone").household.state())
            assertNotNull(phone.household.writing { it.keyring.version })
        }

        val found = (read(phone, made.words, isInPlace = true) as JoinReading.Found).vault
        assertTrue(found.use { it.join(DeviceDescription("Phone", "android"), emptySet()) } is JoinOutcome.Done)
        assertEquals(VaultState.OPEN, JournalBench.launch(phone.driver, clock, Dispatchers.IO, phone.device, "Phone").household.state())
    }

    /** The vault it joined is written down, and the app ends before its new pairs take the place of the former ones. */
    @Test
    fun theVaultJoinedOpensAtTheNextLaunchWhateverStoppedTheApp() = run {
        val (_, made, first) = joined()
        val token = (join(first, made.words) as JoinOutcome.Done).deviceToken
        val pairs = listOf(DevicePairStore.SEALING to DevicePairStore.ASIDE_SEALING, DevicePairStore.SIGNING to DevicePairStore.ASIDE_SIGNING)
        pairs.forEach { (inForce, aside) ->
            first.secrets.put(aside, first.secrets.get(inForce)!!)
            first.secrets.put(inForce, "11".repeat(32))
        }
        val signing = first.secrets.get(DevicePairStore.ASIDE_SIGNING)
        val next = JournalBench.launch(first.driver, clock, Dispatchers.IO, first.device, "Phone")
        assertEquals(VaultState.OPEN, next.household.state())
        assertEquals(listOf(signing, null), listOf(DevicePairStore.SIGNING, DevicePairStore.ASIDE_SIGNING).map { next.secrets.get(it) })
        assertEquals(token, next.household.storage()?.deviceToken)
    }

    /** Two devices started from one copied database: the same identifier, and keys of their own. */
    @Test
    fun aDeviceDoesNotTakeOutAnotherOneThatBearsTheIdentifierOfItsFormerTry() = run {
        val (_, made, phone) = joined()
        val twin = device(PHONE, "Twin")
        assertTrue(join(phone, made.words) is JoinOutcome.Done)
        (read(twin, made.words) as JoinReading.Found).vault.close()
        val found = (read(twin, made.words) as JoinReading.Found).vault
        assertEquals(listOf("Living room", "Phone"), found.devices.map { it.name })
        assertTrue(found.use { it.join(DeviceDescription("Twin", "android"), emptySet()) } is JoinOutcome.Done)
        assertEquals(listOf(true, true, true), twin.household.members().map { it.isActive })
    }

    /** Only the answer that the storage took the keyring is lost. */
    @Test
    fun aLostAnswerToTheKeyringIsAskedForAgain() = run {
        val (_, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        val cut = object : RecoveryStorage by real {
            override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean {
                real.swapKeyring(vault, expected, inForce, next, recoveryToken)
                throw IOException("cut")
            }
        }
        assertTrue(join(phone, made.words, storage = cut) is JoinOutcome.Done)
        assertEquals(PHONE, phone.device)
        assertEquals(listOf("Living room", "Phone"), phone.household.members().map { it.name })
    }

    @Test
    fun theDevicesAreShownBeforeTheWordsSignAndThoseTakenOutHaveNoPlaceLeft() = run {
        val (tv, made, phone) = joined()
        val tvStorage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        val phoneStorage = HttpJournalStorage(client, base, made.vault, (join(phone, made.words) as JoinOutcome.Done).deviceToken)
        phone.name("two", "Two")
        settle(phone, phoneStorage)
        phone.name("late", "Late")
        phone.seal()

        val third = device("00000000-0000-4000-8000-0000000000d4", "Bedroom")
        val asked = seen.size
        val found = (read(third, made.words) as JoinReading.Found).vault
        assertEquals(listOf("Living room" to "android-tv", "Phone" to "android"), found.devices.map { it.name to it.platform })
        assertTrue(seen.drop(asked).none { it.startsWith("PUT") || it.startsWith("DELETE") })
        assertEquals(VaultState.NONE, third.household.state())
        val token = (found.use { vault -> vault.join(DeviceDescription("Bedroom", "fire-tv"), setOf(vault.devices.last().id)) } as JoinOutcome.Done).deviceToken

        assertTrue(runCatching { phoneStorage.append(phone.journal.sealed(10).map { it.bytes }) }.isFailure, "the storage refuses it at once")
        val thirdStorage = HttpJournalStorage(client, base, made.vault, token)
        settle(third, thirdStorage)
        settle(tv, tvStorage)
        for (device in listOf(third, tv)) {
            assertEquals(listOf(true, false, true), device.household.members().map { it.isActive })
            assertEquals(listOf(OverlayValue.Text("Two"), null), listOf(device.nameOf("two"), device.nameOf("late")), "what it had told stays")
        }
    }

    /** The storage refuses a lost device before anything else, for it could put a keyring of its own in the way. A cut then leaves the vault as it was, and the next try goes on. */
    @Test
    fun aCutAfterADeviceWasRefusedLeavesItToTheNextTry() = run {
        val (tv, made, phone) = joined()
        val phoneStorage = HttpJournalStorage(client, base, made.vault, (join(phone, made.words) as JoinOutcome.Done).deviceToken)
        val real = HttpRecoveryStorage(client, base)
        val cut = object : RecoveryStorage by real {
            override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices {
                real.keepOnly(vault, kept, version, hash, noise, recoveryToken)
                throw IOException("cut")
            }
        }
        val third = device("00000000-0000-4000-8000-0000000000d4", "Bedroom")
        assertEquals(JoinOutcome.Refused(RestoreOutcome.OTHERS_MAY_BE_OUT), join(third, made.words, storage = cut, without = setOf("Phone")))
        assertTrue(runCatching { phoneStorage.keyring() }.isFailure, "the lost device is out")
        assertEquals(VaultState.NONE, third.household.state())

        val found = (read(third, made.words) as JoinReading.Found).vault
        assertEquals(listOf("Living room", "Phone"), found.devices.map { it.name }, "it still has its place in the vault, for the user to see")
        assertTrue(found.use { vault -> vault.join(DeviceDescription("Bedroom", "fire-tv"), setOf(vault.devices.last().id)) } is JoinOutcome.Done)
        settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))
        assertEquals(listOf("Living room" to true, "Phone" to false), tv.household.members().map { it.name to it.isActive }.take(2))
    }

    /** One of before it could cut devices off all at once, and of before it compared the keyring that the words saw: what it would do is not known, so that it is asked for nothing. */
    @Test
    fun aStorageThatIsTooOldIsSaidToBeSoAndLeftAsItWas() = run {
        val (_, made, phone) = joined()
        val first = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        val before = first.keyring().bytes
        val asked = mutableListOf<String>()
        val old = HttpClient(OkHttp)
        old.plugin(HttpSend).intercept { request ->
            asked += "${request.method.value} ${request.url.encodedPath.substringAfterLast('/')}"
            // This server answers itself, as it does for what it knows nothing of.
            if (request.url.encodedPath.endsWith("/kept-devices")) request.url.encodedPath += "-unknown"
            execute(request)
        }
        old.use { assertEquals(JoinOutcome.Refused(RestoreOutcome.STORAGE_TOO_OLD), join(phone, made.words, storage = HttpRecoveryStorage(it, base), without = setOf("Living room"))) }
        assertEquals("PUT kept-devices", asked.last())
        assertTrue(asked.none { it.startsWith("DELETE") }, "$asked")
        assertTrue(before.contentEquals(first.keyring().bytes), "nobody lost its token")
        assertEquals(VaultState.NONE, phone.household.state())
        assertTrue(join(phone, made.words) is JoinOutcome.Done, "once it is updated")
    }

    /** The one device there was is lost, and what it told is in a snapshot that it made: nobody else is left to publish it again. */
    @Test
    fun whatALostDeviceAloneHadToldIsTakenOver() = run {
        val (tv, made, phone) = joined()
        val tvStorage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        tv.name("one", "One")
        settle(tv, tvStorage)
        tv.sql("UPDATE snapshot_read SET entry_count = 100000")
        tv.name("two", "Two")
        settle(tv, tvStorage)
        assertEquals(1L, signedEpoch(tvStorage.readSince(null, 1).snapshot!!.header))
        tv.name("three", "Three")
        settle(tv, tvStorage)

        val token = (join(phone, made.words, without = setOf("Living room")) as JoinOutcome.Done).deviceToken
        val phoneStorage = HttpJournalStorage(client, base, made.vault, token)
        settle(phone, phoneStorage)
        assertEquals(listOf("One", "Two", "Three").map { OverlayValue.Text(it) }, listOf("one", "two", "three").map { phone.nameOf(it) })
        assertEquals(2L, signedEpoch(phoneStorage.readSince(null, 1).snapshot!!.header), "one of its own takes the place of the other")
        assertEquals(listOf("Living room" to false, "Phone" to true), phone.household.members().map { it.name to it.isActive })
    }

    private fun JournalBench.versions() = texts("SELECT version || '' FROM keyring ORDER BY version")

    /** The devices of the names [without] lose their place by it. */
    private suspend fun JournalBench.newCode(words: String, storage: RecoveryStorage, without: Set<String> = emptySet()) =
        (household.prepareNewCode(words, CodeStorage(storage, base)) as NewCodeReading.Ready).code.run { withdrawing(devices.filter { it.name in without }.mapTo(HashSet()) { it.id }) }

    private fun NewVault.answer() = asked.map { words[it - 1] }

    private fun tokenOf(words: String) = (RecoveryCode.read(words) as RecoveryCode.Reading.Valid).entropy.use { entropy ->
        RecoveryKeys.of(entropy).use { keys -> keys.storeToken(StorageOrigin(base)).use { secret -> secret.read { it.copyOf() } } }
    }

    @Test
    fun aNewCodeTakesThePlaceOfTheFormerOnTheStorageToo() = run {
        val (tv, made, phone) = joined()
        val phoneToken = (join(phone, made.words) as JoinOutcome.Done).deviceToken
        val tvStorage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        settle(tv, tvStorage)
        tv.name("one", "One")
        tv.seal()
        val real = HttpRecoveryStorage(client, base)
        val asked = seen.size
        val code = tv.newCode(made.words, real)
        val changed = code.words.joinToString(" ")
        assertEquals(asked, seen.size, "nothing is asked before the words are typed")
        assertEquals(WordsCheck.WRONG, code.confirm(listOf("fictive")))
        assertEquals(asked, seen.size)
        assertEquals(WordsCheck.MADE, code.confirm(code.answer()))

        val requests = seen.drop(asked)
        assertEquals(listOf("PUT"), requests.map { it.substringBefore(' ') }, "the keyring and the token in one request")
        assertFalse(changed.split(" ").zipWithNext().any { (a, b) -> "$a $b" in requests.single() })
        assertFalse(Base64.getUrlEncoder().withoutPadding().encodeToString(tokenOf(changed)) in requests.single(), "its hash alone")
        assertEquals(listOf(null, made.vault), listOf(real.findVault(tokenOf(made.words)), real.findVault(tokenOf(changed))))

        // The vault goes on: what waited is sealed again, the snapshot is of the new key, and the other device follows.
        settle(tv, tvStorage)
        assertEquals(3L, signedEpoch(tvStorage.readSince(null, 1).snapshot!!.header))
        settle(phone, HttpJournalStorage(client, base, made.vault, phoneToken))
        assertEquals(OverlayValue.Text("One"), phone.nameOf("one"))
        assertEquals("3", phone.versions().last())
        val third = device("00000000-0000-4000-8000-0000000000d4", "Bedroom")
        assertEquals(JoinReading.UnknownWords, join(third, made.words))
        assertTrue(join(third, changed) is JoinOutcome.Done)
        assertEquals(NewCodeReading.OtherWords, tv.household.prepareNewCode(made.words, CodeStorage(real, base)))
    }

    /** Whoever is not to have the new key is refused before it is signed, and stays out though the words are those of before in the end. */
    @Test
    fun aDeviceThatLeavesWithTheFormerWordsIsRefusedByTheStorageFirst() = run {
        for (isTaken in listOf(true, false)) {
            val tv = device("00000000-0000-4000-8000-0000000000e$isTaken".replace("true", "1").replace("false", "2"), "Living room")
            val phone = device("00000000-0000-4000-8000-0000000000f$isTaken".replace("true", "1").replace("false", "2"), "Phone")
            val made = tv.makeVaultOn(client, base)
            val token = (join(phone, made.words) as JoinOutcome.Done).deviceToken
            val tvStorage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
            settle(tv, tvStorage)
            val real = HttpRecoveryStorage(client, base)
            var cutFirst = false
            val storage = object : RecoveryStorage by real {
                override suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean {
                    cutFirst = runCatching { HttpSyncStore(client, base, made.vault, token).keyring() }.isFailure
                    return isTaken && real.changeCode(vault, expected, next, recoveryToken, newTokenHash)
                }
            }
            tv.newCode(made.words, storage, without = setOf("Phone")).use { code ->
                assertEquals(if (isTaken) WordsCheck.MADE else WordsCheck.FORMER_STAY, code.confirm(code.answer()))
            }
            assertTrue(cutFirst)
            settle(tv, tvStorage)
            assertEquals(listOf("Living room" to true, "Phone" to false), tv.household.members().map { it.name to it.isActive })
            assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE key = 'vault_leaving_devices'"))
        }
    }

    /** What is wrong is the storage: the user has something else to do than to start again. */
    @Test
    fun aStorageThatCannotRefuseADeviceIsToldApart() = run {
        val (tv, made, phone) = joined()
        assertTrue(join(phone, made.words) is JoinOutcome.Done)
        settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))
        val old = object : RecoveryStorage by HttpRecoveryStorage(client, base) {
            override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices = KeptDevices.StorageTooOld
            override suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean = error("asked")
        }
        tv.newCode(made.words, old, without = setOf("Phone")).use { assertEquals(WordsCheck.STORAGE_TOO_OLD, it.confirm(it.answer())) }
    }

    /** The storage took the new words and nobody was told; then nothing answers at all, before or after it took them. */
    @Test
    fun aLostAnswerLeavesOneCodeInForceAndTheNewWordsShown() = run {
        val tv = device()
        val made = tv.makeVaultOn(client, base)
        val real = HttpRecoveryStorage(client, base)
        var words = made.words
        var isAnswering = true
        var isArriving = true
        val cut = object : RecoveryStorage by real {
            override suspend fun findVault(recoveryToken: ByteArray): String? = if (isAnswering) real.findVault(recoveryToken) else throw IOException("cut")
            override suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean {
                if (isArriving) real.changeCode(vault, expected, next, recoveryToken, newTokenHash)
                throw IOException("cut")
            }
        }
        tv.newCode(words, cut).use { code ->
            words = code.words.joinToString(" ")
            assertEquals(WordsCheck.MADE, code.confirm(code.answer()), "the new token is known")
        }
        assertEquals(listOf("1", "2"), tv.versions())

        // It never arrived: the former words are still those of the vault, here and there.
        isArriving = false
        tv.newCode(words, cut).use { code ->
            assertEquals(WordsCheck.UNANSWERED, code.confirm(code.answer()))
            assertEquals(24, code.words.size)
            assertEquals(listOf("1", "2") to made.vault, tv.versions() to real.findVault(tokenOf(words)))
        }

        // It arrived, and the storage is gone since: the exchange brings it back, and typing again says so.
        isArriving = true
        isAnswering = false
        tv.newCode(words, cut).use { code ->
            assertEquals(WordsCheck.UNANSWERED, code.confirm(code.answer()))
            assertEquals(listOf("1", "2"), tv.versions())
            assertEquals(null, real.findVault(tokenOf(words)))
            words = code.words.joinToString(" ")
            assertEquals(WordsCheck.UNANSWERED, code.confirm(code.answer()), "asked again, with the same keyring")
            settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))
            assertEquals(listOf("1", "2", "3"), tv.versions())
            // Another change follows it before the words are typed again: they are those of the vault all the same.
            assertTrue(join(device(PHONE, "Phone"), words) is JoinOutcome.Done)
            settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))
            assertEquals(listOf("1", "2", "3", "4"), tv.versions())
            assertEquals(WordsCheck.MADE, code.confirm(code.answer()))
        }
        assertEquals(made.vault, real.findVault(tokenOf(words)))
        assertTrue(tv.household.prepareNewCode(words, storage = null) is NewCodeReading.Ready)
    }

    /** The exchange may publish that they are out before the words are typed again: the user, who wrote the new ones down, is to throw them away. */
    @Test
    fun theFormerWordsStayOnceTheRemovalAloneWasPublishedAfterAnAnswerThatNeverCame() = run {
        val (tv, made, phone) = joined()
        assertTrue(join(phone, made.words) is JoinOutcome.Done)
        val tvStorage = HttpJournalStorage(client, base, made.vault, made.deviceToken)
        settle(tv, tvStorage)
        val real = HttpRecoveryStorage(client, base)
        val cut = object : RecoveryStorage by real {
            override suspend fun findVault(recoveryToken: ByteArray): String? = throw IOException("cut")
            override suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean = throw IOException("cut")
        }
        tv.newCode(made.words, cut, without = setOf("Phone")).use { code ->
            assertEquals(WordsCheck.UNANSWERED, code.confirm(code.answer()))
            settle(tv, tvStorage)
            assertEquals(false, tv.household.members().single { it.name == "Phone" }.isActive)
            assertEquals(WordsCheck.FORMER_STAY, code.confirm(code.answer()))
            assertEquals(listOf(made.vault, null), listOf(made.words, code.words.joinToString(" ")).map { real.findVault(tokenOf(it)) })
        }
        assertTrue(tv.household.prepareNewCode(made.words, storage = null) is NewCodeReading.Ready)
    }

    /** The app stops between the storage and the database. */
    @Test
    fun aCodeThatTheStorageAloneHasComesWithTheNextExchange() = run {
        val tv = device()
        val made = tv.makeVaultOn(client, base)
        val code = tv.newCode(made.words, HttpRecoveryStorage(client, base))
        val changed = code.words.joinToString(" ")
        tv.sql("CREATE TRIGGER fail_here BEFORE UPDATE ON vault BEGIN SELECT RAISE(ABORT, 'fictive'); END")
        assertTrue(runCatching { code.confirm(code.answer()) }.isFailure)
        code.close()
        tv.sql("DROP TRIGGER fail_here")
        assertEquals(listOf("1"), tv.versions())
        settle(tv, HttpJournalStorage(client, base, made.vault, made.deviceToken))
        assertEquals(listOf("1", "2"), tv.versions())
        assertEquals(NewCodeReading.OtherWords, tv.household.prepareNewCode(made.words, storage = null))
        assertTrue(tv.household.prepareNewCode(changed, storage = null) is NewCodeReading.Ready)
    }

    /** Another device changed the vault, and this one does not know yet. */
    @Test
    fun aCodeThatTheStorageRefusesChangesNothing() = run {
        val (tv, made, phone) = joined()
        val real = HttpRecoveryStorage(client, base)
        val code = tv.newCode(made.words, real)
        assertTrue(join(phone, made.words) is JoinOutcome.Done)
        assertEquals(WordsCheck.FORMER_STAY, code.confirm(code.answer()))
        code.close()
        assertEquals(listOf("1"), tv.versions())
        assertEquals(made.vault, real.findVault(tokenOf(made.words)))
        assertTrue(tv.household.prepareNewCode(made.words, storage = null) is NewCodeReading.Ready)
    }

    @Test
    fun aFailureSaysNeitherTheTokenNorTheVault() = run {
        val (_, made, phone) = joined()
        val token = (RecoveryCode.read(made.words) as RecoveryCode.Reading.Valid).entropy.use { entropy ->
            RecoveryKeys.of(entropy).use { keys -> keys.storeToken(StorageOrigin(base)).use { it.read(Base64.getUrlEncoder().withoutPadding()::encodeToString) } }
        }
        val failing = HttpClient(OkHttp)
        failing.plugin(HttpSend).intercept { request -> throw IOException("no route to ${request.url} with ${request.headers[HttpHeaders.Authorization]}") }
        val failure = runCatching { join(phone, made.words, storage = HttpRecoveryStorage(failing, base)) }.exceptionOrNull()!!
        failing.close()
        val said = generateSequence(failure) { it.cause }.joinToString { it.toString() }
        assertFalse(token in said || made.vault in said || "127.0.0.1" in said, said)
        assertEquals(VaultState.NONE, phone.household.state())
    }
}
