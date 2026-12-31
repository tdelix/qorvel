package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.sources.ChannelUnavailable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A line whose stream falls goes on with the same channel of another source, once its own qualities are tried, under the rules of [QualitySwitchTest]. Over a fake engine in
 * virtual time: `a` stands for `a` and `a-hd` of one server, and two other sources have it, as `x` and `x-hd` of a second server, and as `y` of a third one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StandInSwitchTest {

    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("a"))

    /** What was asked for, and what the engine did then. */
    private val asked = mutableListOf<Pair<String, PlaybackState>>()

    private var qualities = mapOf("a" to listOf("a", "a-hd"))
    private var standIns = mapOf("a" to listOf("x", "x-hd", "y"))

    /** The server of each channel, that of its first letter unless told; null for one that nothing tells. */
    private val hosts = mutableMapOf<String, String?>()
    private fun hostOf(channel: String) = if (channel in hosts) hosts[channel] else channel.take(1)

    /** The channels libVLC was chosen for. */
    private val readByLibVlc = mutableSetOf<String>()
    private var engineOf: (String) -> Flow<EngineChoice> = { line -> flowOf(if (line in readByLibVlc) EngineChoice.LIBVLC else EngineChoice.AUTOMATIC) }

    /** The servers not to be asked now, each by the first letter of its channels. */
    private val resting = mutableSetOf<Char>()
    /** Whose address is long to come. */
    private val slow = mutableSetOf<String>()
    private val unreachable = mutableMapOf<String, Exception>()

    /** The source being refreshed, by the first letter of its channels. */
    private val refreshed = MutableStateFlow<Char?>(null)

    /** What each channel is blocked by. */
    private val blocked = mutableMapOf<String, MutableStateFlow<LivePlayback.Blocked?>>()
    private lateinit var player: LivePlayer<String>
    private lateinit var running: Job

    private fun blockOf(channel: String) = blocked.getOrPut(channel) { MutableStateFlow(null) }

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        player = LivePlayer(
            engine, wanted,
            blockedBy = { channel, _ -> blockOf(channel) },
            replayOf = { channel, _, from ->
                asked += "replay $channel" to engine.state.value
                ReplayItem(PlaybackItem("http://stream.invalid/replay/$channel/${asked.size}"), from, fromAnyTime = true)
            },
            qualitiesOf = { qualities[it].orEmpty() },
            standInsOf = { standIns[it].orEmpty() },
            sourceOf = { it.first() },
            serverOf = { channel -> StreamServer(hostOf(channel), isResting = channel.first() in resting) },
            timeSource = testScheduler.timeSource,
            engineOf = { engineOf(it) },
            whileFree = { channel, stop, play -> refreshed.map { it == channel.first() }.distinctUntilChanged().collectLatest { if (it) stop() else play() } },
        ) { channel ->
            asked += channel to engine.state.value
            unreachable[channel]?.let { throw it }
            if (channel in slow) awaitCancellation()
            PlaybackItem("http://stream.invalid/$channel/${asked.size}")
        }
        running = backgroundScope.launch { player.run() }
        runCurrent()
        engine.describe(StreamInfo(hasPicture = true, audioChannels = 2))
        body()
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    /** What plays freezes, its stream staying open. */
    private fun TestScope.freeze() {
        engine.flowing = false
        pass(LivePlayer.STALLED_AFTER)
        engine.flowing = true
    }

    /** What plays breaks off after a while. */
    private fun TestScope.breakOff(fall: (FakePlaybackEngine<Any>) -> Unit = { it.end() }) {
        pass(2.seconds)
        fall(engine)
        runCurrent()
    }

    private fun told() = asked.joinToString(" ") { it.first }

    @Test
    fun theOtherSourcesComeAfterTheQualitiesOfTheLine() = test {
        // Nothing but the player closes a stream that froze.
        repeat(4) { freeze() }
        assertEquals("a a-hd x x-hd y", told())
        assertTrue("closed before each address was asked", asked.all { it.second == PlaybackState.Idle })
        assertEquals("a", wanted.value.channel)
        assertEquals("y", wanted.value.variant)
        assertEquals("a" to "y", player.switched.value?.let { it.line to it.to })
    }

    @Test
    fun aChannelAloneInItsSourceGoesOnWithAnotherOne() {
        qualities = emptyMap()
        test {
            engine.flowing = false
            pass(LivePlayer.STALLED_AFTER)
            assertEquals("a x", told())
            assertEquals("x", wanted.value.variant)
        }
    }

    /** The one the viewer asked for is tried again, and none of the others. */
    @Test
    fun onceEachFellTheOneAskedForPlaysAgain() = test {
        repeat(5) { breakOff() }
        pass(5.minutes)
        assertEquals("a a-hd x x-hd y a", told())
        assertNull(wanted.value.variant)
    }

    /** Nothing answers for a while, as without a network: no server is asked more often than for a channel alone. */
    @Test
    fun withoutANetworkTheOneAskedForIsWaitedFor() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x", "y"))
        listOf("a", "x", "y").forEach { unreachable[it] = NetException.Transport("reset") }
        test {
            assertEquals("a x y a", told())
            pass(40.seconds)
            assertEquals("a x y a a a", told())
            assertEquals(true, (player.playback.value as LivePlayback.Failed).retrying)
            pass(1.minutes)
            assertEquals("a x y a a a a x y", told())
            unreachable.clear()
            pass(1.minutes)
            assertEquals("a x y a a a a x y a", told())
            assertNull(wanted.value.variant)
            assertEquals(LivePlayback.Playing, player.playback.value)
        }
    }

    /** The app is left and opened again on what took its place: the viewer still asked for the line. */
    @Test
    fun theOneAskedForIsStillKnownOnceTheAppComesBack() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        fun TestScope.leaveAndComeBack() {
            running.cancel()
            engine.stop()
            runCurrent()
            running = backgroundScope.launch { player.run() }
            runCurrent()
        }
        test {
            breakOff()
            leaveAndComeBack()
            breakOff()
            assertEquals("a x x a", told())
            assertNull(wanted.value.variant)
        }
        asked.clear()
        wanted.value = openLive("a")
        test {
            wanted.value = wanted.value.withQuality("x")
            runCurrent()
            leaveAndComeBack()
            breakOff()
            assertEquals("chosen by hand, it is the one asked for", "a x x x", told())
        }
        asked.clear()
        wanted.value = openLive("a")
        test {
            breakOff()
            wanted.value = wanted.value.withQuality("x")
            leaveAndComeBack()
            breakOff()
            assertEquals("even where it was playing already", "a x x x", told())
        }
    }

    /** What another channel could not be read by says nothing of the one that loads: OK would set its engine. */
    @Test
    fun theOfferOfAnEngineGoesWithItsChannel() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        unreachable["a"] = NetException.Transport("reset")
        test {
            engine.end()
            pass(99.seconds)
            assertEquals("a x a a a a x", told())
            engine.fail(PlaybackError.FORMAT)
            runCurrent()
            val failed = player.playback.value as LivePlayback.Failed
            assertTrue(failed.retrying && failed.offersLibVlc)
            unreachable.clear()
            slow += "a"
            pass(1.minutes)
            assertEquals("a", asked.last().first)
            assertEquals(failed.copy(offersLibVlc = false), player.playback.value)
        }
    }

    /** Another engine may read what the one before could not: this line may be switched again at once, the others wait for their minute. */
    @Test
    fun anotherEngineForgetsTheMinuteOfTheLineAlone() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"), "b" to listOf("y"))
        val choice = MutableStateFlow(EngineChoice.AUTOMATIC)
        engineOf = { choice }
        wanted.value = openLive("b")
        test {
            breakOff()
            wanted.value = openLive("a")
            runCurrent()
            breakOff()
            wanted.value = wanted.value.withQuality(null)
            runCurrent()
            assertEquals("b y a x a", told())
            choice.value = EngineChoice.LIBVLC
            runCurrent()
            breakOff()
            assertEquals("b y a x a a x", told())
            wanted.value = openLive("b")
            runCurrent()
            breakOff()
            assertEquals("b y a x a a x b b", told())
        }
    }

    /** Chosen by hand, a channel of another source is what the viewer asked for. */
    @Test
    fun theOneAskedForMayBeOfAnotherSource() = test {
        wanted.value = wanted.value.withQuality("x-hd")
        repeat(2) { breakOff() }
        assertEquals("a x-hd y x-hd", told())
    }

    /** One hidden, locked again or no longer said to be the same is not asked for again: its line is, from which it may not come back. */
    @Test
    fun oneThatMayNoLongerStandInIsNeverAskedAgain() {
        qualities = emptyMap()
        for (fall in listOf<(FakePlaybackEngine<Any>) -> Unit>({ it.end() }, { it.fail(PlaybackError.NETWORK) })) {
            asked.clear()
            wanted.value = openLive("a")
            standIns = mapOf("a" to listOf("x"))
            test {
                breakOff()
                assertEquals("a x", told())
                standIns = emptyMap()
                breakOff(fall)
                assertEquals("a x a", told())
                assertNull(wanted.value.variant)
            }
        }
    }

    @Test
    fun oneRefusedThatMayNoLongerStandInIsNotAskedAgainByOk() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            breakOff { it.fail(PlaybackError.NETWORK, 404) }
            standIns = emptyMap()
            player.retry()
            pass(2.minutes)
            assertTrue(told(), told().removePrefix("a x").let { "x" !in it && "a" in it })
        }
    }

    /** As the live comes back after the movies, or after the app was left. */
    @Test
    fun oneHeldFromBeforeIsAskedForOnlyWhereItStillMayBe() {
        wanted.value = openLive("a").copy(variant = "x")
        test { assertEquals("x", told()) }
        asked.clear()
        standIns = emptyMap()
        wanted.value = openLive("a").copy(variant = "x")
        test {
            assertEquals("a", told())
            assertNull(wanted.value.variant)
        }
    }

    /** What takes its place and may not play any more gives way to it, not to the best quality of the line. */
    @Test
    fun theQualityChosenByHandComesBackWhereAnotherSourceMayNoLongerPlay() {
        standIns = emptyMap()
        wanted.value = openLive("a").copy(variant = "x", switch = LiveSwitch("a-hd", "x"))
        test {
            assertEquals("a-hd", told())
            assertEquals(openLive("a").copy(variant = "a-hd"), wanted.value)
        }
    }

    /** Even while it plays already, in place of the line. */
    @Test
    fun theOneThatPlaysMayBeChosenByHand() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            wanted.value = wanted.value.withQuality("x")
            runCurrent()
            assertEquals("it goes on", "a x", told())
            breakOff()
            assertEquals("a x x", told())
        }
    }

    /** Not even where it is what the viewer chose: the line plays instead. */
    @Test
    fun oneChosenByHandIsNotReconnectedOnceItMayNoLongerStandIn() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            wanted.value = wanted.value.withQuality("x")
            runCurrent()
            standIns = emptyMap()
            breakOff()
            assertEquals("a x a", told())
            assertNull(wanted.value.variant)
        }
    }

    /** Nor is a PIN asked for it. */
    @Test
    fun whatBlocksOneThatMayNoLongerStandInIsNotTold() {
        standIns = emptyMap()
        blockOf("x").value = LivePlayback.Blocked(age = 18)
        wanted.value = openLive("a").copy(variant = "x")
        test {
            assertEquals("a", told())
            assertEquals(LivePlayback.Playing, player.playback.value)
        }
    }

    /** Its source is deleted, or the user separates it, while it plays. */
    @Test
    fun aSourceThatGoesGivesTheLineBack() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            standIns = emptyMap()
            unreachable["x"] = ChannelUnavailable()
            breakOff()
            pass(5.minutes)
            assertEquals("a x a", told())
            assertEquals(LivePlayback.Playing, player.playback.value)
        }
    }

    /** Each once a minute at most, whatever the viewer does meanwhile. */
    @Test
    fun oneIsTriedAgainByItselfOnlyAMinuteLater() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            wanted.value = wanted.value.withQuality(null)
            runCurrent()
            breakOff()
            assertEquals("a x a a", told())
            pass(1.minutes)
            breakOff()
            assertEquals("a x a a x", told())
        }
    }

    @Test
    fun aStatusLeavesOnlyTheOtherServers() {
        for ((error, status) in listOf(PlaybackError.NETWORK to 503, PlaybackError.NETWORK to 404, PlaybackError.LIMIT_REACHED to 403, PlaybackError.LIMIT_REACHED to 509)) {
            asked.clear()
            wanted.value = openLive("a")
            test {
                breakOff { it.fail(error, status) }
                assertEquals("no other quality of the line", "a x", told())
                breakOff { it.fail(error, status) }
                assertEquals("a x y", told())
                breakOff { it.fail(error, status) }
                pass(5.minutes)
                assertEquals("a x y", told())
                assertEquals(LivePlayback.Failed(LiveFailure.Stream(error, status), retrying = false), player.playback.value)

                // Only the viewer asks again, and for what was asked for.
                player.retry()
                runCurrent()
                assertEquals("a x y a", told())
                assertNull(wanted.value.variant)
            }
        }
    }

    /** Its provider refused the line already: once what plays in its place may no longer, it is said, and only the viewer has it asked again. */
    @Test
    fun aLineThatWasRefusedIsGivenBackWithoutBeingAsked() {
        qualities = emptyMap()
        for (hides in listOf(true, false)) {
            asked.clear()
            wanted.value = openLive("a")
            standIns = mapOf("a" to listOf("x"))
            test {
                breakOff { it.fail(PlaybackError.LIMIT_REACHED, 403) }
                assertEquals("a x", told())
                standIns = emptyMap()
                // As it falls, or as its source was refreshed.
                if (hides) refreshed.value = 'x' else breakOff()
                runCurrent()
                refreshed.value = null
                pass(5.minutes)
                assertEquals("a x", told())
                assertNull(wanted.value.variant)
                assertEquals(LivePlayback.Failed(LiveFailure.Stream(PlaybackError.LIMIT_REACHED, 403), retrying = false), player.playback.value)
                player.retry()
                runCurrent()
                assertEquals("a x a", told())
                assertEquals(LivePlayback.Playing, player.playback.value)
            }
        }
    }

    @Test
    fun aLineThatWasRefusedGoesOnWithAnotherSourceWhereThereIsOne() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff { it.fail(PlaybackError.LIMIT_REACHED, 403) }
            standIns = mapOf("a" to listOf("y"))
            breakOff()
            assertEquals("a x y", told())
            assertEquals("y", wanted.value.variant)
        }
    }

    /** Every server that refused since the viewer asked is left alone, not the last one only. */
    @Test
    fun aServerThatRefusedIsNotAskedUnderAnotherName() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x", "y", "z"))
        hosts["y"] = "a"
        hosts["z"] = null
        test {
            breakOff { it.fail(PlaybackError.NETWORK, 404) }
            breakOff { it.fail(PlaybackError.NETWORK, 404) }
            pass(5.minutes)
            assertEquals("nor one whose server nothing tells", "a x", told())
        }
    }

    /** What another server refused says nothing of the one the viewer asked for, which only broke off. */
    @Test
    fun theOneAskedForIsTriedAgainAfterTheRefusalOfAnother() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            breakOff { it.fail(PlaybackError.NETWORK, 404) }
            assertEquals("a x a", told())
        }
        asked.clear()
        wanted.value = openLive("a")
        test {
            breakOff { it.fail(PlaybackError.NETWORK, 404) }
            repeat(2) { breakOff() }
            pass(8.seconds)
            assertEquals("never one that refused: the last is reconnected", "a x x x", told())
        }
    }

    @Test
    fun anAddressRefusedOrAServerOutOfReachLeavesOnlyTheOthers() {
        unreachable["a"] = NetException.HttpStatus(503)
        unreachable["x"] = NetException.Transport("reset")
        test { assertEquals("a x y", told()) }
    }

    /** The one chosen for the channel in place of the line, not for the line. */
    @Test
    fun itIsReadByItsOwnEngine() {
        qualities = emptyMap()
        readByLibVlc += "x"
        test {
            assertEquals(EngineChoice.AUTOMATIC, engine.item?.engine)
            breakOff()
            assertEquals("a x", told())
            assertEquals(EngineChoice.LIBVLC, engine.item?.engine)
        }
    }

    @Test
    fun aServerAtRestIsNotAsked() = test {
        resting += 'x'
        repeat(2) { breakOff() }
        assertEquals("a a-hd y", told())
    }

    /** Not even for what the viewer asked for: its source may be the one being refreshed. The one in its place is reconnected meanwhile. */
    @Test
    fun theOneAskedForComesBackOnlyOnceItsServerIsNoLongerAtRest() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            resting += 'a'
            breakOff()
            assertEquals("a x x", told())
            assertEquals("x", wanted.value.variant)
            resting.clear()
            breakOff()
            pass(8.seconds)
            assertEquals("a x x a", told())
            assertNull(wanted.value.variant)
        }
    }

    /** Neither of them may be asked now: nothing is, until one may. */
    @Test
    fun theOneAskedForIsAwaitedWhereTheOneInItsPlaceWasRefused() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            resting += 'a'
            breakOff { it.fail(PlaybackError.NETWORK, 404) }
            pass(5.minutes)
            assertEquals("a x", told())
            assertEquals(LivePlayback.Failed(LiveFailure.Stream(PlaybackError.NETWORK, 404), retrying = true), player.playback.value)
            resting.clear()
            pass(1.minutes)
            assertEquals("a x a", told())
        }
    }

    @Test
    fun withEveryServerAtRestTheLineIsReconnected() {
        qualities = emptyMap()
        resting += listOf('x', 'y')
        test {
            breakOff()
            assertEquals("a a", told())
            assertNull(wanted.value.variant)
        }
    }

    /** It is the app that still holds it, whichever server is asked. */
    @Test
    fun aStreamStillOpenIsWaitedFor() {
        qualities = emptyMap()
        unreachable["a"] = StreamGate.StillOpenException()
        test {
            pass(2.seconds)
            assertEquals(setOf("a"), asked.map { it.first }.toSet())
        }
    }

    /** Nobody will tell it closed: another source would be one more connection just the same. It is no refusal of the provider either. */
    @Test
    fun aStreamOpenForGoodLeavesTheOtherSourcesAlone() {
        qualities = emptyMap()
        unreachable["a"] = StreamGate.StillOpenForGoodException()
        test {
            pass(5.minutes)
            assertEquals("a", told())
            assertEquals(false, (player.playback.value as LivePlayback.Failed).retrying)
        }
    }

    /** A libVLC that is stuck takes nothing more, whatever the source. */
    @Test
    fun aStuckEngineLeavesTheOtherSourcesAlone() {
        qualities = emptyMap()
        for (stuck in listOf(PlaybackError.STUCK, PlaybackError.STUCK_FOR_GOOD)) {
            asked.clear()
            wanted.value = openLive("a")
            test {
                breakOff { it.fail(stuck) }
                pass(5.minutes)
                assertEquals("$stuck", "a", told())
                assertNull(wanted.value.variant)
            }
        }
    }

    /** What a libVLC gets stuck on, or this device cannot read, is no better a minute later: only the viewer has it asked again. */
    @Test
    fun oneThatCannotBePlayedIsNotTriedAgainByItself() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        for (error in listOf(PlaybackError.STUCK, PlaybackError.STUCK_FOR_GOOD, PlaybackError.FORMAT, PlaybackError.DECODER)) {
            asked.clear()
            wanted.value = openLive("a")
            test {
                breakOff()
                breakOff { it.fail(error) }
                assertEquals("$error", "a x a", told())
                pass(2.minutes)
                breakOff()
                assertEquals("$error", "a x a a", told())
                wanted.value = openLive("b")
                runCurrent()
                wanted.value = openLive("a")
                runCurrent()
                breakOff()
                assertEquals("$error", "a x a a b a x", told())
            }
        }
    }

    /** The viewer chose another engine, which may read it. */
    @Test
    fun oneThatCouldNotBeReadIsTriedAgainWithAnotherEngine() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        val choice = MutableStateFlow(EngineChoice.AUTOMATIC)
        engineOf = { choice }
        test {
            breakOff()
            breakOff { it.fail(PlaybackError.FORMAT) }
            choice.value = EngineChoice.LIBVLC
            runCurrent()
            breakOff()
            assertEquals("a x a a x", told())
        }
    }

    /** One connection for each account: what plays in place of the line stops for a refresh of its own source, not for that of the line. */
    @Test
    fun theOneInPlaceOfTheLineStopsForItsOwnSourceAlone() {
        qualities = emptyMap()
        standIns = mapOf("a" to listOf("x"))
        test {
            breakOff()
            assertEquals("a x", told())
            refreshed.value = 'a'
            runCurrent()
            assertEquals(LivePlayback.Playing, player.playback.value)

            refreshed.value = 'x'
            runCurrent()
            assertEquals(LivePlayback.Refreshing, player.playback.value)
            assertEquals(PlaybackState.Idle, engine.state.value)
            assertEquals("a x", told())

            refreshed.value = null
            runCurrent()
            assertEquals("a x x", told())
            assertEquals("x", wanted.value.variant)

            // Its new list may be without it.
            refreshed.value = 'x'
            runCurrent()
            standIns = emptyMap()
            refreshed.value = null
            runCurrent()
            assertEquals("a x x a", told())
            assertNull(wanted.value.variant)
        }
    }

    @Test
    fun aReplayIsThatOfTheLine() = test {
        repeat(2) { breakOff() }
        assertEquals("x", wanted.value.variant)
        wanted.value = openReplay("a", LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 30.minutes), "Film")).copy(variant = "x")
        repeat(2) { breakOff() }
        pass(8.seconds)
        assertEquals("asked again, of the line", "a a-hd x replay a replay a replay a", told())
    }

    /** What the viewer may not see is no more to be seen by another provider, whose guide may tell what the first one does not. */
    @Test
    fun theCapHoldsForTheOneInPlaceOfTheLine() {
        qualities = emptyMap()
        val above = LivePlayback.Blocked(age = 16)
        blockOf("x").value = above
        test {
            breakOff()
            assertEquals("a", told())
            assertEquals(above, player.playback.value)

            blockOf("x").value = null
            runCurrent()
            assertEquals("a x", told())
            engine.describe(StreamInfo(hasPicture = true, audioChannels = 2))

            val ofLine = LivePlayback.Blocked(age = 18)
            blockOf("a").value = ofLine
            runCurrent()
            assertEquals(ofLine, player.playback.value)
            assertEquals(PlaybackState.Idle, engine.state.value)
        }
    }

    @Test
    fun nothingChangesWithoutAnotherSource() {
        qualities = emptyMap()
        standIns = emptyMap()
        test {
            breakOff()
            assertEquals("a a", told())
            assertNull(player.switched.value)
        }
    }
}
