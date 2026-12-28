package io.github.zimbrel.qorvel.core.series

import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.SeriesStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.SourceStore
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.core.secret.CipherSecretVault
import io.github.zimbrel.qorvel.core.series.SeriesEpisodes.Known
import io.github.zimbrel.qorvel.core.sources.EpisodeEntry
import io.github.zimbrel.qorvel.core.sources.ReadEpisode
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class SeriesEpisodesTest {

    private val driver = inMemoryDriver()
    private val database = createDatabase(driver)
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private val clock = SettableClock()
    private val store = SeriesStore(database, CipherSecretVault.memoryOnly(AesGcmCipher.sessionKey(), io), clock, io)
    private val source = SourceStore(database, clock).add(SourceType.XTREAM, "Fictive", SourceAddress("example.invalid"))
    private val episodes = SeriesEpisodes(store, clock)
    private var asked = 0
    private var insisted = false

    @AfterTest
    fun closeDriver() = driver.close()

    private fun test(body: suspend TestScope.() -> Unit) = testScope.runTest {
        store.write(source, emptyList(), flowOf(ReadSeries("s", "Series"), ReadSeries("t", "Series T")))
        body()
    }

    private suspend fun open(key: String = "s", again: Boolean = false, answer: suspend () -> List<EpisodeEntry>?): List<Known> = episodes.of(source, key, again) {
        asked++
        insisted = it
        answer()?.map { ReadEpisode(it) }?.let { ReadEpisodes(it) }
    }.toList()

    @Test
    fun aSeriesOpenedForTheFirstTimeIsAskedForAndThenKept() = test {
        assertEquals(listOf(Known(null, isReading = true), Known(listOf(ONE), isReading = false)), open { listOf(ONE) })

        clock.instant += 23.hours
        assertEquals(listOf(Known(listOf(ONE), isReading = false)), open { error("asked again") })
        assertEquals(1, asked)
    }

    /** One that goes on gets new episodes: what is kept shows at once, the provider is asked behind it. */
    @Test
    fun aSeriesOpenedAnotherDayShowsWhatIsKeptThenWhatIsNew() = test {
        open { listOf(ONE) }
        clock.instant += 1.days

        assertEquals(listOf(Known(listOf(ONE), isReading = true), Known(listOf(ONE, TWO), isReading = false)), open { listOf(ONE, TWO) })
    }

    @Test
    fun aClockThatWentBackAsksAgain() = test {
        open { listOf(ONE) }
        clock.instant = FIXED_INSTANT - 1.days

        open { listOf(ONE) }
        assertEquals(2, asked)
    }

    @Test
    fun aFailureKeepsWhatIsThereAndIsToldWithoutAnything() = test {
        assertEquals(listOf(Known(null, isReading = true), Known(null, isReading = false, hasFailed = true)), open { error("the provider failed") })

        clock.instant += 5.minutes
        open { listOf(ONE) }
        clock.instant += 2.days
        assertEquals(Known(listOf(ONE), isReading = false, hasFailed = true), open { error("the provider failed") }.last())
        // Asked again as it is opened again, a while after.
        clock.instant += 5.minutes
        assertEquals(Known(listOf(TWO), isReading = false), open { listOf(TWO) }.last())
    }

    /** Opened again at once, it asks nothing; the viewer may ask, once. */
    @Test
    fun afterAFailureTheProviderIsLeftAloneButForOneKeyOfTheViewer() = test {
        open { error("the provider failed") }
        assertEquals(listOf(Known(null, isReading = false, hasFailed = true)), open { listOf(ONE) })
        assertEquals(1, asked)

        assertEquals(Known(null, isReading = false, hasFailed = true, mustWait = true), open(again = true) { error("again") }.last())
        assertEquals(2, asked)
        assertTrue(insisted)
        assertEquals(listOf(Known(null, isReading = false, hasFailed = true, mustWait = true)), open(again = true) { listOf(ONE) })
        assertEquals(2, asked)
        // Another series is not concerned.
        assertEquals(Known(listOf(TWO), isReading = false), open("t") { listOf(TWO) }.last())

        clock.instant += 5.minutes
        assertEquals(Known(listOf(ONE), isReading = false), open { listOf(ONE) }.last())
        assertFalse(insisted)
    }

    @Test
    fun whatTheViewerAsksAgainMaySucceed() = test {
        open { error("the provider failed") }
        assertEquals(Known(listOf(ONE), isReading = false), open(again = true) { listOf(ONE) }.last())
    }

    /** Neither the app behind another nor a server left alone says anything of the series. */
    @Test
    fun aRequestThatWasNotSentIsMadeTheNextTime() = test {
        for (failure in listOf(NetException.Behind(), NetException.Resting())) {
            assertEquals(Known(null, isReading = false, hasFailed = true), open { throw failure }.last())
        }
        assertEquals(Known(listOf(ONE), isReading = false), open { listOf(ONE) }.last())
    }

    /** Held back for the refusal of something else, the series has no failure of its own: the key of the viewer is one all the same. */
    @Test
    fun theViewerInsistsThoughNothingWasSentBefore() = test {
        open { throw NetException.Resting() }
        assertFalse(insisted)
        assertEquals(Known(listOf(ONE), isReading = false), open(again = true) { listOf(ONE) }.last())
        assertTrue(insisted)
    }

    @Test
    fun aServerThatRestsEvenForTheViewerIsLeftAloneForAWhile() = test {
        open { throw NetException.Resting() }
        val wait = Known(null, isReading = false, hasFailed = true, mustWait = true)
        assertEquals(wait, open(again = true) { throw NetException.Resting() }.last())
        assertEquals(2, asked)
        for (again in listOf(false, true)) assertEquals(listOf(wait), open(again = again) { listOf(ONE) })
        assertEquals(2, asked)
        clock.instant += 5.minutes
        assertEquals(Known(listOf(ONE), isReading = false), open { listOf(ONE) }.last())
        assertFalse(insisted)
    }

    @Test
    fun aKeyThatWasNotSentBehindAnotherAppCountsForNothing() = test {
        open { error("the provider failed") }
        assertEquals(Known(null, isReading = false, hasFailed = true), open(again = true) { throw NetException.Behind() }.last())
        assertEquals(Known(listOf(ONE), isReading = false), open(again = true) { listOf(ONE) }.last())
    }

    /** As it fails, then as it is opened again: nothing is asked meanwhile. What was read before stays. */
    @Test
    fun aSeriesTooLargeIsSaidToBe() = test {
        val tooLarge = Known(null, isReading = false, hasFailed = true, isTooLarge = true)
        assertEquals(tooLarge, open { throw XtreamException.SeriesTooLarge() }.last())
        assertEquals(listOf(tooLarge), open { listOf(ONE) })
        assertEquals(1, asked)
        open("t") { listOf(TWO) }
        clock.instant += 2.days
        assertEquals(tooLarge.copy(episodes = listOf(TWO)), open("t") { throw XtreamException.SeriesTooLarge() }.last())
    }

    @Test
    fun aSourceReadAgainForgetsItsFailures() = test {
        open { error("the provider failed") }
        episodes.forget("another")
        open { listOf(ONE) }
        assertEquals(1, asked)
        episodes.forget(source)
        assertEquals(Known(listOf(ONE), isReading = false), open { listOf(ONE) }.last())
    }

    @Test
    fun whatCouldNotBeAskedNowIsAFailureToo() = test {
        assertEquals(Known(null, isReading = false, hasFailed = true), open { null }.last())
    }

    @Test
    fun aSeriesWithoutEpisodesIsKnownAsSuch() = test {
        assertEquals(Known(emptyList(), isReading = false), open { emptyList() }.last())
        open { error("asked again") }
        assertEquals(1, asked)
    }

    /** A panel may answer nothing for a moment. */
    @Test
    fun aSeriesSaidEmptyIsAskedForAgainSoon() = test {
        open { emptyList() }
        clock.instant += 5.minutes
        assertEquals(Known(listOf(ONE), isReading = false), open { listOf(ONE) }.last())
        assertEquals(2, asked)
    }

    @Test
    fun anEmptyAnswerTakesNoKnownEpisodeAway() = test {
        open { listOf(ONE) }
        clock.instant += 2.days
        assertEquals(Known(listOf(ONE), isReading = false, hasFailed = true), open { emptyList() }.last())
        assertEquals(listOf(ONE), store.episodes(source, "s")?.episodes)
        clock.instant += 5.minutes
        assertEquals(Known(listOf(TWO), isReading = false), open { listOf(TWO) }.last())
    }

    /** The provider does not know it: no failure, and nothing lost of what it told before. */
    @Test
    fun aSeriesUnknownToItsProviderHasNoEpisodes() = test {
        for (code in listOf(404, 410)) {
            assertEquals(Known(emptyList(), isReading = false), open("s") { throw NetException.HttpStatus(code) }.last())
            clock.instant += 5.minutes
        }
        open("t") { listOf(ONE) }
        clock.instant += 2.days
        assertEquals(listOf(ONE), open("t") { throw NetException.HttpStatus(404) }.last().episodes)
    }

    /** Two screens, or one that closes as another opens: one request at a time, and one for a series. */
    @Test
    fun theRequestsAreOneAtATimeAndASeriesReadMeanwhileIsNotAskedAgain() = test {
        var running = 0
        suspend fun slow(): List<EpisodeEntry> {
            running++
            assertEquals(1, running)
            delay(1.seconds)
            running--
            return listOf(ONE)
        }
        val seen = mutableListOf<Known>()
        listOf("s", "s", "t").map { key -> launch { seen += open(key) { slow() }.last() } }.forEach { it.join() }

        assertEquals(2, asked)
        assertTrue(seen.size == 3 && seen.all { it == Known(listOf(ONE), isReading = false) })
    }

    @Test
    fun aScreenThatClosesStopsItsRequestAndKeepsNothing() = test {
        val screen = launch { open { delay(10.seconds); listOf(ONE) } }
        delay(1.seconds)
        screen.cancel()
        screen.join()

        assertEquals(null, store.episodes(source, "s"))
        assertEquals(Known(listOf(TWO), isReading = false), open { listOf(TWO) }.last())
    }

    private companion object {
        val ONE = EpisodeEntry("1", 1, 1, "One", null, "mkv")
        val TWO = EpisodeEntry("2", 1, 2, "Two", null, "mkv")
    }
}
