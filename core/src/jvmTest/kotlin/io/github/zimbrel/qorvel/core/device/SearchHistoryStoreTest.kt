package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.log.CrashReport
import io.github.zimbrel.qorvel.core.log.Journal
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/** Fictive searches only. */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchHistoryStoreTest {

    private val driver = inMemoryDriver()
    private val clock = FixedClock(FIXED_INSTANT)
    private val settings = DeviceSettingStore(createDatabase(driver), clock)
    private val store = SearchHistoryStore(settings)

    @AfterTest
    fun closeDriver() = driver.close()

    private suspend fun shown(profile: String = "p1", showsAdults: Boolean = false) = store.follow(profile, showsAdults).first()

    private fun add(vararg texts: String, profile: String = "p1", showsAdults: Boolean = false) = texts.forEach { store.add(profile, it, showsAdults) }

    @Test
    fun theLastSearchComesFirst() = runTest {
        assertEquals(emptyList(), shown())
        add("rugby", "journal", "cuisine")
        assertEquals(listOf("cuisine", "journal", "rugby"), shown())
        add("rugby")
        assertEquals(listOf("rugby", "cuisine", "journal"), shown(), "once, and first again")
    }

    @Test
    fun theSameSearchIsKeptOnceAsItWasTypedLast() = runTest {
        add("Météo", "rugby", "meteo ")
        assertEquals(listOf("meteo", "rugby"), shown())
        add("MÉTÉO")
        assertEquals(listOf("MÉTÉO", "rugby"), shown())
    }

    @Test
    fun whatIsTooShortToLookForIsNotKept() = runTest {
        add("", "  ", "é", "-", "a-", "ab")
        assertEquals(listOf("ab"), shown())
    }

    @Test
    fun aLongTextIsCut() = runTest {
        add("ab " + "x".repeat(500))
        assertEquals(SearchHistoryStore.LONGEST, shown().single().length)
        add("ab " + "x".repeat(600))
        assertEquals(1, shown().size, "the same once cut")
    }

    @Test
    fun tenOfEachKindAreKept() = runTest {
        (1..12).forEach { add("usual $it") }
        (1..12).forEach { add("late $it", showsAdults = true) }
        assertEquals((12 downTo 3).map { "usual $it" }, shown(), "the others take no place of theirs")
        assertEquals((12 downTo 3).map { "late $it" }, shown(showsAdults = true), "ten in all")
    }

    @Test
    fun whatWasSearchedWithTheAdultChannelsIsShownWithThemAlone() = runTest {
        add("rugby")
        add("secret", showsAdults = true)
        assertEquals(listOf("rugby"), shown())
        assertEquals(listOf("secret", "rugby"), shown(showsAdults = true))
        assertEquals(listOf("rugby"), shown(), "hidden again")
    }

    @Test
    fun theLastTimeItWasSearchedTellsWhetherItIsShown() = runTest {
        add("news", showsAdults = true)
        add("News")
        assertEquals(listOf("News"), shown(), "done again without them")
        add("news", showsAdults = true)
        assertEquals(emptyList(), shown(), "done again with them")
    }

    @Test
    fun oneIsRemovedAndTheOthersStay() = runTest {
        add("rugby", "Météo", "journal")
        store.remove("p1", "meteo")
        store.remove("p1", "nothing like it")
        assertEquals(listOf("journal", "rugby"), shown())
        store.remove("p1", "rugby")
        store.remove("p1", "journal")
        assertNull(settings.get("search_history:p1"))
    }

    @Test
    fun allAreForgottenEvenThoseThatAreNotShown() = runTest {
        add("rugby")
        add("secret", showsAdults = true)
        store.clear("p1")
        assertEquals(emptyList(), shown(showsAdults = true))
        assertNull(settings.get("search_history:p1"))
    }

    @Test
    fun eachProfileHasItsOwn() = runTest {
        add("rugby")
        add("dessins", profile = "p2")
        assertEquals(listOf("rugby") to listOf("dessins"), shown("p1") to shown("p2"))
        store.clear("p1")
        assertEquals(emptyList<String>() to listOf("dessins"), shown("p1") to shown("p2"))
    }

    @Test
    fun whatCannotBeReadIsNoSearch() = runTest {
        for (kept in listOf("", "{", "[1]", "{\"t\":\"rugby\"}", "[{\"a\":true}]")) {
            settings.put("search_history:p1", kept)
            assertEquals(emptyList(), shown(showsAdults = true), kept)
        }
        add("rugby")
        assertEquals(listOf("rugby"), shown())
        settings.put("search_history:p1", "[{\"t\":\"rugby\",\"later\":1}]")
        assertEquals(listOf("rugby"), shown(), "that of a later version")
    }

    private fun TestScope.histories(onFailure: (Exception) -> Unit = { throw it }, store: suspend () -> SearchHistoryStore = { this@SearchHistoryStoreTest.store }) =
        SearchHistories(this, coroutineContext[ContinuationInterceptor]!!, store, onFailure)

    @Test
    fun twoAskedForAtOnceAreBothKept() = runTest {
        // Each on any thread: they would otherwise read the same list and write over one another.
        val history = SearchHistories(this, Dispatchers.Default, { store }, { throw it }).of("p1", showsAdults = false)
        (1..8).forEach { history.add("search $it") }
        assertEquals((8 downTo 1).map { "search $it" }, history.recent.first { it.size == 8 })
    }

    @Test
    fun theScreenIsToldOfEachChange() = runTest {
        val history = histories().of("p1", showsAdults = false)
        val told = mutableListOf<List<String>>()
        val following = launch { history.recent.toList(told) }
        advanceUntilIdle()
        for (change in listOf({ history.add("rugby") }, { history.add("journal") }, { history.remove("rugby") }, { history.clear() })) {
            change()
            advanceUntilIdle()
        }
        following.cancelAndJoin()
        assertEquals(listOf(emptyList(), listOf("rugby"), listOf("journal", "rugby"), listOf("journal"), emptyList()), told)
    }

    /** What the app logs, and what a crash in the middle of a search takes of it. */
    @Test
    fun whatIsLoggedOfAFailureNamesNoSearch() = runTest {
        val journal = Journal({ emptyList() }, clock)
        val history = histories(onFailure = { journal.add("graph", "search history failed: ${it::class.simpleName}") }, store = { error("no database for zebrafilm") }).of("p1", showsAdults = false)
        history.add("zebrafilm")
        history.remove("zebrafilm")
        advanceUntilIdle()
        assertEquals(emptyList(), history.recent.first())
        assertEquals(3, journal.lines().size)
        val report = CrashReport.render(IllegalStateException("zebrafilm"), "main", FIXED_INSTANT, "0.1", "light", "Fictive", journal.lines() + "${SearchEntry("zebrafilm")}", journal::clean)
        assertTrue("search history failed" in report)
        assertFalse("zebrafilm" in report, report)
    }
}
