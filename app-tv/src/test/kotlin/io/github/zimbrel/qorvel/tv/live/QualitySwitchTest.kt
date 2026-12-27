package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.tv.player.FakePlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
 * A line of several qualities whose stream stalls or breaks off goes on with its next quality, one stream at a time, never back to a
 * better one, each quality tried once a minute at most. Over a fake engine in virtual time: `a` stands for `a`, `a-hd` and `a-sd`, in the
 * order they are played; `b` is alone.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QualitySwitchTest {

    private val engine = FakePlaybackEngine<Any>()
    private val wanted = MutableStateFlow(openLive("a"))

    /** An address asked for: of which quality, at what virtual time, and what the engine did then. */
    private data class Asked(val quality: String, val at: Long, val engine: PlaybackState, val said: LivePlayback)

    private val asked = mutableListOf<Asked>()
    /** The lines as the list gives them; none once the qualities of a channel are not grouped. */
    private var lines = mapOf("a" to listOf("a", "a-hd", "a-sd"))

    /** Whether the provider has nothing for a replay. */
    private var noReplay = false

    /** The qualities whose address fails, and how. */
    private val unreachable = mutableMapOf<String, Exception>()
    private lateinit var scope: TestScope
    private lateinit var player: LivePlayer<String>

    private fun test(body: suspend TestScope.() -> Unit) = runTest {
        scope = this
        player = LivePlayer(
            engine, wanted,
            replayOf = { channel, _, from ->
                asked += Asked("replay $channel", testScheduler.currentTime, engine.state.value, player.playback.value)
                if (noReplay) return@LivePlayer null
                ReplayItem(PlaybackItem("http://stream.invalid/replay/$channel/${asked.size}"), from, fromAnyTime = true)
            },
            qualitiesOf = { lines[it].orEmpty() },
            timeSource = testScheduler.timeSource,
        ) { quality ->
            asked += Asked(quality, testScheduler.currentTime, engine.state.value, player.playback.value)
            unreachable[quality]?.let { throw it }
            PlaybackItem("http://stream.invalid/$quality/${asked.size}")
        }
        backgroundScope.launch { player.run() }
        runCurrent()
        engine.describe(StreamInfo(hasPicture = true, audioChannels = 2))
        body()
    }

    private fun TestScope.pass(time: Duration) {
        advanceTimeBy(time)
        runCurrent()
    }

    private fun TestScope.now() {
        runCurrent()
    }

    private fun qualities() = asked.map { it.quality }

    @Test
    fun aPictureThatNoLongerComesForEightSecondsGoesOnWithTheNextQuality() = test {
        pass(20.seconds)
        engine.flowing = false
        pass(LivePlayer.STALLED_AFTER)
        assertEquals(listOf("a", "a-hd"), qualities())
        assertEquals("at once", 28L, asked.last().at / 1_000)
        assertEquals("closed before the next address was asked", PlaybackState.Idle, asked.last().engine)
        // The same line, opened again under its last picture: still watched.
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
        assertEquals("a", wanted.value.channel)
        assertEquals("a-hd", wanted.value.variant)
        assertEquals("http://stream.invalid/a-hd/2", engine.item?.url)
    }

    @Test
    fun whatBreaksOffOnTheWayOrInTheDeviceGoesOnWithTheNextQuality() {
        val failures: List<(FakePlaybackEngine<Any>) -> Unit> = listOf(
            { it.fail(PlaybackError.NETWORK) },
            { it.fail(PlaybackError.FORMAT) },
            { it.fail(PlaybackError.DECODER) },
            { it.end() },
        )
        for (failure in failures) {
            asked.clear()
            wanted.value = openLive("a")
            test {
                pass(2.seconds)
                failure(engine)
                now()
                assertEquals(listOf("a", "a-hd"), qualities())
                assertEquals(PlaybackState.Idle, asked.last().engine)
                assertEquals("a-hd", wanted.value.variant)
            }
        }
    }

    @Test
    fun anAddressThatCannotBeReachedGoesOnWithTheNextQuality() {
        unreachable["a"] = NetException.Transport("reset")
        test {
            assertEquals(listOf("a", "a-hd"), qualities())
            assertEquals("a-hd", wanted.value.variant)
        }
    }

    /** A status is the provider's answer: every quality of the line is on the same server, which would see a burst. */
    @Test
    fun aStatusNeverSwitches() {
        val statuses = listOf(PlaybackError.NETWORK to 503, PlaybackError.NETWORK to 404, PlaybackError.LIMIT_REACHED to 403, PlaybackError.LIMIT_REACHED to 509)
        for ((error, status) in statuses) {
            asked.clear()
            wanted.value = openLive("a")
            test {
                pass(2.seconds)
                engine.fail(error, status)
                pass(2.minutes)
                assertEquals(listOf("a"), qualities())
                assertEquals(LivePlayback.Failed(LiveFailure.Stream(error, status), retrying = false), player.playback.value)
                assertNull(wanted.value.variant)
            }
        }
    }

    /** A libVLC given up for good fails the same way for every quality: none is tried. */
    @Test
    fun aLibVlcGivenUpNeverSwitches() {
        for (error in listOf(PlaybackError.STUCK, PlaybackError.STUCK_FOR_GOOD)) {
            asked.clear()
            wanted.value = openLive("a")
            test {
                pass(2.seconds)
                engine.fail(error)
                pass(2.minutes)
                assertEquals("$error", listOf("a"), qualities())
                assertNull(wanted.value.variant)
            }
        }
    }

    @Test
    fun anAddressRefusedWithAStatusNeverSwitches() {
        unreachable["a"] = NetException.HttpStatus(503)
        test {
            pass(2.minutes)
            assertEquals(listOf("a"), qualities())
            val failed = player.playback.value as LivePlayback.Failed
            assertTrue(failed.cause is LiveFailure.Address)
            assertEquals(false, failed.retrying)
        }
    }

    /** A replay is that of the line, whatever quality played. */
    @Test
    fun aReplayNeverSwitches() = test {
        wanted.value = openReplay("a", LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 30.minutes), "Film"))
        now()
        pass(2.seconds)
        engine.end()
        pass(2.minutes)
        assertTrue(qualities().toString(), qualities().drop(1).all { it == "replay a" })
        assertTrue(qualities().none { it.startsWith("a-") })
    }

    @Test
    fun aReplayTheProviderDoesNotHaveNeverSwitches() = test {
        noReplay = true
        wanted.value = openReplay("a", LiveReplay(ReplaySlot(SAMPLE_TIME - 90.minutes, SAMPLE_TIME - 30.minutes), "Film"))
        pass(2.minutes)
        assertEquals(listOf("a", "replay a"), qualities())
        assertEquals(LivePlayback.Failed(LiveFailure.NoReplay, retrying = false), player.playback.value)
    }

    /** Never back to a better one, which would be one more connection: the last quality is reconnected as a channel alone is. */
    @Test
    fun theLastQualityIsReconnectedAndNoBetterOneIsTriedAgain() = test {
        pass(2.seconds)
        engine.end()
        now()
        engine.end()
        now()
        assertEquals(listOf("a", "a-hd", "a-sd"), qualities())
        engine.flowing = false
        engine.end()
        now()
        assertEquals(listOf("a", "a-hd", "a-sd", "a-sd"), qualities())
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
        val cut = asked.last().at
        pass(LivePlayer.STALLED_AFTER * 3 + LivePlayer.RETRY_DELAYS[1])
        assertEquals("said not to answer from the third failure", LivePlayback.Failed(LiveFailure.Stalled, retrying = true), player.playback.value)
        pass(3.minutes)
        assertEquals(setOf("a-sd"), qualities().drop(2).toSet())
        // At once, then the waits of a channel alone: each try stalls 8 seconds on.
        assertEquals(listOf(0L, 16L, 54L, 122L, 190L), asked.drop(3).map { (it.at - cut) / 1_000 })
        assertEquals("a-sd", wanted.value.variant)
    }

    /** What this device cannot read of the last quality is said, as for a channel alone: another try would read no better. */
    @Test
    fun theLastQualityUnreadableIsSaidAndNotTriedAgain() = test {
        pass(2.seconds)
        engine.end()
        now()
        engine.end()
        now()
        engine.fail(PlaybackError.DECODER)
        pass(3.minutes)
        assertEquals(listOf("a", "a-hd", "a-sd"), qualities())
        assertEquals(LivePlayback.Failed(LiveFailure.Stream(PlaybackError.DECODER), retrying = false), player.playback.value)
    }

    /** A quality chosen by hand may be switched to again at once: the viewer asked for it. */
    @Test
    fun aQualityChosenByHandCountsAgainFromNothing() = test {
        pass(2.seconds)
        engine.end()
        now()
        assertEquals("a-hd", wanted.value.variant)
        wanted.value = wanted.value.withQuality("a-sd")
        now()
        wanted.value = wanted.value.withQuality("a-hd")
        now()
        wanted.value = wanted.value.withQuality(null)
        now()
        pass(2.seconds)
        engine.end()
        now()
        assertEquals(listOf("a", "a-hd", "a-sd", "a-hd", "a", "a-hd"), qualities())
        assertEquals("a-hd", wanted.value.variant)
    }

    @Test
    fun aQualityChosenByHandGoesOnWithTheOneAfterIt() = test {
        wanted.value = wanted.value.withQuality("a-hd")
        now()
        pass(2.seconds)
        engine.end()
        now()
        assertEquals(listOf("a", "a-hd", "a-sd"), qualities())
        assertEquals("a-sd", wanted.value.variant)
    }

    /** It is what the viewer asked for: only the user of the app has it change. */
    @Test
    fun aQualityChosenByHandPlaysOnOnceItLeftItsLine() = test {
        wanted.value = wanted.value.withQuality("a-hd")
        now()
        lines = mapOf("a" to listOf("a", "a-sd"))
        pass(2.seconds)
        engine.end()
        now()
        assertEquals(listOf("a", "a-hd", "a-hd"), qualities())
        assertEquals("a-hd", wanted.value.variant)
    }

    /** Each quality once a minute at most: a line whose qualities all break off does not go round them. */
    @Test
    fun aQualityIsTriedAgainByItselfOnlyAMinuteLater() = test {
        pass(2.seconds)
        repeat(2) {
            engine.end()
            now()
        }
        assertEquals(listOf("a", "a-hd", "a-sd"), qualities())
        pass(2.seconds)

        // The best one chosen again by hand, within the minute.
        wanted.value = wanted.value.withQuality(null)
        now()
        pass(2.seconds)
        engine.end()
        now()
        assertEquals("reconnected", listOf("a", "a-hd", "a-sd", "a", "a"), qualities())
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
        assertNull(wanted.value.variant)

        pass(1.minutes)
        engine.end()
        now()
        assertEquals(listOf("a", "a-hd", "a-sd", "a", "a", "a-hd"), qualities())
        assertEquals("a-hd", wanted.value.variant)
    }

    /** Qualities not grouped: each its own line, reconnected as a channel alone is. */
    @Test
    fun aLineOfOneQualityIsReconnected() {
        lines = emptyMap()
        test {
            pass(2.seconds)
            engine.end()
            now()
            assertEquals(listOf("a", "a"), qualities())
            assertEquals(LivePlayback.Reconnecting, asked.last().said)
        }
    }

    @Test
    fun aChannelAloneIsReconnected() = test {
        wanted.value = openLive("b")
        now()
        pass(2.seconds)
        engine.end()
        now()
        assertEquals(listOf("a", "b", "b"), qualities())
        assertEquals(LivePlayback.Reconnecting, asked.last().said)
    }

    /** Nothing is asked for what is not to play: neither paused, nor while another app has the sound. */
    @Test
    fun nothingSwitchesWhilePaused() = test {
        pass(2.seconds)
        wanted.value = wanted.value.copy(paused = true)
        now()
        engine.end()
        pass(10.minutes)
        assertEquals(listOf("a"), qualities())
        wanted.value = wanted.value.copy(paused = false)
        now()
        assertEquals("the same quality, opened again", listOf("a", "a"), qualities())

        engine.hold()
        now()
        engine.end()
        pass(10.minutes)
        assertEquals(listOf("a", "a"), qualities())
    }

    @Test
    fun eachSwitchIsToldOnceAndAChoiceByHandIsNot() = test {
        assertNull(player.switched.value)
        pass(2.seconds)
        engine.end()
        now()
        val first = player.switched.value
        assertEquals("a", first?.line)
        assertEquals("a-hd", first?.to)
        engine.end()
        now()
        val second = player.switched.value
        assertTrue(second !== first)
        assertEquals("a-sd", second?.to)

        wanted.value = wanted.value.withQuality("a-hd")
        now()
        assertTrue("nothing new", player.switched.value === second)
    }
}
