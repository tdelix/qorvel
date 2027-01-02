package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The place kept for "where I was", and what opens on it. */
class ResumePlaceTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))
    private val store = ResumeStore(settings)

    @AfterTest
    fun closeDriver() = driver.close()

    private val alpha = ResumeLine("s1", "alpha", "news")
    private val beta = ResumeLine("s1", "beta")
    private val hour = ResumeReplay(startMs = 3_600_000, endMs = 7_200_000)
    private val all = setOf(alpha.channel, beta.channel)

    private fun place(screen: ResumeScreen, line: ResumeLine? = null, playing: ResumeLine? = null, replay: ResumeReplay? = null, profile: String = "p1") =
        ResumePlace(profile, screen, line, playing, replay)

    private val canReplay: (Channel, ReplaySlot) -> Boolean = { _, _ -> true }

    @Test
    fun aPlaceIsKeptAsItWasGivenForItsProfileAlone() {
        val kept = place(ResumeScreen.GUIDE, line = alpha, playing = beta, replay = hour)
        store.save(kept)
        assertEquals(kept, store.load("p1"))
        assertNull(store.load("p2"), "another profile never gets it")
    }

    @Test
    fun nothingIsKeptUntilSomethingIsSavedAndWhatCannotBeReadIsNoPlace() {
        assertNull(store.load("p1"))
        listOf("{", "soon", "[]", """{"profile":1}""", """{"profile":"p1","screen":"OTHER"}""").forEach {
            settings.put(ResumeStore.SETTING_KEY, it)
            assertNull(store.load("p1"), it)
        }
    }

    @Test
    fun theFileHoldsNeitherATitleNorAnAddress() {
        store.save(place(ResumeScreen.PICTURE, playing = alpha, replay = hour))
        val stored = checkNotNull(settings.get(ResumeStore.SETTING_KEY))
        assertFalse(stored.contains("http"))
        assertTrue(stored.contains("alpha"))
    }

    @Test
    fun thePositionOfAReplayIsKeptWhileItsPlaceIsWrittenAgain() {
        store.save(place(ResumeScreen.PICTURE, playing = alpha, replay = hour))
        store.savePosition(40.minutes)
        // The same replay is on still: the screen is written again, the position stays.
        store.save(place(ResumeScreen.PICTURE, playing = alpha, replay = hour))
        assertEquals(40.minutes.inWholeMilliseconds, store.load("p1")?.replay?.positionMs)
        // Another programme starts from its beginning.
        store.save(place(ResumeScreen.PICTURE, playing = alpha, replay = ResumeReplay(7_200_000, 10_800_000)))
        assertEquals(0L, store.load("p1")?.replay?.positionMs)
        // A position is of a replay only.
        store.save(place(ResumeScreen.PICTURE, playing = alpha))
        store.savePosition(5.minutes)
        assertNull(store.load("p1")?.replay)
    }

    @Test
    fun theProfileOrTheSourceGoneTakesThePlaceWithIt() {
        store.save(place(ResumeScreen.LIST, line = alpha))
        store.clearOfProfile("p2")
        store.clearOfSource("s2")
        assertEquals(ResumeScreen.LIST, store.load("p1")?.screen)
        store.clearOfSource("s1")
        assertNull(store.load("p1"))
        store.save(place(ResumeScreen.LIST, line = alpha))
        store.clearOfProfile("p1")
        assertNull(store.load("p1"))
    }

    @Test
    fun theListAndTheGuideOpenOnTheirLineWithWhatPlaysInTheWindow() {
        assertEquals(
            StartTarget.Resume(ResumeScreen.LIST, alpha.channel, "news", ResumedPlaying(beta.channel, null, null, Duration.ZERO)),
            place(ResumeScreen.LIST, line = alpha, playing = beta).target(all, canReplay),
        )
        assertEquals(
            StartTarget.Resume(ResumeScreen.GUIDE, beta.channel, null, null),
            place(ResumeScreen.GUIDE, line = beta).target(all, canReplay),
        )
    }

    @Test
    fun aChannelOnTheWholeScreenReopensInItsGroup() {
        assertEquals(
            StartTarget.Resume(ResumeScreen.PICTURE, null, null, ResumedPlaying(alpha.channel, "news", null, Duration.ZERO)),
            place(ResumeScreen.PICTURE, playing = alpha).target(all, canReplay),
        )
    }

    @Test
    fun aReplayReopensAtItsPositionWhileTheProviderKeepsIt() {
        val seen = hour.copy(positionMs = 20.minutes.inWholeMilliseconds)
        val target = place(ResumeScreen.PICTURE, playing = alpha, replay = seen).target(all, canReplay) as StartTarget.Resume
        assertEquals(ReplaySlot(kotlin.time.Instant.fromEpochMilliseconds(3_600_000), kotlin.time.Instant.fromEpochMilliseconds(7_200_000)), target.playing?.replay)
        assertEquals(20.minutes, target.playing?.position)
    }

    @Test
    fun aReplayThatIsOverTooOldOrOfAChannelWithoutOneLeavesTheLive() {
        val nearEnd = hour.copy(positionMs = 59.minutes.inWholeMilliseconds)
        listOf(
            "over" to (nearEnd to canReplay),
            "too old" to (hour to { _: Channel, _: ReplaySlot -> false }),
        ).forEach { (name, case) ->
            val (replay, can) = case
            val target = place(ResumeScreen.PICTURE, playing = alpha, replay = replay).target(all, can) as StartTarget.Resume
            assertEquals(ResumedPlaying(alpha.channel, "news", null, Duration.ZERO), target.playing, name)
        }
    }

    @Test
    fun aChannelThatIsHiddenLockedOrGoneOpensTheListWithoutNamingIt() {
        assertEquals(StartTarget.List, place(ResumeScreen.LIST, line = alpha).target(setOf(beta.channel), canReplay))
        assertEquals(StartTarget.List, place(ResumeScreen.GUIDE, line = alpha, playing = beta).target(setOf(beta.channel), canReplay))
        assertEquals(StartTarget.List, place(ResumeScreen.PICTURE, playing = alpha).target(setOf(beta.channel), canReplay))
        assertEquals(StartTarget.List, place(ResumeScreen.PICTURE, playing = alpha).target(emptySet(), canReplay))
    }

    /** With a list for each source, that of one of its channels may be read after another one. */
    @Test
    fun aPlaceIsWaitedForWhileTheListOfOneOfItsChannelsIsStillToCome() {
        val isAwaited = { channel: Channel -> channel == alpha.channel }
        val there = setOf(beta.channel)
        listOf(place(ResumeScreen.LIST, line = alpha), place(ResumeScreen.GUIDE, line = beta, playing = alpha), place(ResumeScreen.PICTURE, playing = alpha)).forEach {
            assertNull(it.target(there, canReplay, isAwaited), "$it")
            assertNull(it.target(all, canReplay, isAwaited), "about to be made again, it may have been hidden: $it")
        }
        assertEquals(StartTarget.Resume(ResumeScreen.LIST, beta.channel, null, null), place(ResumeScreen.LIST, line = beta).target(there, canReplay, isAwaited))
    }

    @Test
    fun whatPlaysUnderTheListAndIsGoneIsLeftOut() {
        assertEquals(
            StartTarget.Resume(ResumeScreen.LIST, beta.channel, null, null),
            place(ResumeScreen.LIST, line = beta, playing = alpha).target(setOf(beta.channel), canReplay),
        )
    }

    @Test
    fun aReplayIsWrittenAtItsStartAtAPauseAndEveryHalfMinuteOnceItMovedByMoreThanTenSeconds() {
        var now = 1.hours
        val writes = PositionWrites({ now })
        assertTrue(writes.onEvent(Duration.ZERO), "at its start")
        now += 29.seconds
        assertFalse(writes.onTick(29.seconds), "too soon")
        now += 1.seconds
        assertTrue(writes.onTick(30.seconds), "half a minute, 30 s further")
        now += 30.seconds
        assertFalse(writes.onTick(40.seconds), "30 s later but not moved enough")
        now += 30.seconds
        assertTrue(writes.onTick(41.seconds), "moved by more than 10 s")
        now += 5.seconds
        assertTrue(writes.onEvent(46.seconds), "a pause is always written")
        now += 29.seconds
        assertFalse(writes.onTick(75.seconds), "the time starts again at a write")
        now += 1.seconds
        assertTrue(writes.onTick(76.seconds))
    }
}
