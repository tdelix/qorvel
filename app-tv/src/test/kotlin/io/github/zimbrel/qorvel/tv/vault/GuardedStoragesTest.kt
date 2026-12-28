package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who may ask something of a storage, whatever the screens show. */
class GuardedStoragesTest {
    private val done = mutableListOf<String>()
    private var isOpen = true

    private val vault = object : FoundVault by FakeRestores().Fake() {
        override suspend fun restore(without: Set<String>, isInPlace: Boolean) = RestoreOutcome.RESTORED.also { done += "restore" }

        override fun close() {
            done += "close"
        }
    }
    private val device = object : OtherDevice {
        override val code = "123456"

        override suspend fun join(): StringResource? = null.also { done += "join" }

        override suspend fun refuse() {
            done += "refuse"
        }

        override fun close() {
            done += "close"
        }
    }
    private val storages = object : Storages {
        override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>) = PutOutcome.Done.also { done += "connect" }

        override suspend fun find(origin: String, words: String, isInPlace: Boolean) = FoundReading.Found(vault).also { done += "find" }

        override suspend fun meet(origin: String, code: String, isInPlace: Boolean) = Meeting.Met(device).also { done += "meet" }
    }.guarded { isOpen }

    private suspend fun found() = (storages.find("", "", false) as FoundReading.Found).vault

    private suspend fun met() = (storages.meet("", "", false) as Meeting.Met).device

    private suspend fun assertRefused(name: String, ask: suspend () -> Any?) {
        done.clear()
        assertTrue(name, runCatching { ask() }.isFailure)
        assertEquals(name, emptyList<String>(), done)
    }

    @Test
    fun whoeverMayDoesAllOfIt() = runBlocking {
        storages.connect("", "", "", null, emptySet())
        found().restore(emptySet(), false)
        met().join()
        assertEquals(listOf("connect", "find", "restore", "meet", "join"), done)
    }

    @Test
    fun nothingIsDoneForWhoeverMayNot() = runBlocking {
        val (found, met) = found() to met()
        isOpen = false
        assertRefused("connect") { storages.connect("", "", "", null, emptySet()) }
        assertRefused("find") { storages.find("", "", false) }
        assertRefused("meet") { storages.meet("", "", false) }
        // It was open as they were found: it is not any more.
        assertRefused("restore") { found.restore(emptySet(), false) }
        assertRefused("join") { met.join() }
        // The keys go, and the other device is told.
        met.refuse()
        met.close()
        found.close()
        assertEquals(listOf("refuse", "close", "close"), done)
    }
}
