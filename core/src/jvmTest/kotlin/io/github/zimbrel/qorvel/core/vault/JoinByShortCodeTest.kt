package io.github.zimbrel.qorvel.core.vault

import app.cash.sqldelight.db.SqlDriver
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.PairingHost
import io.github.zimbrel.qorvel.core.crypto.ShortCode
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.sync.AdmitOutcome
import io.github.zimbrel.qorvel.core.sync.DEVICE
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.PHONE
import io.github.zimbrel.qorvel.core.sync.rig.RIG_CREATION_CODE
import io.github.zimbrel.qorvel.core.sync.rig.deviceDriver
import io.github.zimbrel.qorvel.core.sync.rig.makeVaultOn
import io.github.zimbrel.qorvel.server.RunningServer
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.syncclient.HttpJournalStorage
import io.github.zimbrel.qorvel.syncclient.HttpPairedStorage
import io.github.zimbrel.qorvel.syncclient.PairingClient
import io.github.zimbrel.qorvel.syncclient.PairingEnded
import io.github.zimbrel.qorvel.syncclient.PairingSlot
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** A device without a camera joins by the short code that a device of the vault shows, on the real server. Fictive values only. */
class JoinByShortCodeTest {
    private val data = Files.createTempDirectory("qorvel-code-")
    private val server: RunningServer = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = data, creationCode = RIG_CREATION_CODE), host = "127.0.0.1")
    private val base = "http://127.0.0.1:${runBlocking { server.port() }}"
    private val client = HttpClient(OkHttp)
    private val clock = SettableClock(Clock.System.now())
    private val drivers = mutableListOf<SqlDriver>()
    private val storage = HttpPairedStorage(client, base, pairing = PairingClient(client, base, pollMillis = 100))

    @AfterTest
    fun stop() {
        client.close()
        server.stop()
        drivers.forEach { it.close() }
        data.toFile().deleteRecursively()
    }

    private fun run(body: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(60_000) { body() } }

    private suspend fun device(id: String, name: String) = JournalBench.launch(deviceDriver(data).also { drivers += it }, clock, Dispatchers.IO, id, name)

    /** The device of the vault, whose user is asked to compare the codes. */
    private inner class Host(val app: JournalBench, val vault: String, val token: String) {
        val pairing = PairingClient(client, base, token, pollMillis = 100)
        val code = ShortCode.draw()
        val mailbox = "${code.mailbox()}"

        /** It shows its code, and answers whoever typed it. */
        suspend fun answer(spoil: (ByteArray) -> ByteArray = { it }) = app.household.open()!!.use { opened ->
            val showing = PairingHost.showingShortCode(code, Identifier.parse(vault)!!, StorageOrigin(base), opened.keyring.body.devices, opened.author)
            pairing.fill(mailbox, PairingSlot.Response, spoil(showing.answer(pairing.waitSlot(mailbox, PairingSlot.Commitment))))
            showing.agree(pairing.waitSlot(mailbox, PairingSlot.Reveal))
        }
    }

    private suspend fun television(): Host {
        val app = device(DEVICE, "Living room")
        val made = app.makeVaultOn(client, base)
        return Host(app, made.vault, made.deviceToken).also { it.pairing.open(made.vault, it.mailbox) }
    }

    private suspend fun JournalBench.meet(code: String, origin: String = base, storage: GuestStorage = this@JoinByShortCodeTest.storage) =
        JoinByShortCode(database, household, clock, Dispatchers.IO).meet(storage, origin, code, DeviceDescription("Bedroom", "android-tv"))

    @Test
    fun aDeviceIsOfTheVaultOnceBothUsersSaidYes() = run {
        val tv = television()
        val bedroom = device(PHONE, "Bedroom")
        val answer = async { tv.answer() }
        val met = (bedroom.meet(tv.code.shown.lowercase()) as CodeReading.Met).device
        val host = answer.await()
        assertEquals(host.code, met.code)
        assertEquals(VaultState.NONE, bedroom.household.state())

        val joining = async { met.join() }
        val admitted = tv.app.engine(HttpJournalStorage(client, base, tv.vault, tv.token)).admit(host.accept()) { device, hash -> tv.pairing.approve(tv.vault, tv.mailbox, device, hash) }
        assertEquals(AdmitOutcome.ADMITTED, admitted)
        assertTrue(joining.await() is JoinOutcome.Done)
        met.close()
        assertEquals(VaultState.OPEN, bedroom.household.state())
        assertEquals(base, bedroom.household.storage()?.origin)
        assertEquals(CodeReading.Refused(RestoreOutcome.HAS_VAULT), bedroom.meet(tv.code.shown))
    }

    @Test
    fun aNoClosesTheMailboxAndJoinsNothing() = run {
        val tv = television()
        val bedroom = device(PHONE, "Bedroom")
        val answer = async { tv.answer() }
        val met = (bedroom.meet(tv.code.shown) as CodeReading.Met).device
        answer.await()
        met.refuse()
        assertFailsWith<PairingEnded> { tv.pairing.read(tv.mailbox, PairingSlot.Reveal) }
        assertFailsWith<IllegalStateException> { met.join() }
        assertEquals(VaultState.NONE, bedroom.household.state())
        assertEquals(1, tv.app.household.open()!!.use { it.keyring.body.devices.size })
    }

    @Test
    fun aCodeThatLeadsNowhereSaysWhy() = run {
        val bedroom = device(PHONE, "Bedroom")
        assertEquals(CodeReading.WrongCode, bedroom.meet("K7MP2 QX4Z0"))
        assertEquals(CodeReading.UnusableOrigin, bedroom.meet("K7MP2 QX4Z9", origin = "http://192.168.1.20"))
        assertEquals(CodeReading.Over, bedroom.meet("K7MP2 QX4Z9"), "nobody shows it")

        val tv = television()
        tv.pairing.close(tv.vault, tv.mailbox)
        assertEquals(CodeReading.Over, bedroom.meet(tv.code.shown), "it was closed")
        assertEquals(VaultState.NONE, bedroom.household.state())
    }

    @Test
    fun aCodeThatSomebodyElseUsedLeadsNowhere() = run {
        val tv = television()
        storage.commit(tv.mailbox, ByteArray(33) { 1 }, ByteArray(32))
        assertEquals(CodeReading.Over, device(PHONE, "Bedroom").meet(tv.code.shown))
    }

    @Test
    fun anAnswerThatNoDeviceGivesIsRefused() = run {
        val tv = television()
        val answer = async { runCatching { tv.answer(spoil = { ByteArray(it.size) }) } }
        assertEquals(CodeReading.Spoiled, device(PHONE, "Bedroom").meet(tv.code.shown))
        assertFailsWith<PairingEnded>("the other device waits for nobody") { tv.pairing.read(tv.mailbox, PairingSlot.Response) }
        answer.cancel()
    }

    /** The app is left while the other device has not answered yet. */
    @Test
    fun aWaitThatIsGivenUpClosesTheMailbox() = run {
        val tv = television()
        val bedroom = device(PHONE, "Bedroom")
        val meeting = launch { bedroom.meet(tv.code.shown) }
        tv.pairing.waitSlot(tv.mailbox, PairingSlot.Commitment)
        // Its answer may still be on its way to the one that left it.
        delay(500)
        meeting.cancelAndJoin()
        assertFailsWith<PairingEnded> { tv.pairing.read(tv.mailbox, PairingSlot.Commitment) }
        assertEquals(VaultState.NONE, bedroom.household.state())
    }

    /** The network fails before the token is asked for, then once it is there: the user says yes again, and the codes are not compared anew. */
    @Test
    fun aYesCanBeSaidAgainAfterAFailureOfTheNetwork() = run {
        val tv = television()
        val bedroom = device(PHONE, "Bedroom")
        val failing = mutableSetOf("enrol", "keyring")
        var enrolments = 0
        val cut = object : GuestStorage by storage {
            override suspend fun enrol(mailbox: String, enrolmentToken: ByteArray): String {
                if (failing.remove("enrol")) throw IOException("cut")
                enrolments++
                return storage.enrol(mailbox, enrolmentToken)
            }

            override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? {
                if (failing.remove("keyring")) throw IOException("cut")
                return storage.keyring(vault, deviceToken, version)
            }
        }
        val answer = async { tv.answer() }
        val met = (bedroom.meet(tv.code.shown, storage = cut) as CodeReading.Met).device
        val host = answer.await().accept()
        tv.app.engine(HttpJournalStorage(client, base, tv.vault, tv.token)).admit(host) { device, hash -> tv.pairing.approve(tv.vault, tv.mailbox, device, hash) }
        repeat(2) { assertFailsWith<IOException> { met.join() } }
        assertEquals(VaultState.NONE, bedroom.household.state())
        assertTrue(met.join() is JoinOutcome.Done)
        assertEquals(1, enrolments, "the storage gives its token once")
        assertEquals(VaultState.OPEN, bedroom.household.state())
    }
}
