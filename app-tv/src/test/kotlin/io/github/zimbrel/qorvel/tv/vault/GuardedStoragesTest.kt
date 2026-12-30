package io.github.zimbrel.qorvel.tv.vault

import android.net.Uri
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.backup.FormerBackups
import io.github.zimbrel.qorvel.core.vault.Confirmed
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.VaultMember
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Who may ask something of a storage or of a backup, whatever the screens show. */
@RunWith(RobolectricTestRunner::class)
class GuardedStoragesTest {
    private val done = mutableListOf<String>()
    private var isOpen = true

    private val vault = object : FoundVault by FakeRestores().Fake() {
        override suspend fun restore(without: Set<String>, confirmed: Confirmed, along: Set<String>, isInPlace: Boolean) = RestoreOutcome.RESTORED.also { done += "restore" }

        override fun close() {
            done += "close"
        }
    }
    private val device = object : OtherDevice {
        override val code = "123456"
        override val origin = "https://coffre.example.org"
        override val asksUser = true

        override suspend fun join(): StringResource? = null.also { done += "join" }

        override suspend fun refuse() {
            done += "refuse"
        }

        override fun close() {
            done += "close"
        }
    }
    private val code = FakeQrToRead().apply {
        heard.complete(CodeOutcome.Met(device))
        byAddress = { CodeOutcome.Met(device) }
    }
    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>) = PutOutcome.Done.also { done += "connect" }

        override suspend fun connect(origin: String, code: String, keys: FreshKeys): PutOutcome = PutOutcome.Done.also { done += "connect by keys" }

        override suspend fun find(origin: String, words: String, isInPlace: Boolean) = FoundReading.Found(vault).also { done += "find" }

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean) = Meeting.Met(device).also { done += "meet" }

        override suspend fun originOf(qrCode: String): CodeOrigin = CodeOrigin.Found("").also { done += "origin" }

        override suspend fun scan(qrCode: String, isInPlace: Boolean) = Meeting.Met(device).also { done += "scan" }

        override suspend fun showCode(isInPlace: Boolean): CodeShowing = CodeShowing.Shown(code).also { done += "show" }

        override val hosts = flowOf(emptyList<VaultMember>())

        override suspend fun settleHost(host: String, isToLeave: Boolean) {
            done += "settle"
        }
    }.guarded { isOpen }

    private suspend fun found() = (storages.find("", "", false) as FoundReading.Found).vault

    private suspend fun met() = (storages.meet("", "", false) as Meeting.Met).device

    private suspend fun scanned() = (storages.scan("", false) as Meeting.Met).device

    private suspend fun shown() = (storages.showCode(false) as CodeShowing.Shown).code

    private suspend fun assertRefused(name: String, ask: suspend () -> Any?) {
        done.clear()
        assertTrue(name, runCatching { ask() }.isFailure)
        assertEquals(name, emptyList<String>(), done)
    }

    private val restores = object : Restores {
        override suspend fun isOwn() = true

        override suspend fun place(): BackupPlace = BackupPlace.Own

        override suspend fun backupPlace(): BackupPlace = BackupPlace.Own

        override suspend fun choose(folder: Uri) = true.also { done += "choose" }

        override suspend fun useOwn() {
            done += "own"
        }

        override suspend fun files(): List<BackupFile>? = null.also { done += "files" }

        override suspend fun read(name: String, words: String) = FoundReading.Found(vault).also { done += "read" }

        override suspend fun toKeep(): String? = null

        override suspend fun keep() = true.also { done += "keep" }
    }.guarded { isOpen }

    @Test
    fun nothingIsTakenBackFromABackupForWhoeverMayNot() = runBlocking {
        val folder = Uri.EMPTY
        restores.files()
        restores.choose(folder)
        restores.useOwn()
        val found = (restores.read("", "") as FoundReading.Found).vault
        found.restore(emptySet(), emptyMap(), emptySet(), false)
        restores.keep()
        assertEquals(listOf("files", "choose", "own", "read", "restore", "keep"), done)
        isOpen = false
        assertRefused("files") { restores.files() }
        assertRefused("choose") { restores.choose(folder) }
        assertRefused("own") { restores.useOwn() }
        assertRefused("read") { restores.read("", "") }
        // It was open as the file was read.
        assertRefused("restore") { found.restore(emptySet(), emptyMap(), emptySet(), false) }
        assertRefused("keep") { restores.keep() }
        found.close()
        assertEquals(listOf("close"), done)
    }

    @Test
    fun theBackupsAreForWhoeverMayAlone() = runBlocking {
        val kept = FakeBackups()
        val backups = kept.guarded { isOpen }
        val former = FormerBackups(emptyList(), isReplaced = true)
        assertTrue(backups.choose(Uri.parse("content://fictive/usb")))
        isOpen = false
        val asks = listOf<suspend () -> Any?>(
            { backups.choose(Uri.EMPTY) }, { backups.useOwn() }, { backups.files() }, { backups.export() }, { backups.import("", "") }, { backups.delete(former) },
        )
        asks.forEachIndexed { at, ask -> assertTrue("$at", runCatching { ask() }.isFailure) }
        assertEquals(BackupPlace.Chosen("usb") to 0, kept.place() to kept.exports)
        assertTrue(kept.imports.isEmpty())
    }

    @Test
    fun whoeverMayDoesAllOfIt() = runBlocking {
        storages.connect("", "", "", null, emptySet())
        storages.connect("", "", FakeKeys())
        found().restore(emptySet(), emptyMap(), emptySet(), false)
        met().join()
        storages.settleHost("a1", isToLeave = true)
        assertEquals(listOf("connect", "connect by keys", "find", "restore", "meet", "join", "settle"), done)
        done.clear()
        scanned().join()
        (shown().listen() as CodeOutcome.Met).device.join()
        (shown().meetAt("") as CodeOutcome.Met).device.join()
        assertEquals(listOf("scan", "join", "show", "join", "show", "join"), done)
    }

    @Test
    fun nothingIsDoneForWhoeverMayNot() = runBlocking {
        val (found, met) = found() to met()
        val byCode = listOf(scanned(), (shown().listen() as CodeOutcome.Met).device, (shown().meetAt("") as CodeOutcome.Met).device)
        isOpen = false
        byCode.forEachIndexed { at, device -> assertRefused("join $at") { device.join() } }
        assertRefused("origin") { storages.originOf("") }
        assertRefused("scan") { storages.scan("", false) }
        assertRefused("show") { storages.showCode(false) }
        assertRefused("connect") { storages.connect("", "", "", null, emptySet()) }
        assertRefused("connect by keys") { storages.connect("", "", FakeKeys()) }
        assertRefused("find") { storages.find("", "", false) }
        assertRefused("meet") { storages.meet("", "", false) }
        // It was open as they were found: it is not any more.
        assertRefused("restore") { found.restore(emptySet(), emptyMap(), emptySet(), false) }
        assertRefused("join") { met.join() }
        assertRefused("settle") { storages.settleHost("a1", isToLeave = true) }
        // The keys go, and the other device is told.
        met.refuse()
        met.close()
        found.close()
        assertEquals(listOf("refuse", "close", "close"), done)
    }
}
