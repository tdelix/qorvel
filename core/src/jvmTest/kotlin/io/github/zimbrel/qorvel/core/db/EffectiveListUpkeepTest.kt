package io.github.zimbrel.qorvel.core.db

import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.DeviceSettingHlcStore
import io.github.zimbrel.qorvel.core.overlay.HybridLogicalClock
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.OverlayEditor
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.StreamRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import io.github.zimbrel.qorvel.core.overlay.Channel as ChannelItem

/** The lists of the profiles follow what they are made from, without being asked for. Fictive values only. */
@OptIn(ExperimentalCoroutinesApi::class)
class EffectiveListUpkeepTest {

    private val driver = RecordingDriver(inMemoryDriver())
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val settings = DeviceSettingStore(database, clock)
    private val vault = CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io)
    private val channels = ChannelStore(database, vault, io)
    private val editor = OverlayEditor(
        database, vault, HybridLogicalClock("device", clock, FIXED_INSTANT - 1.days, DeviceSettingHlcStore(settings, io)), io,
    )
    private val lists = EffectiveListStore(database, vault, io)
    private val upkeep = EffectiveListUpkeep(database, lists, io)
    private val classifier = ChannelClassifier(database, settings, io)

    init {
        listOf(ME, OTHER).forEach { addProfile(it) }
    }

    @AfterTest
    fun closeDriver() = driver.close()

    private fun addProfile(id: String) = database.profileQueries.transaction {
        driver.execute(null, "INSERT INTO profile (id, name, created_at, updated_at) VALUES ('$id', '$id', 1, 1)", 0)
    }

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest { body() }

    /** Keeps the lists until the test ends, as the app does. */
    private fun TestScope.keep(): Job = backgroundScope.launch { upkeep.asked().collect { upkeep.computeDue() } }

    private fun addSource(): String = SourceStore(database, clock).add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))

    /** An import as the app makes it: the channels are to be classified again. */
    private suspend fun import(source: String, count: Int = 2) {
        val read = (0 until count).map {
            ReadChannel("c$it", "Sport $it", number = null, groupKey = "g", logoUrl = null, stream = StreamRef.ProviderId("$it"))
        }
        channels.replaceCache(source, listOf(ReadCategory("g", "FR Sport", 0)), read)
    }

    private suspend fun addClassified(count: Int = 2): String = addSource().also {
        import(it, count)
        classifier.classifyDue()
    }

    private suspend fun shown(profile: String = ME) = lists.read(profile, ListGrouping.PROVIDER)

    private suspend fun isCurrent(profile: String = ME) = shown(profile)?.isCurrent

    /** The lists put in place since the last call. */
    private fun made(): Int = driver.statements.count { it.startsWith("UPDATE effective_list SET list_id") }.also { driver.statements.clear() }

    private fun item(source: String) = Delivered(ChannelItem(source, "c0"), "Sport 0", null)

    @Test
    fun theListOfEveryProfileIsMadeWhenASourceIsImported() = test {
        keep()
        runCurrent()

        val source = addClassified()
        runCurrent()

        assertEquals(listOf(2, 2), listOf(ME, OTHER).map { assertNotNull(shown(it)).channels.size })
        assertEquals(listOf<Boolean?>(true, true), listOf(ME, OTHER).map { isCurrent(it) })

        database.sourceQueries.transaction { SourceStore(database, clock).delete(source) }
        runCurrent()
        assertEquals(listOf(0, 0), listOf(ME, OTHER).map { assertNotNull(shown(it)).channels.size })
        assertEquals(listOf<Boolean?>(true, true), listOf(ME, OTHER).map { isCurrent(it) })
    }

    @Test
    fun whatAProfileDoesMakesItsOwnListAgainAndACorrectionThoseOfAll() = test {
        val source = addClassified()
        keep()
        runCurrent()
        made()

        editor.profile(ME).hide(item(source)).issued()
        runCurrent()
        assertEquals(1, made(), "the list of the other profile holds")
        assertEquals(listOf(1, 2), listOf(ME, OTHER).map { assertNotNull(shown(it)).channels.size })

        editor.household.correctChannel(item(source), GroupCorrection.InCountry("BE")).issued()
        runCurrent()
        assertEquals(2, made())
        assertEquals(listOf<Boolean?>(true, true), listOf(ME, OTHER).map { isCurrent(it) })
    }

    /** Each page of channels outdates the list: made again at each, it would be so dozens of times for nothing. */
    @Test
    fun aClassificationIsWaitedForAndTheListMadeOnce() = test {
        keep()
        runCurrent()
        val source = addSource()
        made()

        import(source)
        repeat(60) { page ->
            advanceTimeBy(1.seconds)
            database.transaction {
                database.classificationDueQueries.advance(after_key = "page $page", source_id = source)
                database.outdateLists()
            }
        }
        advanceTimeBy(1.seconds)
        assertEquals(0, made(), "nothing is made before the last page")

        database.classificationDueQueries.deleteBySource(source)
        runCurrent()
        assertEquals(2, made(), "once for each profile")
        assertEquals(listOf<Boolean?>(true, true), listOf(ME, OTHER).map { isCurrent(it) })
    }

    /** What plays holds the classification back, for hours at times: a new source does not wait for its end. */
    @Test
    fun aClassificationThatDoesNotMoveIsNotWaitedForLong() = test {
        keep()
        runCurrent()

        val source = addSource()
        import(source)
        advanceTimeBy(EffectiveListUpkeep.QUIET / 2)
        assertEquals(0, assertNotNull(shown()).channels.size)
        advanceTimeBy(EffectiveListUpkeep.QUIET)
        runCurrent()
        val places = assertNotNull(shown()).channels.values.map { it.place }
        assertEquals(listOf(CountryTheme(null, "other"), CountryTheme(null, "other")), places)
        assertEquals(true, isCurrent())

        // The same one again: a gesture of the viewer does not wait at all.
        val before = currentTime
        editor.profile(ME).hide(item(source)).issued()
        runCurrent()
        assertEquals(1, assertNotNull(shown()).channels.size)
        assertEquals(before, currentTime)

        // It goes on at last.
        classifier.classifyDue()
        runCurrent()
        assertEquals("sport", assertNotNull(shown()).channels.values.single().place.theme)
        assertEquals(true, isCurrent())
    }

    @Test
    fun nothingIsWrittenOnceEveryListHolds() = test {
        addClassified()
        keep()
        runCurrent()
        driver.statements.clear()

        upkeep.computeDue()
        advanceTimeBy(1.days)
        runCurrent()

        assertTrue(driver.statements.none { it.startsWith("INSERT") || it.startsWith("UPDATE") || it.startsWith("DELETE") }, "${driver.statements}")
    }

    @Test
    fun whatAKilledProcessLeftIsMadeAtTheNextStart() = test {
        addClassified()
        assertNull(shown())

        keep()
        runCurrent()

        assertEquals(true, isCurrent())
    }

    @Test
    fun aNewProfileHasItsListAtOnce() = test {
        addClassified()
        keep()
        runCurrent()
        made()

        addProfile("profile-3")
        database.profileQueries.setUiLanguage("fr", 2L, "profile-3")
        runCurrent()

        assertEquals(1, made())
        assertEquals(2, assertNotNull(shown("profile-3")).channels.size)
    }

    @Test
    fun aRunThatFailedIsDoneByTheNextCall() = test {
        addClassified()
        driver.beforeTransaction = { error("disk") }
        assertFailsWith<IllegalStateException> { upkeep.computeDue() }
        driver.beforeTransaction = null

        upkeep.computeDue()

        assertEquals(listOf<Boolean?>(true, true), listOf(ME, OTHER).map { isCurrent(it) })
    }

    /** As the app does, which keeps going after a failure: a full storage must not have every list made over and over. */
    @Test
    fun aRunThatKeepsFailingIsNotTriedWithoutEnd() = test {
        addClassified()
        var tries = 0
        driver.beforeExecute = {
            if ("INSERT INTO effective_group" in it) {
                tries++
                error("full")
            }
        }
        val keeping = backgroundScope.launch {
            upkeep.asked().takeWhile { tries < 100 }.collect { runCatching { upkeep.computeDue() } }
        }
        runCurrent()
        assertTrue(tries in 2..4, "$tries tries for two profiles")

        driver.beforeExecute = null
        upkeep.computeDue()
        assertEquals(listOf<Boolean?>(true, true), listOf(ME, OTHER).map { isCurrent(it) })
        keeping.cancel()
    }

    @Test
    fun theFailureOfOneProfileLeavesTheOthersTheirLists() = test {
        addClassified()
        var failed = false
        driver.beforeExecute = {
            if ("INSERT INTO effective_group" in it && !failed) {
                failed = true
                error("once")
            }
        }

        assertFailsWith<IllegalStateException> { upkeep.computeDue() }

        driver.beforeExecute = null
        assertEquals(listOf(null, true), listOf(ME, OTHER).map { isCurrent(it) })
    }

    private fun listsLeft() = database.effectiveListQueries.selectListIds().executeAsList().size

    /** The lists of both profiles are written anew when their channels all move. */
    @Test
    fun whatTheListsReplaceGoesOnceTheyAreMade() = test {
        val source = addClassified(count = 1_500)
        upkeep.computeDue()
        assertEquals(2, listsLeft())

        editor.household.correctGroup(Delivered(ProviderGroup(source, "g"), "FR Sport"), GroupCorrection.InCountry("BE")).issued()
        driver.statements.clear()
        upkeep.computeDue()

        assertTrue(driver.statements.any { it.startsWith("DELETE FROM effective_channel") })
        assertEquals(2, listsLeft())
    }

    @Test
    fun whatAKilledProcessLeftGoesAtTheFirstCall() = test {
        addClassified()
        upkeep.computeDue()
        database.effectiveListQueries.insertGroup(7L, 0L, null, 0L, "favorites", null)
        assertEquals(3, listsLeft())

        upkeep.computeDue()

        assertEquals(2, listsLeft())
    }

    /** A full storage: what a run wrote before it failed is what fills it. */
    @Test
    fun whatAFailedRunLeftGoesThoughItsListIsStillToBeMade() = test {
        addClassified(count = 1_500)
        driver.beforeExecute = { sql -> if ("INSERT INTO effective_channel" in sql && driver.statements.count { it == sql } > 1_200) error("full") }

        assertFailsWith<IllegalStateException> { upkeep.computeDue() }

        driver.beforeExecute = null
        assertEquals(listOf(null, null), listOf(ME, OTHER).map { isCurrent(it) })
        assertEquals(0, listsLeft())
    }

    /** A run a change overtook leaves the list as it was: the change asks for the next one. */
    @Test
    fun aListOvertakenByAChangeIsMadeAgain() = test {
        val source = addClassified(count = 1_500)
        var changed = false
        driver.beforeTransaction = {
            if (!changed && driver.statements.count { "INSERT INTO effective_channel" in it } >= 1_000) {
                changed = true
                driver.execute(null, "UPDATE channel SET theme = 'news' WHERE source_id = '$source'", 0)
                database.outdateLists()
            }
        }

        keep()
        runCurrent()
        driver.beforeTransaction = null

        assertTrue(changed)
        assertEquals(true, isCurrent())
        assertEquals(setOf<String?>("news"), assertNotNull(shown()).channels.values.map { it.place.theme }.toSet())
    }

    private companion object {
        const val ME = "profile-1"
        const val OTHER = "profile-2"
    }
}
