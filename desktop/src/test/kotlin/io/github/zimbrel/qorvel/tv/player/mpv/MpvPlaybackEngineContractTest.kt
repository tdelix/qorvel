package io.github.zimbrel.qorvel.tv.player.mpv

import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.LocalStreams
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackEngineContract
import io.github.zimbrel.qorvel.tv.player.PlaybackEngineHarness
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.RelayStreams
import io.github.zimbrel.qorvel.tv.player.StreamGate
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import okhttp3.OkHttpClient
import org.junit.Assume
import org.junit.BeforeClass

/** The engine of the PC passes the contract suite on the local streams, libmpv replaced: its states, choices of tracks, network and errors. */
class MpvPlaybackEngineContractTest : PlaybackEngineContract<PictureOutput>() {
    override fun harness(): PlaybackEngineHarness<PictureOutput> = MpvHarness { streams, listener ->
        FakeMpvCore(listener).apply {
            isSubtitled = { streams.lastRequested() == streams.subtitled }
            isEnding = { streams.lastRequested() == streams.lostMidway }
        }
    }
}

/** The same with the libmpv of the system, without a window nor a sound: skipped where there is none. */
class NativeMpvContractTest : PlaybackEngineContract<PictureOutput>() {
    // FFmpeg reads the beginning of a list before it goes anywhere in it.
    override fun harness(): PlaybackEngineHarness<PictureOutput> = MpvHarness(isStartHonored = false) { _, listener ->
        nativeCore(listener)
    }

    /** With the sound of this machine, which may have none; that of the stream is a silence. */
    @Test
    fun aPicturePlayedToItsEndIsIdleWhateverPlaysTheSound() {
        val harness = MpvHarness { _, listener -> NativeMpvCore(MpvLibrary.find(), MpvPlaybackEngine.OPTIONS, MpvPlaybackEngine.OBSERVED, listener) }
        val engine = harness.onEngine(harness::newEngine)
        try {
            harness.onEngine { engine.setSurface(harness.surface()); engine.prepare(harness.playable); engine.play() }
            harness.awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
            harness.awaitUntil("over") { engine.state.value.let { it == PlaybackState.Idle || it is PlaybackState.Failed } }
            assertEquals(PlaybackState.Idle, engine.state.value)
        } finally {
            harness.onEngine(engine::release)
            harness.close()
        }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun needsLibmpv() = Assume.assumeTrue("no libmpv here", runCatching { MpvLibrary.find() }.isSuccess)
    }
}

/** As the app has it, but for the sound. */
internal fun nativeCore(listener: MpvCore.Listener): MpvCore =
    NativeMpvCore(MpvLibrary.find(), MpvPlaybackEngine.OPTIONS + ("ao" to "null"), MpvPlaybackEngine.OBSERVED, listener)

internal class MpvHarness(
    override val isStartHonored: Boolean = true,
    private val streamsOver: (OkHttpClient, StreamGate) -> LocalStreams = { okHttp, gate -> RelayStreams(okHttp, "QorveL-test/0", gate) },
    private val newCore: (LocalStreamServer, MpvCore.Listener) -> MpvCore,
) : PlaybackEngineHarness<PictureOutput> {
    private val server = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val main = Executors.newSingleThreadExecutor { Thread(it, "test-main").apply { isDaemon = true } }
    private val output = MemoryPictures()

    /** One for all the engines, as in the app. */
    private val gate = StreamGate()

    override fun newEngine(): PlaybackEngine<PictureOutput> = MpvPlaybackEngine(streamsOver(okHttp, gate), main) { newCore(server, it) }

    override val playable: PlaybackItem get() = server.playable
    override val otherPlayable: PlaybackItem get() = server.otherPlayable
    override val subtitled: PlaybackItem get() = server.subtitled
    override val lostMidway: PlaybackItem get() = server.lostMidway
    override val movie: PlaybackItem get() = server.movie
    override val wholeMovie: PlaybackItem get() = server.wholeMovie
    override val unreachable: PlaybackItem get() = server.unreachable

    override fun surface(): PictureOutput = output

    override fun <T> onEngine(action: () -> T): T = try {
        main.submit(Callable { action() }).get(30, TimeUnit.SECONDS)
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    override fun awaitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!onEngine(condition)) {
            if (System.nanoTime() > end) throw AssertionError("not reached: $what")
            Thread.sleep(5)
        }
    }

    override fun lastRequested(): PlaybackItem? = server.lastRequested()

    override fun timesRequested(item: PlaybackItem): Int = server.timesRequested(item)

    override fun requestedPaths(): List<String> = server.paths()

    override fun close() {
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        main.shutdown()
    }
}
