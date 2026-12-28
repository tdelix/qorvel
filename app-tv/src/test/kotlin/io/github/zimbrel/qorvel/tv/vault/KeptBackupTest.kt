package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState.Failure
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeptBackupTest {
    private val front = MutableStateFlow(false)
    private val id = MutableStateFlow<String?>(null)
    private val keeping = mutableListOf<String>()
    private val started = mutableListOf<String>()
    private val failures = mutableListOf<Exception>()
    private var isBroken = false

    private val kept = KeptBackup(front, { id }, { failures += it }) { device ->
        started += device
        if (isBroken) throw IllegalStateException("fictive")
        keeping += device
        try {
            awaitCancellation()
        } finally {
            keeping -= device
        }
    }

    @Test
    fun aBackupIsKeptOnceThereIsAVaultAndWhileTheAppIsInFrontAlone() = runTest {
        backgroundScope.launch { kept.follow() }
        id.value = "a1"
        runCurrent()
        assertEquals("the app is not in front", emptyList<String>(), started)
        id.value = null
        front.value = true
        runCurrent()
        assertEquals("there is nothing to keep", emptyList<String>(), started)
        id.value = "a1"
        runCurrent()
        assertEquals(listOf("a1"), keeping)
        id.value = "b2"
        runCurrent()
        assertEquals("it joined a vault under another name", listOf("b2"), keeping)
        front.value = false
        runCurrent()
        assertEquals(emptyList<String>(), keeping)
        front.value = true
        runCurrent()
        assertEquals(listOf("b2"), keeping)
        id.value = null
        runCurrent()
        assertEquals(emptyList<String>(), keeping)
    }

    @Test
    fun whatFailsIsTriedAgainLater() = runTest {
        backgroundScope.launch { kept.follow() }
        isBroken = true
        id.value = "a1"
        front.value = true
        runCurrent()
        assertEquals(1, failures.size)
        isBroken = false
        advanceTimeBy(4.minutes)
        assertEquals(1, started.size)
        advanceTimeBy(2.minutes)
        assertEquals(listOf("a1"), keeping)
    }

    /** A word for the log, each time that something else goes wrong: neither a folder nor a file. */
    @Test
    fun whyTheBackupsStoppedIsToldOnceUntilTheyGoOn() = runTest {
        val kept = MutableStateFlow(AutomaticBackupState())
        val shown = MutableStateFlow(AutomaticBackupState())
        val told = mutableListOf<String>()
        backgroundScope.launch { kept.toldTo(shown) { told += it } }
        val at = Instant.parse("2026-07-14T18:30:00Z")
        for (state in listOf(AutomaticBackupState(at, Failure.FOLDER), AutomaticBackupState(null, Failure.FOLDER), AutomaticBackupState(at, Failure.CLOCK), AutomaticBackupState(at), AutomaticBackupState(at, Failure.CLOCK))) {
            kept.value = state
            runCurrent()
            assertEquals(state, shown.value)
        }
        assertEquals(listOf("FOLDER", "CLOCK", "CLOCK"), told)
    }
}
