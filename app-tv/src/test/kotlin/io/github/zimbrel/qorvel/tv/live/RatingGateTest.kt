package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.db.ShownProgramme
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.tv.channels.ChannelGroup
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What a rating cap stops, and what the PIN lets go on, over a fake engine. */
@OptIn(ExperimentalCoroutinesApi::class)
class RatingGateTest {

    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("a"))
    private val asked = mutableListOf<String>()

    /** What each channel shows; nothing is known of one until it is there. */
    private val shown = mutableMapOf<String, MutableStateFlow<RatedProgramme?>>()
    private val gate = RatingGate<String>("child", cap = 12) { channel, _ -> on(channel).filterNotNull() }
    private val film = LiveReplay(ReplaySlot(START - 90.minutes, START - 45.minutes), "Film")
    private val player = LivePlayer(engine, wanted, gate::of, replayOf = { key, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/$key"), seen) }, qualitiesOf = { listOf(it, "$it-hd") }) { key ->
        asked += key
        PlaybackItem("http://stream.invalid/$key")
    }

    private fun on(channel: String) = shown.getOrPut(channel) { MutableStateFlow(null) }

    private fun programme(age: Int?, number: Int = 0, isOnAdultChannel: Boolean = false) = RatedProgramme(START + (30 * number).minutes, age, isOnAdultChannel)

    private val blocked get() = player.playback.value as LivePlayback.Blocked

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        backgroundScope.launch { player.run() }
        runCurrent()
        body()
    }

    private fun TestScope.show(age: Int?, number: Int = 0, channel: String = "a", isOnAdultChannel: Boolean = false) {
        on(channel).value = programme(age, number, isOnAdultChannel)
        runCurrent()
    }

    private fun TestScope.open(blocked: LivePlayback.Blocked, pass: PinPass = passOf("child")) {
        gate.open(blocked, pass)
        runCurrent()
    }

    @Test
    fun theFailuresAreCountedFromNothingOnceWhatBlockedIsOver() = test {
        show(age = 10)
        repeat(3) {
            engine.end()
            runCurrent()
        }
        assertEquals(listOf("a", "a-hd", "a-hd"), asked)
        show(age = 16, number = 1)
        show(age = 10, number = 2)
        assertEquals(4, asked.size)
        engine.end()
        runCurrent()
        assertEquals("asked again at once, as after a first failure", 5, asked.size)
    }

    @Test
    fun nothingIsAskedForUntilTheRatingIsKnownNorForWhatIsBlocked() = test {
        assertEquals(emptyList<String>(), asked)
        show(age = 16)
        assertEquals(16, blocked.age)
        assertEquals(emptyList<String>(), asked)
    }

    private fun lets(number: Int = 0, guide: String? = "g") =
        gate.lookedAt.value.lets("a", OnAir(guide, ShownProgramme(START + (30 * number).minutes, null, "Film", "Summary", emptyList()), emptyList()))

    @Test
    fun onlyAProgrammeThatWasLookedAtAndLetSaysMoreOfItself() = test {
        assertFalse("not looked at yet", lets())
        show(age = 3)
        assertTrue(lets())
        assertFalse("the next one is not looked at yet", lets(number = 1))
        show(age = 16, number = 1)
        assertFalse(lets(number = 1))
        assertFalse("nor is the one before told again", lets())
        open(blocked)
        assertTrue(lets(number = 1))
        wanted.value = openLive("b")
        runCurrent()
        assertFalse("left, it is blocked anew", lets(number = 1))
    }

    /** What the provider alone tells of has no rating. */
    @Test
    fun aProgrammeOfNoGuideIsLetWithItsChannel() = test {
        assertFalse(lets(guide = null))
        showNothing()
        assertTrue(lets(guide = null))
        assertFalse("its guide came since", lets())
        awaitGuide()
        assertFalse(lets(guide = null))
    }

    @Test
    fun aProgrammeAboveTheCapThatStartsStopsWhatPlays() = test {
        show(age = 12)
        assertEquals(LivePlayback.Playing, player.playback.value)
        show(age = 0, number = 1)
        assertEquals("not asked for again", listOf("a"), asked)

        show(age = 16, number = 2)
        assertEquals(16, blocked.age)
        assertEquals(PlaybackState.Idle, engine.state.value)

        show(age = 10, number = 3)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun aProgrammeWithoutARatingIsBlockedOnAnAdultChannelAlone() = test {
        show(age = null)
        assertEquals(LivePlayback.Playing, player.playback.value)
        show(age = null, number = 1, isOnAdultChannel = true)
        assertEquals(null, blocked.age)
    }

    @Test
    fun thePinOpensTheProgrammeAndNotTheNext() = test {
        show(age = 16)
        val first = blocked
        open(first, passOf("another"))
        assertEquals("the pass of another profile", first, player.playback.value)

        open(first)
        assertEquals(LivePlayback.Playing, player.playback.value)

        show(age = 16, number = 1)
        assertNotSame(first, blocked)
        open(first)
        assertTrue("opened for the former one", player.playback.value is LivePlayback.Blocked)
    }

    private fun TestScope.awaitGuide(channel: String = "a") {
        on(channel).value = AWAITED
        runCurrent()
    }

    @Test
    fun nothingIsAskedForWhileTheGuideIsAwaited() = test {
        awaitGuide()
        assertTrue(blocked.isAwaited)
        assertEquals(emptyList<String>(), asked)

        show(age = 16)
        assertEquals(16 to false, blocked.age to blocked.isAwaited)
        assertEquals(emptyList<String>(), asked)
    }

    /** Nobody waits longer than that, but the guide counts once it comes. */
    @Test
    fun aGuideThatComesTooLateStopsWhatPlays() = test {
        awaitGuide()
        on("a").value = AWAITED.copy(isAwaited = false)
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)

        show(age = 16)
        assertEquals(16, blocked.age)
        assertEquals(PlaybackState.Idle, engine.state.value)
        assertEquals(listOf("a"), asked)
    }

    private fun TestScope.showNothing(channel: String = "a", isOnAdultChannel: Boolean = false) {
        on(channel).value = UNKNOWN.copy(isOnAdultChannel = isOnAdultChannel)
        runCurrent()
    }

    /** What the PIN was given for was not known: the first programme that is, is looked at as any other. */
    @Test
    fun aPinGivenBeforeTheProgrammeIsKnownIsAskedForAgainOnceForOneAboveTheCap() = test {
        awaitGuide()
        open(blocked)
        assertEquals(LivePlayback.Playing, player.playback.value)
        show(age = 16)
        assertEquals(16 to false, blocked.age to blocked.isAwaited)
        assertEquals(PlaybackState.Idle, engine.state.value)

        open(blocked)
        assertEquals("once", LivePlayback.Playing, player.playback.value)
        assertEquals(listOf("a", "a"), asked)
        show(age = 16, number = 1)
        assertEquals("the next one", 16, blocked.age)
    }

    @Test
    fun aGuideThatComesHoursAfterThePinHoldsToTheCap() = test {
        awaitGuide()
        open(blocked)
        showNothing()
        advanceTimeBy(300.minutes)
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals("never cut", listOf("a"), asked)

        show(age = 16, number = 10)
        assertEquals(16, blocked.age)
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    @Test
    fun aProgrammeUnderTheCapAfterThePinPlaysOnAndThoseAfterItAreLookedAt() = test {
        awaitGuide()
        open(blocked)
        show(age = 10)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals("never cut", listOf("a"), asked)
        showNothing()
        show(age = 16, number = 2)
        assertEquals(16, blocked.age)
    }

    @Test
    fun aGapBetweenTwoProgrammesPlaysOnAndOpensNoneAfterIt() = test {
        show(age = 16)
        open(blocked)
        showNothing()
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals("never cut", listOf("a"), asked)
        show(age = 16, number = 2)
        assertEquals(16, blocked.age)
    }

    /** Such as a guide that cannot be read for a moment, which is above any cap. */
    @Test
    fun thePinIsAskedForOnceAsLongAsNoProgrammeIsKnown() = test {
        showNothing(isOnAdultChannel = true)
        open(blocked)
        repeat(3) {
            showNothing()
            showNothing(isOnAdultChannel = true)
            assertEquals(LivePlayback.Playing, player.playback.value)
        }
        assertEquals("never cut", listOf("a"), asked)
        show(age = null, isOnAdultChannel = true)
        assertEquals("known, without a rating", false, blocked.isAwaited)
    }

    @Test
    fun aProgrammeToldAgainAndAgainIsNeitherCutNorAskedForAgain() = runTest {
        val told = MutableStateFlow(AWAITED)
        val again = RatingGate<String>("child", cap = 12) { _, _ -> told.transformLatest { while (true) { emit(it); delay(1.seconds) } } }
        val twice = LivePlayer(engine, wanted, again::of) { key -> asked += key; PlaybackItem("http://stream.invalid/$key") }
        backgroundScope.launch { twice.run() }
        for ((at, shown) in listOf(AWAITED, programme(age = 16)).withIndex()) {
            told.value = shown
            runCurrent()
            again.open(twice.playback.value as LivePlayback.Blocked, passOf("child"))
            repeat(60) {
                advanceTimeBy(1.seconds)
                runCurrent()
                assertEquals(LivePlayback.Playing, twice.playback.value)
            }
            assertEquals("never cut", at + 1, asked.size)
        }
    }

    /** The corner of the screen and the small window keep the same live; only leaving it, or the app, closes what was opened. */
    @Test
    fun aChannelOpenedWithoutAProgrammeStaysSoUntilItIsLeft() = runTest {
        on("a").value = AWAITED
        on("b").value = programme(age = 0)
        val running = backgroundScope.launch { player.run() }
        runCurrent()
        open(blocked)
        wanted.value = wanted.value.copy(bannerVisible = false)
        wanted.value = wanted.value.pause()
        runCurrent()
        wanted.value = wanted.value.copy(paused = false)
        runCurrent()
        wanted.value = wanted.value.withQuality("a-hd")
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)

        wanted.value = openLive("b")
        runCurrent()
        wanted.value = openLive("a")
        runCurrent()
        assertTrue("a zap and back", blocked.isAwaited)
        open(blocked)
        assertEquals(LivePlayback.Playing, player.playback.value)

        // As the device sleeps: the app is no longer in front.
        running.cancel()
        runCurrent()
        engine.stop()
        backgroundScope.launch { player.run() }
        runCurrent()
        assertTrue("back from sleep", blocked.isAwaited)
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    @Test
    fun aChannelLeftWhileItsGuideIsAwaitedNeverOpens() = test {
        listOf("a", "b", "c").forEach { on(it).value = AWAITED }
        listOf("b", "c", "a", "b", "c").forEach {
            wanted.value = openLive(it)
            runCurrent()
        }
        val left = blocked
        wanted.value = openLive("d")
        show(age = 0, channel = "d")
        assertEquals(listOf("d"), asked)

        listOf("a", "b", "c").forEach { show(age = 0, channel = it) }
        open(left)
        assertEquals("the one connection is that of the last", listOf("d"), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    /** The one before is closed first, and nothing is asked of what the cap blocks: it shows blocked, for the PIN to open it. */
    @Test
    fun theZapInAPlaylistHoldsToTheCap() = test {
        val playlist = listOf(ChannelGroup("playlist/evening", listOf("b", "a"), playlist = true), ChannelGroup("list", listOf("a", "c")))
        wanted.value = openLive("b", "playlist/evening")
        runCurrent()
        assertEquals("not known yet", emptyList<String>(), asked)
        show(age = 0, channel = "b")
        assertEquals(LivePlayback.Playing, player.playback.value)

        on("a").value = programme(16)
        wanted.value = stepLive(playlist, wanted.value, RemoteAction.NEXT_CHANNEL).state
        runCurrent()
        assertEquals("a", wanted.value.channel)
        assertEquals(16, blocked.age)
        assertEquals(PlaybackState.Idle, engine.state.value)
        assertEquals(listOf("b"), asked)

        open(blocked)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(listOf("b", "a"), asked)
    }

    /** Chosen, or gone on with by itself after the one before broke off: it is the same programme, already opened. */
    @Test
    fun anotherQualityOfTheProgrammeOpenedPlaysOn() = test {
        show(age = 16)
        open(blocked)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals("gone on with by itself", "a-hd", wanted.value.variant)
        assertEquals(LivePlayback.Playing, player.playback.value)

        wanted.value = wanted.value.withQuality(null)
        runCurrent()
        assertEquals("chosen", LivePlayback.Playing, player.playback.value)
        assertEquals(listOf("a", "a-hd", "a"), asked)
    }

    @Test
    fun anotherQualityOfTheProgrammeOpenedIsNotOpenedForAnythingElse() = test {
        fun openInAnotherQuality() {
            open(blocked)
            wanted.value = wanted.value.withQuality("a-hd")
            runCurrent()
            assertEquals(LivePlayback.Playing, player.playback.value)
        }
        show(age = 16)
        openInAnotherQuality()
        show(age = 16, number = 1)
        assertEquals("the next programme", 16, blocked.age)

        openInAnotherQuality()
        wanted.value = openReplay("a", film)
        runCurrent()
        assertEquals("a replay", 16, blocked.age)
        wanted.value = openLive("a")
        runCurrent()
        assertEquals("back from it", 16, blocked.age)

        openInAnotherQuality()
        show(age = 0, channel = "b")
        wanted.value = openLive("b")
        runCurrent()
        wanted.value = openLive("a").withQuality("a-hd")
        runCurrent()
        assertEquals("a zap and back", 16, blocked.age)
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    @Test
    fun aBlockedProgrammeStaysSoInAnotherQuality() = test {
        show(age = 16)
        wanted.value = wanted.value.withQuality("a-hd")
        runCurrent()
        assertEquals(16, blocked.age)
        assertEquals(emptyList<String>(), asked)
        open(blocked)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertEquals(listOf("a-hd"), asked)
    }

    @Test
    fun anAppThatWasLeftInAnotherQualityBlocksItAgain() = runTest {
        on("a").value = programme(age = 16)
        val running = backgroundScope.launch { player.run() }
        runCurrent()
        open(blocked)
        wanted.value = wanted.value.withQuality("a-hd")
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)

        running.cancel()
        runCurrent()
        engine.stop()
        backgroundScope.launch { player.run() }
        runCurrent()
        assertEquals(16, blocked.age)
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    /** A recording may go on into the next programme, which is not the one that was looked at. */
    @Test
    fun aReplayStopsWithItsProgramme() = test {
        show(age = 12)
        wanted.value = openReplay("a", film)
        runCurrent()
        advanceTimeBy(44.minutes)
        runCurrent()
        assertEquals(film, wanted.value.replay)
        assertEquals(listOf("a"), asked)

        advanceTimeBy(1.minutes)
        runCurrent()
        assertEquals("the live, looked at in its turn", openLive("a"), wanted.value)
        assertEquals(listOf("a", "a"), asked)
    }

    @Test
    fun aZapAndAnAppThatWasLeftBlockItAgain() = runTest {
        on("b").value = programme(age = 0)
        on("a").value = programme(age = 16)
        val running = backgroundScope.launch { player.run() }
        runCurrent()
        open(blocked)
        wanted.value = openLive("b")
        runCurrent()
        assertEquals(LivePlayback.Playing, player.playback.value)
        wanted.value = openLive("a")
        runCurrent()
        open(blocked)
        assertEquals(LivePlayback.Playing, player.playback.value)

        running.cancel()
        runCurrent()
        engine.stop()
        backgroundScope.launch { player.run() }
        runCurrent()
        assertEquals(16, blocked.age)
    }

    /** A quality and its line: the PIN given while neither guide is known opens nothing of what either tells after. */
    @Test
    fun aPinGivenBeforeEitherOfTwoGuidesIsKnownHoldsForNeither() = runTest {
        var told: LivePlayback.Blocked? = null
        on("a").value = AWAITED
        on("x").value = AWAITED
        backgroundScope.launch { gate.of(listOf("x", "a"), replay = null).collect { told = it } }
        runCurrent()
        assertTrue(checkNotNull(told).isAwaited)
        open(checkNotNull(told))
        assertNull(told)

        show(age = 0, channel = "x")
        assertNull("still open for the other one", told)
        show(age = 16, channel = "a")
        assertEquals(16 to false, told?.let { it.age to it.isAwaited })
        open(checkNotNull(told))
        assertNull(told)
        show(age = 18, channel = "x", number = 1)
        assertEquals("the strictest of both", 18, told?.age)
    }

    private companion object {
        val START = Instant.fromEpochSeconds(1_800_000_000)
        val AWAITED = RatedProgramme(start = null, age = null, isOnAdultChannel = false, isAwaited = true)
        val UNKNOWN = AWAITED.copy(isAwaited = false)
    }
}
