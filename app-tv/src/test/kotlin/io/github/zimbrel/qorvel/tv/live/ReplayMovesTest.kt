package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.TrackKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The viewer goes elsewhere in a replay: how few times its provider is asked, and what stays as it was. Over a fake engine, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class ReplayMovesTest {

    /** An hour, on a whole minute. */
    private val film = replayFrom(Instant.parse("2026-07-10T17:00:00Z"))

    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("a", "g"))

    /** What time it is as a test starts; it goes on with the virtual time. */
    private var startedAt = Instant.parse("2026-07-10T20:00:00Z")

    /** Where each address of a replay was asked for, and what the engine did then. */
    private val asked = mutableListOf<Duration>()
    private val engineWhenAsked = mutableListOf<PlaybackState>()
    private val lives = mutableListOf<String>()
    private var starts = ReplayStarts.ANYWHERE
    private var archived = true
    private var addressTakes = Duration.ZERO
    private var addressFails: Exception? = null
    private val isRefreshed = MutableStateFlow(false)
    private val choice = MutableStateFlow(EngineChoice.AUTOMATIC)

    private val gate = RatingGate<String>("child", cap = 12) { _, replay -> flowOf(RatedProgramme(film.slot.start, if (replay == null) 10 else 16, isOnAdultChannel = false)) }

    private lateinit var player: LivePlayer<String>
    private lateinit var running: Job
    private val moves get() = player.moves
    private val at get() = moves.current?.at

    private fun replayFrom(start: Instant) = LiveReplay(ReplaySlot(start, start + 60.minutes), "Film")

    /** What an address without seconds names: a minute of the clock. */
    private fun minuteOf(slot: ReplaySlot, place: Duration): Duration =
        (Instant.fromEpochSeconds((slot.start + place).epochSeconds / 60 * 60) - slot.start).coerceAtLeast(Duration.ZERO)

    /** [replay] plays, from its beginning. */
    private fun test(replay: LiveReplay = film, isCapped: Boolean = false, body: suspend TestScope.() -> Unit) = runTest {
        val start = testTimeSource.markNow()
        val blockedBy: ((String, LiveReplay?) -> Flow<LivePlayback.Blocked?>)? = if (isCapped) gate::of else null
        player = LivePlayer(
            engine, wanted, blockedBy,
            replayOf = { channel, slot, from ->
                asked += from
                engineWhenAsked += engine.state.value
                val given = when (starts) {
                    ReplayStarts.ANYWHERE -> from
                    ReplayStarts.ON_THE_MINUTE -> minuteOf(slot, from)
                    ReplayStarts.AT_THE_BEGINNING -> Duration.ZERO
                }
                val item = PlaybackItem("http://stream.invalid/$channel/${asked.size}")
                val failure = addressFails
                delay(addressTakes)
                failure?.let { throw it }
                if (archived) ReplayItem(item, given, starts) else null
            },
            timeSource = testTimeSource,
            clock = object : Clock {
                override fun now(): Instant = startedAt + start.elapsedNow()
            },
            engineOf = { choice },
            whileFree = { _, stop, play -> isRefreshed.collectLatest { if (it) stop() else play() } },
            itemOf = { channel ->
                lives += channel
                PlaybackItem("http://stream.invalid/$channel")
            },
        )
        running = backgroundScope.launch { player.run() }
        runCurrent()
        wanted.value = openReplay("a", replay, "g")
        runCurrent()
        body()
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    // --- how few times the provider is asked

    @Test
    fun twentyPressesAskForOneAddress() = test {
        repeat(20) {
            moves.move(forward = true)
            pass(100.milliseconds)
        }
        assertEquals("nothing while the viewer chooses", listOf(Duration.ZERO), asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
        assertTrue(moves.current!!.isAimed)

        pass(1.seconds)

        assertEquals(listOf(Duration.ZERO, 59.minutes), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertFalse(moves.current!!.isAimed)
        pass(20.seconds)
        assertEquals(2, asked.size)
    }

    @Test
    fun aKeyHeldDownStepsFourTimesASecondAndAsksOnceReleased() = test {
        repeat(20) {
            moves.move(forward = true, isHeld = true)
            pass(50.milliseconds)
        }
        assertEquals(4.minutes, at)
        assertEquals(1, asked.size)
        pass(1.seconds)
        assertEquals(listOf(Duration.ZERO, 4.minutes), asked)
    }

    /** At the last place, there is nowhere to go: the key is not released for all that. */
    @Test
    fun aKeyHeldDownAtTheEndAsksForNothingUntilReleased() = test {
        moves.moveTo(59.minutes)
        repeat(12) {
            pass(300.milliseconds)
            moves.move(forward = true, isHeld = true)
        }
        assertEquals(1, asked.size)
        pass(1.seconds)
        assertEquals(listOf(Duration.ZERO, 59.minutes), asked)
    }

    @Test
    fun twoMovesAreThreeSecondsApart() = test {
        moves.skip(forward = true)
        pass(1.seconds)
        assertEquals(2, asked.size)

        pass(500.milliseconds)
        moves.moveTo(20.minutes)
        pass(2.seconds)
        assertEquals("too soon after the one before", 2, asked.size)
        assertEquals("but shown", 20.minutes, at)
        pass(600.milliseconds)
        assertEquals(20.minutes, asked.last())
        assertEquals(3, asked.size)
    }

    @Test
    fun theStreamIsClosedBeforeTheNextAddressIsAsked() = test {
        for (place in listOf(10.minutes, 50.minutes, 5.minutes)) {
            moves.moveTo(place)
            pass(4.seconds)
        }
        assertEquals(4, asked.size)
        assertEquals(List(4) { PlaybackState.Idle }, engineWhenAsked)
        assertEquals("never the live between two", listOf("a"), lives)
    }

    @Test
    fun aMoveDuringTheAddressOfTheOneBeforeDropsIt() = test {
        addressTakes = 5.seconds
        moves.moveTo(10.minutes)
        pass(1500.milliseconds)
        moves.moveTo(20.minutes)
        pass(3.seconds)
        assertEquals("one address at a time", listOf(Duration.ZERO, 10.minutes), asked)
        assertEquals(20.minutes, at)

        pass(10.seconds)

        assertEquals(listOf(Duration.ZERO, 10.minutes, 20.minutes), asked)
        assertEquals("the live, then two: the address left behind was never opened", 3, engine.preparations)
        assertEquals("http://stream.invalid/a/3", engine.item?.url)
    }

    @Test
    fun stepsThatComeBackAskForNothing() = test {
        pass(10.minutes)
        moves.move(forward = true)
        moves.move(forward = false)
        pass(10.seconds)
        assertEquals(1, asked.size)
        assertFalse(moves.current!!.isAimed)
        assertEquals("it played meanwhile", 10.minutes + 10.seconds, at)
    }

    @Test
    fun nothingIsAskedWhilePausedAndTheLastPlaceIsOnceResumed() = test {
        wanted.value = wanted.value.copy(paused = true)
        runCurrent()
        moves.moveTo(10.minutes)
        pass(10.seconds)
        moves.moveTo(30.minutes)
        pass(10.minutes)
        assertEquals(1, asked.size)
        assertEquals(30.minutes, at)
        assertEquals("the stream is given back", PlaybackState.Idle, engine.state.value)

        wanted.value = wanted.value.copy(paused = false)
        runCurrent()
        assertEquals(listOf(Duration.ZERO, 30.minutes), asked)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    /** What was chosen under a pause is asked for as it ends only: the three seconds are counted from there. */
    @Test
    fun aMoveMadeUnderAPauseCountsFromItsOpening() = test {
        wanted.value = wanted.value.copy(paused = true)
        runCurrent()
        moves.moveTo(10.minutes)
        pass(10.seconds)
        wanted.value = wanted.value.copy(paused = false)
        runCurrent()
        assertEquals(listOf(Duration.ZERO, 10.minutes), asked)

        pass(500.milliseconds)
        moves.moveTo(20.minutes)
        pass(2.seconds)
        assertEquals("too soon after the one before", 2, asked.size)
        pass(500.milliseconds)
        assertEquals(listOf(Duration.ZERO, 10.minutes, 20.minutes), asked)
    }

    /** The place chosen before is never opened to be left at once. */
    @Test
    fun aPauseThatEndsWhileAnotherPlaceIsAimedAtOpensThatOneAlone() = test {
        wanted.value = wanted.value.copy(paused = true)
        runCurrent()
        moves.moveTo(10.minutes)
        pass(10.seconds)
        moves.moveTo(20.minutes)
        pass(500.milliseconds)
        wanted.value = wanted.value.copy(paused = false)
        pass(2.seconds)
        assertEquals(listOf(Duration.ZERO, 20.minutes), asked)
    }

    /** A finger came on the line before the place of the button was opened. */
    @Test
    fun nothingIsAskedUnderAFingerAndOnePlaceOnceItIsLifted() = test {
        moves.skip(forward = true)
        pass(500.milliseconds)
        moves.hold(true)
        assertTrue(moves.isHeld)
        pass(10.seconds)
        assertEquals(1, asked.size)
        assertEquals("what plays goes on meanwhile", PlaybackState.Playing, engine.state.value)
        moves.moveTo(20.minutes)
        moves.hold(false)
        pass(999.milliseconds)
        assertEquals(1, asked.size)
        pass(10.seconds)
        assertEquals(listOf(Duration.ZERO, 20.minutes), asked)
    }

    @Test
    fun aFingerThatChoosesNothingLeavesThePlaceAimedAtBefore() = test {
        moves.moveTo(10.minutes)
        moves.hold(true)
        pass(10.seconds)
        moves.hold(false)
        pass(1.seconds)
        assertEquals(listOf(Duration.ZERO, 10.minutes), asked)
    }

    // --- what stops while a place is aimed at

    /** Before any place is named. */
    @Test
    fun itsEndUnderAFingerWaitsForIt() = test {
        pass(59.minutes)
        moves.hold(true)
        engine.end()
        pass(5.seconds)
        assertEquals("not the live yet", film, wanted.value.replay)
        moves.moveTo(10.minutes)
        moves.hold(false)
        pass(1.seconds)
        assertEquals(listOf(Duration.ZERO, 10.minutes), asked)

        pass(49.minutes)
        moves.hold(true)
        engine.end()
        pass(5.seconds)
        moves.hold(false)
        runCurrent()
        assertEquals("nothing was chosen", openLive("a", "g"), wanted.value)
    }

    private fun TestScope.goesWhereItWasAimed(stop: () -> Unit) {
        moves.moveTo(10.minutes)
        pass(500.milliseconds)
        stop()
        runCurrent()
        assertEquals("neither the live nor the place before", 1, asked.size)
        assertEquals(film, wanted.value.replay)
        pass(500.milliseconds)
        assertEquals(listOf(Duration.ZERO, 10.minutes), asked)
        assertEquals(listOf("a"), lives)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun itsEndWhileThePlaceIsChosenWaitsForIt() = test {
        pass(59.minutes)
        goesWhereItWasAimed(engine::end)
    }

    @Test
    fun aStreamThatBreaksOffWhileThePlaceIsChosenIsNotOpenedAgainWhereItWas() = test {
        pass(30.minutes)
        goesWhereItWasAimed { engine.fail(PlaybackError.NETWORK) }
    }

    /** Under the PIN, the programme ends at its minute, whatever the recording holds after. */
    @Test
    fun itsEndUnderThePinWaitsForThePlaceToo() = test(isCapped = true) {
        gate.open(player.playback.value as LivePlayback.Blocked, passOf("child"))
        runCurrent()
        pass(60.minutes - 500.milliseconds)
        goesWhereItWasAimed {
            assertEquals(60.minutes, player.played.value)
            assertEquals(PlaybackState.Idle, engine.state.value)
        }
    }

    @Test
    fun aPlaceGivenUpAfterTheEndGivesTheLiveBack() = test {
        pass(59.minutes)
        moves.move(forward = false)
        engine.end()
        runCurrent()
        assertEquals(film, wanted.value.replay)
        moves.move(forward = true)
        pass(1.seconds)
        assertEquals(openLive("a", "g"), wanted.value)
        assertEquals(1, asked.size)
    }

    @Test
    fun aMoveWhileItsSourceIsRefreshedIsOpenedOnceItIsFree() = test {
        pass(5.minutes)
        isRefreshed.value = true
        runCurrent()
        assertEquals(LivePlayback.Refreshing, player.playback.value)
        moves.moveTo(20.minutes)
        pass(10.seconds)
        assertEquals("nothing meanwhile", 1, asked.size)
        assertEquals(20.minutes, at)

        isRefreshed.value = false
        runCurrent()
        assertEquals(listOf(Duration.ZERO, 20.minutes), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun anotherEngineWhileThePlaceIsChosenOpensThatPlaceAlone() = test {
        pass(5.minutes)
        moves.moveTo(20.minutes)
        pass(500.milliseconds)
        choice.value = EngineChoice.LIBVLC
        runCurrent()
        assertEquals(1, asked.size)
        assertEquals("closed before the other one asks", PlaybackState.Idle, engine.state.value)
        pass(500.milliseconds)
        assertEquals(listOf(Duration.ZERO, 20.minutes), asked)
        assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
    }

    /** It was for a place left behind: there is nothing to say of it. */
    @Test
    fun anAddressThatFailsAfterAnotherMoveIsNotSaid() = test {
        val said = mutableListOf<LivePlayback>()
        backgroundScope.launch { player.playback.collect { said += it } }
        addressTakes = 5.seconds
        addressFails = IllegalStateException("fictive")
        moves.moveTo(10.minutes)
        pass(1.seconds)
        addressFails = null
        moves.moveTo(20.minutes)
        pass(10.seconds)
        assertEquals(listOf(Duration.ZERO, 10.minutes, 20.minutes), asked)
        assertTrue("$said", said.none { it is LivePlayback.Failed || it == LivePlayback.Reconnecting })
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    // --- what goes with the replay, and what stays

    @Test
    fun aZapForgetsThePlaceAimedAt() = test {
        moves.moveTo(30.minutes)
        pass(500.milliseconds)
        wanted.value = openLive("b", "g")
        pass(10.seconds)
        assertEquals(1, asked.size)
        assertEquals("b", lives.last())
        assertEquals(LivePlayback.Playing, player.playback.value)
        assertNull("a live has no place", moves.current)
        moves.moveTo(10.minutes)
        pass(10.seconds)
        assertEquals(listOf("a", "b"), lives)
    }

    @Test
    fun anotherReplayIsNotMovedByThePlaceAimedAtInTheFirst() = test {
        moves.moveTo(30.minutes)
        pass(500.milliseconds)
        wanted.value = openReplay("a", replayFrom(film.slot.end), "g")
        pass(10.seconds)
        assertEquals(listOf(Duration.ZERO, Duration.ZERO), asked)
    }

    /** Nothing runs behind another app. */
    @Test
    fun whatIsAimedAtWhenTheScreenIsLeftIsNeverAsked() = test {
        pass(5.minutes)
        moves.moveTo(30.minutes)
        pass(500.milliseconds)
        running.cancelAndJoin()
        engine.stop()
        moves.moveTo(40.minutes)
        pass(1.minutes)
        assertEquals(1, asked.size)
        assertEquals(5.minutes, at)

        backgroundScope.launch { player.run() }
        pass(10.seconds)
        assertEquals(listOf(Duration.ZERO, 5.minutes), asked)
    }

    @Test
    fun thePinIsNotAskedForAgain() = test(isCapped = true) {
        assertEquals(ReplayStill.LOCKED, moves.current?.still)
        moves.moveTo(10.minutes)
        pass(5.seconds)
        assertTrue("nothing before the PIN", asked.isEmpty())
        gate.open(player.playback.value as LivePlayback.Blocked, passOf("child"))
        runCurrent()
        assertEquals(listOf(Duration.ZERO), asked)

        val said = mutableListOf<LivePlayback>()
        backgroundScope.launch { player.playback.collect { said += it } }
        for (place in listOf(20.minutes, 40.minutes)) {
            moves.moveTo(place)
            pass(4.seconds)
        }

        assertEquals(listOf(Duration.ZERO, 20.minutes, 40.minutes), asked)
        assertTrue("$said", said.none { it is LivePlayback.Blocked })
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun theTracksChosenArePlayedThereToo() = test {
        val sounds = listOf("fr", "en").map { PlaybackTrack(it, TrackKind.AUDIO, it, null) }
        engine.offerTracks(sounds)
        player.tracks.choose(sounds[1])
        moves.moveTo(30.minutes)
        pass(1.seconds)
        engine.offerTracks(sounds)
        runCurrent()
        assertEquals(2, asked.size)
        assertEquals(sounds[1], engine.playing.value[TrackKind.AUDIO])
    }

    // --- what the provider refuses

    private fun TestScope.refusedAt(place: Duration, expected: LivePlayback) {
        moves.moveTo(place)
        pass(1.seconds)
        assertEquals(expected, player.playback.value)
        pass(10.minutes)
        assertEquals("asked once, and no more by itself", 2, asked.size)
        assertEquals("the live does not hide it", film, wanted.value.replay)
        assertEquals("the place is kept", place, at)
        assertTrue(moves.current!!.canMove)
    }

    /** A minute from the end, any other failure would be its end. */
    @Test
    fun aRefusalRightAfterAMoveIsSaidEvenNearTheEnd() = test {
        engine.refusal = PlaybackError.NETWORK
        engine.refusalStatus = 403
        refusedAt(59.minutes, LivePlayback.Failed(LiveFailure.Stream(PlaybackError.NETWORK, 403), retrying = false))

        engine.refusal = null
        player.retry()
        runCurrent()
        assertEquals(listOf(Duration.ZERO, 59.minutes, 59.minutes), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun aPlaceTheProviderDoesNotHaveIsSaidAndAnotherMayBeAimedAt() = test {
        archived = false
        refusedAt(59.minutes, LivePlayback.Failed(LiveFailure.NoReplay, retrying = false))

        archived = true
        moves.moveTo(10.minutes)
        pass(1.seconds)
        assertEquals(listOf(Duration.ZERO, 59.minutes, 10.minutes), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
    }

    @Test
    fun anEmptyStreamRightAfterAMoveIsNoReplay() = test {
        engine.loading = true
        moves.moveTo(59.minutes)
        pass(1.seconds)
        engine.end()
        runCurrent()
        assertEquals(LivePlayback.Failed(LiveFailure.NoReplay, retrying = false), player.playback.value)
        assertEquals(film, wanted.value.replay)
    }

    /** The network may pass: the place aimed at is tried again, not the one before. */
    @Test
    fun whatBreaksOffAfterAMoveIsTriedAgainThere() = test {
        moves.moveTo(30.minutes)
        pass(1.seconds)
        pass(20.seconds)
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(listOf(Duration.ZERO, 30.minutes, 30.minutes + 20.seconds), asked)
    }

    @Test
    fun aMoveDuringTheWaitBeforeAnotherTryDoesNotWaitForIt() = test {
        engine.refusal = PlaybackError.NETWORK
        engine.fail(PlaybackError.NETWORK)
        runCurrent()
        assertEquals(2, asked.size)
        assertEquals(LivePlayback.Reconnecting, player.playback.value)

        engine.refusal = null
        moves.moveTo(10.minutes)
        pass(1.seconds)
        assertEquals(listOf(Duration.ZERO, Duration.ZERO, 10.minutes), asked)
        assertEquals(LivePlayback.Playing, player.playback.value)
        pass(20.seconds)
        assertEquals("the try that was awaited is not made as well", 3, asked.size)
    }

    // --- its bounds

    @Test
    fun aPlaceIsNeverBeforeTheProgrammeNorPastItsLastMinute() = test {
        moves.move(forward = false)
        assertFalse("already at its beginning", moves.current!!.isAimed)
        moves.moveTo(3.minutes)
        repeat(5) { moves.move(forward = false) }
        assertEquals(Duration.ZERO, at)
        moves.moveTo(5.minutes * 60)
        assertEquals(59.minutes, at)
        moves.move(forward = true)
        assertEquals(59.minutes, at)
        moves.move(forward = false)
        assertEquals(58.minutes, at)
    }

    /** Past the last place, a step forward must not lead back. */
    @Test
    fun aStepForwardInTheLastMinuteLeadsNowhere() = test {
        pass(59.minutes + 30.seconds)
        moves.move(forward = true)
        pass(5.seconds)
        assertEquals(1, asked.size)
    }

    @Test
    fun itsEndGivesTheLiveBackAfterAMoveToo() = test {
        moves.moveTo(59.minutes)
        pass(1.seconds)
        pass(50.seconds)
        engine.end()
        runCurrent()
        assertEquals(openLive("a", "g"), wanted.value)
        assertEquals(2, asked.size)
    }

    @Test
    fun aProgrammeStillOnAirIsNotAimedAtPastTwoMinutesAgoAndTheLiveFollowsIt() = test {
        startedAt = film.slot.start + 30.minutes
        moves.moveTo(50.minutes)
        assertEquals(28.minutes, at)
        pass(1.seconds)
        assertEquals(28.minutes, asked.last())
        pass(1.minutes)

        engine.end()
        runCurrent()

        assertEquals("there is nothing more of it yet", openLive("a", "g"), wanted.value)
        assertEquals(2, asked.size)
    }

    /** Its last place goes on with the time, and so does what plays: a step cut short there would only open what plays already. */
    @Test
    fun theLastPlaceOfAProgrammeStillOnAirGoesOnWithTheTime() = test {
        startedAt = film.slot.start + 30.minutes
        moves.moveTo(50.minutes)
        pass(1.seconds)
        pass(10.minutes)
        assertEquals(38.minutes, at)
        moves.move(forward = true)
        assertEquals("two minutes behind now", 38.minutes + 1.seconds, at)
        pass(5.seconds)
        assertEquals(listOf(Duration.ZERO, 28.minutes), asked)

        moves.moveTo(20.minutes)
        pass(1.seconds)
        pass(5.minutes)
        moves.moveTo(50.minutes)
        assertEquals("43 min and 7 s after it started", 43.minutes + 7.seconds, at)
    }

    @Test
    fun aProgrammeStillOnAirWhereNobodyMovedGoesOnAsBefore() = test {
        startedAt = film.slot.start + 30.minutes
        pass(28.minutes)
        engine.end()
        runCurrent()
        assertEquals(film, wanted.value.replay)
        assertEquals(listOf(Duration.ZERO, 28.minutes), asked)
    }

    // --- its steps

    @Test
    fun theStepsGrowTheSameWayAndStartAgainTheOther() = test {
        val places = List(10) { moves.move(forward = true); at!!.inWholeMinutes.toInt() }
        assertEquals(listOf(1, 2, 3, 4, 6, 8, 10, 12, 17, 22), places)
        assertEquals(true, moves.current?.aimsForward)
        moves.move(forward = false)
        assertEquals(21.minutes, at)
        assertEquals(false, moves.current?.aimsForward)
        repeat(9) { moves.skip(forward = false) }
        assertEquals("a button goes as far each time", 12.minutes, at)
    }

    @Test
    fun aPercentageIsThatOfTheProgramme() = test {
        moves.moveToPercent(50)
        assertEquals(30.minutes, at)
        assertEquals(0.5f, moves.current!!.share, 0.001f)
        assertNull(moves.current?.aimsForward)
        pass(1.seconds)
        moves.moveToPercent(0)
        pass(3.seconds)
        assertEquals(listOf(Duration.ZERO, 30.minutes, Duration.ZERO), asked)
    }

    /** The address has no seconds: what is shown is the minute it will name, whatever second the programme starts at. */
    @Test
    fun whereTheAddressHasNoSecondsAPlaceIsOnAMinuteOfTheClock() {
        starts = ReplayStarts.ON_THE_MINUTE
        val late = replayFrom(film.slot.start + 20.seconds)
        test(late) {
            assertTrue(moves.current!!.isToTheMinute)
            pass(10.minutes + 37.seconds)
            // 17:10:57 on the clock.
            moves.move(forward = true)
            assertEquals("17:12, and not three seconds on", 11.minutes + 40.seconds, at)
            moves.move(forward = true)
            assertEquals("17:13", 12.minutes + 40.seconds, at)
            pass(1.seconds)
            assertEquals(12.minutes + 40.seconds, asked.last())
            assertEquals("the address says the same", 12.minutes + 40.seconds, player.played.value)

            pass(10.seconds)
            moves.move(forward = false)
            assertEquals("17:12", 11.minutes + 40.seconds, at)
            moves.moveToPercent(0)
            assertEquals("never before the programme", Duration.ZERO, at)
        }
    }

    /** From any second of a minute, the time it takes to open included. */
    @Test
    fun aStepForwardToTheMinuteAlwaysLeadsOn() {
        starts = ReplayStarts.ON_THE_MINUTE
        test {
            repeat(12) { time ->
                // Each place starts on a minute: another second of the next one each time.
                pass(65.seconds + 5.seconds * time)
                val from = at!!
                moves.skip(forward = true)
                pass(1.seconds)
                assertEquals("one address each", time + 2, asked.size)
                val gained = asked.last() - from
                assertTrue("$gained from $from", gained in 30.seconds..90.seconds)
            }
        }
    }

    /** The minute it comes back to is not where it plays, which is no reason to open it. */
    @Test
    fun stepsThatComeBackToTheMinuteAskForNothing() {
        starts = ReplayStarts.ON_THE_MINUTE
        test {
            pass(10.minutes + 59.seconds)
            moves.move(forward = false)
            moves.move(forward = true)
            assertEquals(10.minutes, at)
            pass(10.seconds)
            assertEquals(1, asked.size)
            assertEquals(11.minutes + 9.seconds, at)
        }
    }

    /** Cut short by the beginning, those that come back lead further than where they started. */
    @Test
    fun stepsThatComeBackFromTheBeginningLeadElsewhere() = test {
        pass(30.seconds)
        repeat(3) { moves.skip(forward = false) }
        repeat(3) { moves.skip(forward = true) }
        pass(1.seconds)
        assertEquals(listOf(Duration.ZERO, 3.minutes), asked)
    }

    // --- where it cannot move

    @Test
    fun aProviderOfWholeProgrammesLetsNobodyMoveAndSaysWhy() {
        starts = ReplayStarts.AT_THE_BEGINNING
        test {
            pass(5.minutes)
            assertEquals(ReplayProgress(5.minutes, 60.minutes, ReplayStill.WHOLE_ONLY), moves.current)
            moves.move(forward = true)
            moves.skip(forward = false)
            moves.moveTo(20.minutes)
            moves.moveToPercent(50)
            pass(5.seconds)
            assertEquals(1, asked.size)
            assertEquals(5.minutes + 5.seconds, at)
        }
    }

    @Test
    fun untilItsFirstAddressNothingTellsWhetherItMayMove() {
        addressTakes = 5.seconds
        test {
            assertEquals(ReplayStill.NOT_KNOWN_YET, moves.current?.still)
            moves.moveTo(20.minutes)
            pass(5.seconds)
            assertEquals(1, asked.size)
            assertTrue(moves.current!!.canMove)
        }
    }

    @Test
    fun theProgressFollowsWhatPlaysAndWhatIsAimedAt() = test {
        val told = mutableListOf<ReplayProgress?>()
        backgroundScope.launch { moves.progress.collect { told += it } }
        pass(2.seconds)
        moves.skip(forward = true)
        pass(1.seconds)
        wanted.value = openLive("a", "g")
        runCurrent()
        val places = told.map { it?.at }
        assertTrue("$places", places.containsAll(listOf(Duration.ZERO, 1.seconds, 2.seconds, 1.minutes + 2.seconds)))
        assertFalse("never back to the place before: $places", places.dropWhile { it != 1.minutes + 2.seconds }.any { it != null && it < 1.minutes })
        assertNull(told.last())
    }
}
