package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState
import io.github.zimbrel.qorvel.core.backup.AutomaticBackupState.Failure
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is told of the automatic backups, on the screen and in the journal. */
@OptIn(ExperimentalCoroutinesApi::class)
class BackupNewsTest {
    private val at = Instant.parse("2026-07-14T18:30:00Z")
    private val told = mutableListOf<String>()
    private val news = BackupNews({ told += "${it.message}" }) { told += it }

    /** As the app comes back in front: what is followed starts from the last failure. */
    private suspend fun TestScope.inFront(vararg states: AutomaticBackupState) {
        val kept = MutableStateFlow(states.first())
        val following = launch { news.follow(kept) }
        for (state in states) {
            kept.value = state
            runCurrent()
            assertEquals(state, news.state.value)
        }
        following.cancelAndJoin()
    }

    /** A word for the log, each time that something else goes wrong: neither a folder nor a file. */
    @Test
    fun whyTheBackupsStoppedIsToldOnceUntilTheyGoOn() = runTest {
        inFront(AutomaticBackupState(at, Failure.FOLDER), AutomaticBackupState(null, Failure.FOLDER), AutomaticBackupState(at, Failure.CLOCK), AutomaticBackupState(at), AutomaticBackupState(at, Failure.CLOCK))
        assertEquals(listOf("FOLDER", "CLOCK", "CLOCK"), told)
    }

    @Test
    fun aFailureIsNotToldAgainEachTimeTheAppComesBack() = runTest {
        repeat(3) { inFront(AutomaticBackupState(at, Failure.FOLDER)) }
        assertEquals(listOf("FOLDER"), told)
        inFront(AutomaticBackupState(at), AutomaticBackupState(at, Failure.FOLDER))
        assertEquals(listOf("FOLDER", "FOLDER"), told)
    }

    @Test
    fun whatNobodyForesawIsShownAndToldOnce() = runTest {
        inFront(AutomaticBackupState(at))
        repeat(3) { news.failed(IllegalStateException("locked")) }
        assertEquals(AutomaticBackupState(at, Failure.OTHER), news.state.value)
        inFront(AutomaticBackupState(at, Failure.OTHER))
        news.failed(IllegalStateException("locked"))
        assertEquals("one line for the failure, that says what it is", listOf("locked"), told)
        news.failed(IOException("full"))
        assertEquals(listOf("locked", "full"), told)
        inFront(AutomaticBackupState(at))
        news.failed(IOException("full"))
        assertEquals(listOf("locked", "full", "full"), told)
    }

    /** The keys were lost, then the vault taken back by the words: what stopped the backups of before says nothing of the new ones. */
    @Test
    fun anotherDeviceStartsWithoutTheFailureOfTheFormerOne() = runTest {
        news.failed(IllegalStateException("locked"))
        assertEquals("nothing was known of the device yet", Failure.OTHER, news.lastOf("a1"))
        inFront(AutomaticBackupState(at, Failure.UNREADABLE))
        assertEquals(Failure.UNREADABLE, news.lastOf("a1"))
        assertEquals(null, news.lastOf("b2"))
        assertEquals(AutomaticBackupState(), news.state.value)
        inFront(AutomaticBackupState(at, Failure.UNREADABLE))
        assertEquals("it is another failure", listOf("locked", "UNREADABLE", "UNREADABLE"), told)
    }

    @Test
    fun backupsThatDoNotComeAreNotWaitedForWithoutEnd() = runTest {
        val late = LateBackups(MutableStateFlow(null), news.state)
        val asked = async { runCatching { late.isOwn() } }
        advanceTimeBy(1.minutes)
        assertTrue("it is given up", asked.isCompleted && asked.await().isFailure)
        news.failed(IllegalStateException("locked"))
        val again = async { runCatching { late.isOwn() } }
        runCurrent()
        assertTrue("it is known not to come", again.isCompleted && again.await().isFailure)
    }
}
