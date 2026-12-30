package io.github.zimbrel.qorvel.tv.vault

import android.net.Uri
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.DevicesFrom
import io.github.zimbrel.qorvel.core.sync.StoppableExchange
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.TakenOut
import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.vault.VaultMember
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.junit.Assert.assertEquals
import org.junit.Test

/** Whatever may write something of the vault does it with no exchange under way. */
class ExchangeAsideTest {
    private val events = mutableListOf<String>()
    private val exchange = object : StoppableExchange {
        override suspend fun <T> whileStopped(change: suspend () -> T): T {
            events += "stop"
            return try {
                change()
            } finally {
                events += "go on"
            }
        }
    }

    private val out = TakenOut("Phone", isByThere = true, setOf("p"))

    private inner class Found : FoundVault {
        override val vault = "v"
        override val devices = emptyList<VaultDevice>()
        override val from = DevicesFrom.STORAGE
        override val takenOut = out

        override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean) = RestoreOutcome.RESTORED.also { events += "restore $without $isInPlace" }

        override fun close() {
            events += "close"
        }
    }

    private inner class Device : OtherDevice {
        override val code = "1234"
        override val origin = "o"
        override val asksUser = true

        override suspend fun join(): StringResource? = null.also { events += "join" }

        override suspend fun refuse() {
            events += "refuse"
        }

        override fun close() {
            events += "close"
        }
    }

    private val code = FakeQrToRead().apply {
        heard.complete(CodeOutcome.Met(Device()))
        byAddress = { CodeOutcome.Met(Device()) }
    }

    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome = PutOutcome.Done.also { events += "connect" }

        override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome = PutOutcome.Done.also { events += "connect by keys" }

        override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading = FoundReading.Found(Found()).also { events += "find" }

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting = Meeting.Met(Device()).also { events += "meet" }

        override suspend fun originOf(qrCode: String): CodeOrigin = CodeOrigin.Found("o").also { events += "origin" }

        override suspend fun scan(qrCode: String, isInPlace: Boolean): Meeting = Meeting.Met(Device()).also { events += "scan" }

        override suspend fun showCode(isInPlace: Boolean): CodeShowing = CodeShowing.Shown(code).also { events += "show" }

        override val hosts = flowOf(emptyList<VaultMember>())

        override suspend fun settleHost(host: String, isToLeave: Boolean) = Unit
    }.aside(exchange)

    private fun assertStoppedFor(vararg what: String, ask: suspend () -> Unit) {
        events.clear()
        runBlocking { ask() }
        assertEquals(listOf("stop", *what, "go on"), events)
    }

    @Test
    fun aVaultPutOnAStorageOrFoundThereStopsTheExchange() {
        assertStoppedFor("connect") { assertEquals(PutOutcome.Done, storages.connect("o", "c", "w", null, emptySet())) }
        assertStoppedFor("connect by keys") { assertEquals(PutOutcome.Done, storages.connect("o", "c", FakeKeys())) }
        lateinit var found: FoundVault
        assertStoppedFor("find") { found = (storages.find("o", "w", isInPlace = true) as FoundReading.Found).vault }
        assertEquals("what it says is not lost", out, found.takenOut)
        assertStoppedFor("restore [p] true") { assertEquals(RestoreOutcome.RESTORED, found.restore(setOf("p"), emptyMap(), emptySet(), isInPlace = true)) }
        events.clear()
        found.close()
        assertEquals(listOf("close"), events)
    }

    @Test
    fun aPlaceGivenByAShortCodeStopsTheExchange() {
        lateinit var device: OtherDevice
        assertStoppedFor("meet") { device = (storages.meet("o", "c", isInPlace = false) as Meeting.Met).device }
        assertStoppedFor("join") { device.join() }
        events.clear()
        runBlocking { device.refuse() }
        device.close()
        assertEquals(listOf("refuse", "close"), events)
    }

    /** The exchange stops for what is written, and goes on for as long as the code is on the screen. */
    @Test
    fun aPlaceGivenByAQrCodeStopsTheExchangeAsItIsWritten() {
        lateinit var device: OtherDevice
        events.clear()
        runBlocking { storages.originOf("q") }
        assertEquals("nothing is written before the user agrees", listOf("origin"), events)
        assertStoppedFor("scan") { device = (storages.scan("q", isInPlace = false) as Meeting.Met).device }
        assertStoppedFor("join") { device.join() }
        lateinit var shown: QrToRead
        assertStoppedFor("show") { shown = (storages.showCode(isInPlace = false) as CodeShowing.Shown).code }
        events.clear()
        val met = runBlocking { listOf(shown.listen(), shown.meetAt("o")) }.map { (it as CodeOutcome.Met).device }
        assertEquals(emptyList<String>(), events)
        met.forEach { assertStoppedFor("join") { it.join() } }
    }

    @Test
    fun aVaultTakenBackFromABackupStopsTheExchangeAsItIsWritten() {
        val restores = object : Restores {
            override suspend fun read(name: String, words: String): FoundReading = FoundReading.Found(Found())

            override suspend fun isOwn() = true

            override suspend fun place(): BackupPlace = BackupPlace.Own

            override suspend fun choose(folder: Uri) = false

            override suspend fun useOwn() = Unit

            override suspend fun files(): List<BackupFile>? = null

            override suspend fun backupPlace(): BackupPlace = BackupPlace.Own

            override suspend fun toKeep(): String? = null

            override suspend fun keep() = false
        }.aside(exchange)
        val found = runBlocking { (restores.read("f", "w") as FoundReading.Found).vault }
        assertEquals(emptyList<String>(), events)
        assertStoppedFor("restore [] false") { found.restore(emptySet(), emptyMap(), emptySet(), isInPlace = false) }
    }
}
