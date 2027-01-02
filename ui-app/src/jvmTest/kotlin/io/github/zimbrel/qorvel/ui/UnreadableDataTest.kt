package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.db.NewerDatabaseException
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.SetAsideException
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.sources.DataFailure
import io.github.zimbrel.qorvel.tv.sources.SourceState
import java.io.File
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Data that cannot be read: said, tried again, and replaced only once the viewer agreed. Fictive values only. */
class UnreadableDataTest {
    private val support = TestAppData()
    private val data get() = support.data
    private val database = File(support.folder, "qorvel.db")

    @AfterTest
    fun stop() = support.close()

    private fun test(body: suspend () -> Unit) = runBlocking { withTimeout(60_000) { body() } }

    private suspend fun unavailable() = data.sourceFlow.state.first { it is SourceState.Unavailable && !it.retrying } as SourceState.Unavailable

    /** What [this] tells in a while, whatever fails under it. */
    private suspend fun <T> Flow<T>.told(): List<T> = mutableListOf<T>().also { told -> withTimeoutOrNull(700) { onEach { told += it }.toList() } }

    @Test
    fun aDamagedDatabaseIsToldAndKeptUntilTheViewerAgreesToStartOver() = test {
        database.writeText("no database at all, ".repeat(400))
        data.sourceFlow.start("")
        assertEquals(DataFailure.DAMAGED, unavailable().reason)
        data.sourceFlow.retry()
        assertEquals(DataFailure.DAMAGED, unavailable().reason)
        assertEquals(0, support.setsAside, "never by itself")
        assertTrue(database.readText().startsWith("no database at all"))
        data.sourceFlow.startOver()
        assertIs<SourceState.Editing>(data.sourceFlow.state.first { it is SourceState.Editing })
        assertEquals(1, support.setsAside)
        assertTrue(File(support.folder, "aside.db").readText().startsWith("no database at all"), "kept apart")
        assertEquals(emptyList(), data.sources.await().all())
    }

    /** It is whole: nothing is to be done of it but to update the app. */
    @Test
    fun aDatabaseOfANewerVersionIsToldAndNeverSetAside() = test {
        DriverManager.getConnection("jdbc:sqlite:${database.path}").use { it.createStatement().execute("PRAGMA user_version = 1000000") }
        data.sourceFlow.start("")
        val told = unavailable().reason
        assertEquals(DataFailure.NEWER, told)
        assertFalse(told.canStartOver || told.canRetry)
        data.sourceFlow.startOver()
        data.sourceFlow.retry()
        assertEquals(DataFailure.NEWER, unavailable().reason)
        assertEquals(0, support.setsAside)
        assertTrue(database.exists())
    }

    /** The screens follow these with nothing around them: a failure that got out would close the app. */
    @Test
    fun nothingTheScreensFollowFailsWithTheDatabase() = test {
        val channel = Channel("s", "k")
        for (refused in listOf("", "effective_list", "epg_match")) {
            data.database.takeIf { refused.isNotEmpty() }?.await()
            support.refuses = { refused in it }
            data.liveGroups().told()
            data.hidesAdults().told()
            data.hiddenItems().told()
            data.guideGaps().told()
            data.viewers.all.told()
            data.sourceManager.kept.told().let { if (refused.isEmpty()) assertEquals(listOf(null), it, "told as unreadable") }
            assertTrue(data.onAir(channel, "en").told().all { it == OnAir.NOTHING })
            assertTrue(data.programmes(channel, "en").told().all { it.isEmpty() })
            data.guideOffers("s")
            data.channelNames("s")
            data.open()
            support.refuses = { false }
        }
    }

    @Test
    fun whatFailedIsToldByTheClassesOfThePlatformAndTheRoomThatIsLeft() {
        class SQLiteFullException : Exception()
        class SQLiteDatabaseCorruptException : Exception()
        fun told(failure: Throwable, isOpen: Boolean = false, free: Long = Long.MAX_VALUE) = dataFailure(IllegalStateException("opening", failure), isOpen) { free }
        assertEquals(DataFailure.DAMAGED, told(SQLiteDatabaseCorruptException()))
        assertEquals(DataFailure.DAMAGED_IN_USE, told(SQLiteDatabaseCorruptException(), isOpen = true))
        assertEquals(DataFailure.NOT_SET_ASIDE, told(SetAsideException()))
        assertEquals(DataFailure.NEWER, told(NewerDatabaseException()))
        assertEquals(DataFailure.NEWER, told(NewerDatabaseException(), free = 1_000), "room would change nothing")
        assertEquals(DataFailure.STORAGE_FULL, told(SQLiteFullException()))
        assertEquals(DataFailure.STORAGE_FULL, told(SQLException("[SQLITE_CANTOPEN]"), free = 1_000))
        assertEquals(DataFailure.OTHER, told(SQLException("[SQLITE_CANTOPEN]")))
    }
}
