package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.minutes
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
    private val player = LivePlayer(engine, wanted, gate::of, replayOf = { key, _, seen -> ReplayItem(PlaybackItem("http://stream.invalid/$key"), seen) }) { key ->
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
    fun nothingIsAskedForUntilTheRatingIsKnownNorForWhatIsBlocked() = test {
        assertEquals(emptyList<String>(), asked)
        show(age = 16)
        assertEquals(16, blocked.age)
        assertEquals(emptyList<String>(), asked)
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

    private companion object {
        val START = Instant.fromEpochSeconds(1_800_000_000)
    }
}
