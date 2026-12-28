package io.github.zimbrel.qorvel.tv.player.libvlc

import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Looper
import android.view.Surface
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.PlaybackTrack
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.Subtitles
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.VideoSize
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAudioManager
import org.robolectric.shadows.ShadowLog
import java.net.InetAddress
import java.net.Socket
import java.net.URL
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** What the libVLC engine adds to the contract: the order of the streams, the sound shared with the other apps, what it says of a failure. */
@RunWith(RobolectricTestRunner::class)
class LibVlcPlaybackEngineTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val system: ShadowAudioManager = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val gate = StreamGate()
    private lateinit var core: FakeVlcCore
    private var released = false
    // Robolectric moves its clock to the next task when the main looper waits: a stop that takes seconds is not to be taken for a stuck one.
    private val engine = LibVlcPlaybackEngine(context, okHttp, "QorveL-test/0", gate, ONE_HOUR_MS) { listener -> FakeVlcCore(listener).also { core = it } }

    @After
    fun tearDown() {
        if (!released) engine.release()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
    }

    private fun play(item: PlaybackItem = streams.playable) {
        engine.prepare(item)
        engine.play()
        awaitState(PlaybackState.Playing)
    }

    private fun awaitState(state: PlaybackState) = awaitOnMain({ "$state, but ${engine.state.value}" }) { engine.state.value == state }

    private fun awaitCall(call: String) = awaitOnMain({ "$call in ${core.calls}" }) { call in core.calls }

    private fun assertStays(state: PlaybackState) = repeat(20) {
        assertEquals(state, engine.state.value)
        Thread.sleep(5)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The system tells that the sound changes hands. */
    private fun focus(change: Int) {
        checkNotNull(system.lastAudioFocusRequest) { "the sound was never asked for" }.listener.onAudioFocusChange(change)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun awaitSoundGivenBack() =
        awaitOnMain("the sound given back") { system.lastAudioFocusRequest.audioFocusRequest === system.lastAbandonedAudioFocusRequest }

    @Test
    fun theStreamBeforeIsClosedBeforeTheNextOpens() {
        play()
        play(streams.otherPlayable)
        assertEquals(listOf("open", "stop", "open"), core.calls.filter { it == "open" || it == "stop" }.dropWhile { it == "stop" })
    }

    /** A stream libVLC reads with a network of its own waits for its turn all the same, and gives it back. */
    @Test
    fun aStreamOfAnotherProtocolTakesItsTurnToo() {
        val before = gate.ticket()
        gate.enter(before)
        core.playsByItself = false
        engine.prepare(PlaybackItem("rtsp://127.0.0.1/live"))
        engine.play()
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("beside another stream", "open" in core.calls)
        gate.leave(before)
        awaitCall("open")
        assertEquals("rtsp://127.0.0.1/live", core.opened.single().first)
        core.play()
        awaitState(PlaybackState.Playing)
        engine.stop()
        gate.awaitClosed()
        assertTrue("stopped first", core.calls.last() == "stop")
    }

    /** An https stream never reaches libVLC's own TLS and trust store: it is asked of the app's network, and libVLC reads a local address. */
    @Test
    fun anHttpsStreamIsOpenedAsALocalHttpAddress() {
        core.playsByItself = false
        engine.prepare(PlaybackItem("https://stream.example.test/live/1.ts"))
        engine.play()
        awaitCall("open")
        val address = core.opened.single().first
        assertTrue(address, address.startsWith("http://127.0.0.1:"))
        assertFalse(address, "example" in address)
        engine.stop()
        gate.awaitClosed()
    }

    /** The one schema read by libVLC itself that is encrypted: given as it is, with the trust store libVLC has. */
    @Test
    fun anRtmpsStreamIsGivenToLibVlcAsItIs() {
        core.playsByItself = false
        engine.prepare(PlaybackItem("rtmps://127.0.0.1/live/1"))
        engine.play()
        awaitCall("open")
        assertEquals("rtmps://127.0.0.1/live/1", core.opened.single().first)
        engine.stop()
        gate.awaitClosed()
    }

    @Test
    fun aStreamOfAnotherProtocolLeftWhileItWaitsNeverOpens() {
        val before = gate.ticket()
        gate.enter(before)
        engine.prepare(PlaybackItem("rtsp://127.0.0.1/live"))
        engine.play()
        Thread.sleep(100)
        engine.stop()
        gate.leave(before)
        play()
        assertEquals("the next one alone", 1, core.opened.size)
        engine.stop()
        gate.awaitClosed()
    }

    @Test
    fun aLibVlcThatDoesNotStartFailsTheStreamAndTellsNoAddress() {
        core.isBroken = true
        engine.prepare(streams.playable)
        engine.play()
        awaitState(PlaybackState.Failed(PlaybackError.DECODER))
        assertTrue(ShadowLog.getLogs().none { "127.0.0.1" in it.msg || it.throwable != null })
    }

    @Test
    fun aRefusedConnectionOfAnotherProtocolIsOfTheNetwork() {
        core.playsByItself = false
        engine.prepare(PlaybackItem("rtsp://127.0.0.1/live"))
        engine.play()
        awaitCall("open")
        core.tell { onError() }
        awaitState(PlaybackState.Failed(PlaybackError.NETWORK))
        gate.awaitClosed()
    }

    /** As a list whose segments come no more: libVLC may wait for the next one without a word. */
    @Test
    fun aStreamThatBreaksOffFailsEvenIfLibVlcNeverSaysItsEnd() {
        engine.prepare(streams.lostMidway)
        engine.play()
        awaitAtRealPace("Playing") { engine.state.value == PlaybackState.Playing }
        awaitAtRealPace("Failed") { engine.state.value == PlaybackState.Failed(PlaybackError.NETWORK) }
        assertEquals(1, streams.timesRequested(streams.lostMidway))
    }

    /** What came of it may be longer than what a stall is allowed: all of it is seen, a pause in it included. */
    @Test
    fun whatCameOfAStreamThatBreaksOffPlaysHoweverLongItLasts() {
        engine.prepare(streams.lostMidway)
        engine.play()
        awaitAtRealPace("Playing") { engine.state.value == PlaybackState.Playing }
        val looper = shadowOf(Looper.getMainLooper())
        for (second in 1..12) {
            core.tell { onTime(second * 1_000L) }
            looper.idleFor(Duration.ofSeconds(1))
            assertEquals("at $second s", PlaybackState.Playing, engine.state.value)
        }
        engine.pause()
        looper.idleFor(Duration.ofSeconds(20))
        assertEquals(PlaybackState.Paused, engine.state.value)
        engine.play()
        looper.idleFor(Duration.ofSeconds(4))
        assertEquals(PlaybackState.Playing, engine.state.value)
        looper.idleFor(Duration.ofSeconds(2))
        assertEquals(PlaybackState.Failed(PlaybackError.NETWORK), engine.state.value)
        assertEquals(1, streams.timesRequested(streams.lostMidway))
    }

    @Test
    fun aPlaceThatIsNotOnTheNetworkIsRefusedAtOnce() {
        for (url in listOf("file:///data/data/a.ts", "content://a/b", "nothing", "")) {
            engine.prepare(PlaybackItem(url))
            assertEquals(url, PlaybackState.Failed(PlaybackError.FORMAT), engine.state.value)
        }
        assertFalse("open" in core.calls)
    }

    @Test
    fun aStreamLibVlcCannotReadIsAMatterOfFormat() {
        core.playsByItself = false
        engine.prepare(streams.playable)
        engine.play()
        awaitCall("open")
        core.tell { onEnded() }
        awaitState(PlaybackState.Failed(PlaybackError.FORMAT))

        engine.prepare(streams.playable)
        engine.play()
        awaitOnMain("opened again") { core.opened.size == 2 }
        shadowOf(Looper.getMainLooper()).idle()
        core.tell { onError() }
        awaitState(PlaybackState.Failed(PlaybackError.FORMAT))
    }

    @Test
    fun aFailureTellsItsStatusAndLeavesNoAddressInTheLogs() {
        engine.prepare(PlaybackItem(streams.url("/live/fake-user/fake-password/1.ts"), mapOf("Referer" to "http://fake-referer.test/")))
        engine.play()
        awaitState(PlaybackState.Failed(PlaybackError.NETWORK, 404))
        val logged = ShadowLog.getLogs().joinToString("\n") { "${it.tag} ${it.msg} ${it.throwable}" }
        assertTrue("the status is said", "404" in logged)
        listOf("fake-user", "fake-password", "fake-referer", "/live/").forEach { assertFalse(it, it in logged) }
        val given = core.opened.toString()
        listOf("fake-user", "fake-password", "fake-referer").forEach { assertFalse(it, it in given) }
    }

    @Test
    fun whatIsStillSaidOfTheStreamBeforeIsNotTakenForTheNext() {
        play()
        core.playsByItself = false
        core.tell { onPictureSize(VideoSize(1, 1)); onTime(9_000); onEnded(); onError() }
        engine.prepare(streams.otherPlayable)
        engine.play()
        awaitOnMain("the next opened") { core.opened.size == 2 }
        assertStays(PlaybackState.Preparing)
        assertNull(engine.videoSize.value)
        assertEquals(0L, engine.positionMs)
        core.play()
        awaitState(PlaybackState.Playing)
        core.tell { onTime(1_500) }
        awaitOnMain("the position") { engine.positionMs == 1_500L }
    }

    /** It decides on its own: it opens nothing that nobody wants to see yet. */
    @Test
    fun nothingOpensBeforePlayIsAsked() {
        engine.prepare(streams.playable)
        assertStays(PlaybackState.Preparing)
        engine.pause()
        assertStays(PlaybackState.Paused)
        assertEquals(0, streams.requests.size)
        engine.play()
        awaitState(PlaybackState.Playing)
    }

    @Test
    fun aPauseAskedWhileItOpensHoldsOnceItIsThere() {
        core.playsByItself = false
        engine.prepare(streams.playable)
        engine.play()
        awaitCall("open")
        shadowOf(Looper.getMainLooper()).idle()
        engine.pause()
        core.play()
        awaitState(PlaybackState.Paused)
        awaitCall("pause")
        engine.play()
        awaitCall("resume")
        awaitState(PlaybackState.Playing)
    }

    @Test
    fun aStreamThatWaitsForItsServerIsPreparingAgain() {
        play()
        core.tell { onBuffering(20f) }
        awaitState(PlaybackState.Preparing)
        core.tell { onBuffering(100f) }
        awaitState(PlaybackState.Playing)
    }

    /** It tells each track, each picture output: none of it says that the sound is decoded. */
    @Test
    fun whatLibVlcTellsMeanwhileDoesNotShortenTheWaitForTheChannels() {
        core.playsByItself = false
        core.channels = 0
        engine.prepare(streams.playable)
        engine.play()
        awaitCall("open")
        core.play()
        repeat(BURST) { core.tell { onTracksChanged() } }
        // Not a moment passes on the main thread: what is told and answered runs, what waits does not.
        repeat(BURST) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals(PlaybackState.Preparing, engine.state.value)
        core.channels = 1
        core.findTracks()
        awaitState(PlaybackState.Playing)
        assertEquals(StreamInfo(hasPicture = true, audioChannels = 1), engine.streamInfo.value)
    }

    /** An HLS stream takes a second to fill its buffer, and says its channels after. */
    @Test
    fun theWaitForTheChannelsBeginsOnceTheBufferIsFull() {
        core.playsByItself = false
        core.channels = 0
        engine.prepare(streams.playable)
        engine.play()
        awaitCall("open")
        core.play()
        core.tell { onBuffering(20f) }
        repeat(TWO_SECONDS_OF_LOOKS) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(5)
        }
        assertEquals("nothing told yet", emptyList<PlaybackTrack>(), engine.tracks.value)
        core.channels = 1
        core.findTracks()
        core.tell { onBuffering(100f) }
        awaitState(PlaybackState.Playing)
        assertEquals(StreamInfo(hasPicture = true, audioChannels = 1), engine.streamInfo.value)
    }

    /** As an HLS stream starts, libVLC may still name a sound that is gone. */
    @Test
    fun aSoundNobodyAskedForIsLeftToTheStream() {
        core.sound = 99
        play()
        engine.setPreferredLanguages(audio = emptyList(), subtitles = emptyList())
        engine.release()
        released = true
        awaitCall("release")
        assertTrue("${core.calls}", core.calls.none { it.startsWith("audio") })
    }

    /** libVLC knows them once it has decoded some of the sound only. */
    @Test
    fun theChannelsOfTheSoundAreWaitedForButNotForLong() {
        core.channels = 0
        play()
        assertEquals(StreamInfo(hasPicture = true, audioChannels = null), engine.streamInfo.value)
    }

    @Test
    fun whatTheStreamGivesIsCountedFromEachItem() {
        play()
        core.pictures = 7
        awaitOnMain("the pictures") { engine.delivered().frames == 7L }
        assertTrue(engine.delivered().bytes > 0)
        core.playsByItself = false
        engine.prepare(streams.unreachable)
        assertEquals(Delivered.NOTHING, engine.delivered())
    }

    @Test
    fun theSubtitlesComeWithTheirTrackAlone() {
        core.subtitled = { true }
        val image = object : Subtitles {
            override val top = 0.8f
        }
        engine.setPreferredLanguages(audio = listOf("fr"), subtitles = emptyList())
        play()
        core.tell { onSubtitles(image) }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull("nobody asked for them", engine.subtitles.value)

        engine.setPreferredLanguages(audio = listOf("fr"), subtitles = listOf("fr"))
        assertNull("said, with nothing to read yet", engine.subtitles.value?.top)
        assertTrue(engine.subtitles.value != null)
        awaitCall("subtitle ${FakeVlcCore.TEXT}")
        core.tell { onSubtitles(image) }
        awaitOnMain("the subtitles") { engine.subtitles.value === image }
        engine.turnSubtitlesOff()
        assertNull(engine.subtitles.value)

        engine.forgetChoices()
        core.tell { onSubtitles(image) }
        awaitOnMain("the subtitles again") { engine.subtitles.value === image }
        engine.prepare(streams.playable)
        assertNull(engine.subtitles.value)
    }

    /** libVLC reads ahead: the first subtitles would be gone by the time their track is known. */
    @Test
    fun theSubtitlesStartWithTheStreamUnlessTurnedOff() {
        engine.setPreferredLanguages(audio = emptyList(), subtitles = listOf("fr-BE", "fr", "en"))
        play()
        engine.turnSubtitlesOff()
        play()
        assertEquals(listOf(listOf(":sub-language=fr,en"), emptyList()), core.opened.map { it.second })
    }

    /** The first sound heard is the right one, not that of the stream for an instant. */
    @Test
    fun theSoundStartsInTheLanguageWanted() {
        engine.setPreferredLanguages(audio = listOf("en", "fr"), subtitles = emptyList())
        play()
        assertTrue("${core.opened.single().second}", ":audio-language=en,fr" in core.opened.single().second)
        assertEquals("en", engine.playing.value[TrackKind.AUDIO]?.language)
        awaitCall("audio ${FakeVlcCore.ENGLISH}")
    }

    /** The start goes with the stream as an option of its opening, never as a seek once open. */
    @Test
    fun anItemWithAStartOpensThereInOneOpening() {
        play(PlaybackItem(streams.otherPlayable.url, startMs = 3_250))
        assertEquals(":start-time=3.250", core.opened.single().second.single { it.startsWith(":start-time") })
        assertEquals(1, core.opened.size)
        assertEquals(FakeVlcCore.LENGTH_MS, engine.durationMs)
        assertTrue(engine.positionMs >= 3_250)
    }

    /** What libVLC tells of the place it leaves, on its way, would throw the progress back for an instant. */
    @Test
    fun aMovieIsWhereItWasAskedToGoAtOnceAndStaysThere() {
        play(streams.movie)
        assertEquals(true, engine.isSeekable)
        engine.seekTo(4_000)
        val seen = mutableListOf(engine.positionMs)
        awaitCall("seek 4000")
        awaitOnMain("read from there") { seen += engine.positionMs; streams.requests.size == 2 }
        awaitState(PlaybackState.Playing)
        assertEquals(setOf(4_000L), (seen + engine.positionMs).toSet())
        assertEquals("bytes=0-", streams.requests.first().headers["Range"])
        assertEquals("bytes=${FakeVlcCore.PART_FROM}-", streams.requests.last().headers["Range"])
        assertEquals("the same opening", 1, core.opened.size)
    }

    @Test
    fun anItemWithoutAStartGivesNoStartOption() {
        play()
        assertTrue(core.opened.single().second.none { it.startsWith(":start-time") })
        assertEquals(0L, engine.positionMs)
    }

    @Test
    fun aSurfaceThatComesAfterTheStreamGetsThePicture() {
        play()
        val surface = Surface(SurfaceTexture(0))
        engine.setSurface(surface)
        assertSame(surface, core.surface)
        awaitCall("show picture")
        engine.prepare(streams.otherPlayable)
        assertSame("kept from a stream to the next", surface, core.surface)
        engine.stop()
        assertSame(surface, core.surface)
        engine.release()
        released = true
        awaitCall("release")
        assertNull("given back", core.surface)
        assertEquals("nothing left open", listOf("stop", "release"), core.calls.takeLast(2))
        surface.release()
    }

    /**
     * libVLC reads its layout listener twice on the main thread: the views are let go of once it has stopped, from the engine's own thread
     * (the core has the main thread do it), not by the main thread, which would wait for libVLC's lock meanwhile.
     */
    @Test
    fun theViewsAreLetGoOfAfterTheStopAndBeforeTheReleaseButNotByTheMainThread() {
        play()
        engine.release()
        released = true
        awaitCall("release")
        assertEquals(false, core.detachedOnMain)
        assertEquals(true, core.detachedAfterStop)
        assertEquals(true, core.detachedBeforeRelease)
    }

    @Test
    fun aSlowStopAndSlowViewsNeverHoldTheMainThreadLongerThanItWaitsForLibVlc() {
        play()
        core.stopTakesMs = 1_500
        core.detachTakesMs = 1_500
        val began = System.nanoTime()
        engine.release()
        released = true
        val tookMs = (System.nanoTime() - began) / 1_000_000
        assertTrue("the main thread waited $tookMs ms", tookMs < 1_000)
    }

    /** The wait of the main thread is for the stop, as before: a normal close does not wait for the views, which the engine's thread has let go of. */
    @Test
    fun aNormalReleaseDoesNotHoldTheMainThreadForTheViews() {
        play()
        core.detachTakesMs = 400
        val began = System.nanoTime()
        engine.release()
        released = true
        val tookMs = (System.nanoTime() - began) / 1_000_000
        assertTrue("the main thread waited $tookMs ms", tookMs < 250)
        awaitCall("release")
    }

    /** libVLC may wait for seconds for its own threads, and keeps its lock meanwhile. */
    @Test
    fun aSlowStopHoldsTheMainThreadForAMomentAtMost() {
        val surface = Surface(SurfaceTexture(0))
        engine.setSurface(surface)
        play()
        core.stopTakesMs = SLOW_STOP_MS
        engine.stop()
        assertQuick("the surface taken back") { engine.setSurface(null) }
        awaitOnMain("the surface let go of after the stop") { core.surface == null }
        val next = Surface(SurfaceTexture(0))
        play()
        engine.stop()
        assertQuick("another surface given") { engine.setSurface(next) }
        awaitOnMain("the other surface") { core.surface === next }
        play()
        released = true
        assertQuick("the release") { engine.release() }
        awaitCall("release")
        assertNull(core.surface)
        assertEquals("stopped before", listOf("stop", "release"), core.calls.takeLast(2))
        surface.release()
        next.release()
    }

    /** Told that the stream ends, libVLC plays out the seconds of sound it has before it stops. */
    @Test
    fun libVlcStopsBeforeItsStreamEndsAndAfterItsServerIsLeft() {
        for (leave in listOf<() -> Unit>({ engine.stop() }, { released = true; engine.release() })) MockWebServer().use { server ->
            val stream = TestStreams.ts.first()
            server.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT, everyTime = true)
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            WatchedConnections(server.port).use { connections ->
                core.stopTakesMs = 0
                engine.prepare(PlaybackItem(connections.url(stream.path)))
                engine.play()
                // Bytes are counted before they are given: left in between, a stream is closed at once, as one that waits for the player.
                var before = 0L
                awaitOnMain("all that its server sends") {
                    val now = engine.delivered().bytes
                    (now > 0 && now == before).also { before = now; Thread.sleep(SETTLE_MS) }
                }
                val stops = core.calls.count { it == "stop" }
                core.stopTakesMs = 1_000
                leave()
                awaitOnMain("its server left") { connections.openNow() == 0 }
                assertEquals("before libVLC stopped", stops, core.calls.count { it == "stop" })
                awaitOnMain("libVLC stopped") { core.calls.count { it == "stop" } > stops }
                assertEquals(true, core.stoppedBeforeTheEnd)
            }
        }
    }

    /** Its failure is told once it played out, without a wait for libVLC; the next stream opens after it is closed all the same. */
    @Test
    fun aStreamThatBrokeOffFailsWithoutWaitingForASlowStop() {
        val surface = Surface(SurfaceTexture(0))
        engine.setSurface(surface)
        core.ending = { true }
        core.stopTakesMs = SLOW_STOP_MS
        engine.prepare(streams.lostMidway)
        engine.play()
        awaitAtRealPace("Playing") { engine.state.value == PlaybackState.Playing }
        awaitAtRealPace("Failed") { engine.state.value == PlaybackState.Failed(PlaybackError.NETWORK) }
        assertQuick("the surface taken back") { engine.setSurface(null) }
        core.ending = { false }
        play()
        assertEquals(listOf("open", "stop", "open"), core.calls.filter { it == "open" || it == "stop" })
        surface.release()
    }

    /** The surface is destroyed as soon as it is taken back: nothing may draw on it any more. */
    @Test
    fun aSurfaceTakenBackWhileLibVlcStopsIsFreeOnReturn() {
        val surface = Surface(SurfaceTexture(0))
        engine.setSurface(surface)
        play()
        core.stopTakesMs = USUAL_STOP_MS
        engine.stop()
        engine.setSurface(null)
        assertNull(core.surface)
        surface.release()
    }

    /** Paused, a stream of the relay stops without playing out its sound. */
    @Test
    fun aStreamOfTheRelayIsPausedBeforeItIsStopped() {
        play()
        engine.stop()
        awaitCall("stop")
        assertEquals(listOf("silence", "stop"), core.calls.filter { it == "silence" || it == "stop" }.takeLast(2))
    }

    /** libVLC tells the server of such a stream that it pauses, and waits for its answer without a limit: a mute one would hold the stop for good. */
    @Test
    fun aStreamLibVlcReadsByItselfIsStoppedWithoutAPause() {
        core.playsByItself = false
        engine.prepare(PlaybackItem("rtsp://127.0.0.1/live"))
        engine.play()
        awaitCall("open")
        core.play()
        awaitState(PlaybackState.Playing)
        engine.stop()
        awaitCall("stop")
        assertFalse("${core.calls}", "silence" in core.calls)
    }

    /** libVLC does not pause while it waits for bytes: what is spent on it leaves the time of a usual stop. */
    @Test
    fun aSurfaceTakenBackWhileLibVlcDoesNotPauseIsFreeOnReturn() {
        val surface = Surface(SurfaceTexture(0))
        engine.setSurface(surface)
        play()
        core.silenceTakesMs = SLOW_STOP_MS
        core.stopTakesMs = USUAL_STOP_MS + 20
        engine.stop()
        engine.setSurface(null)
        assertNull(core.surface)
        surface.release()
    }

    private fun assertQuick(what: String, action: () -> Unit) {
        val start = System.nanoTime()
        action()
        val tookMs = (System.nanoTime() - start) / 1_000_000
        assertTrue("$what held the main thread for $tookMs ms", tookMs < SLOW_STOP_MS / 2)
    }

    @Test
    fun theSoundIsAskedForToPlayAsAFilmDoesAndGivenBackOnceStopped() {
        engine.prepare(streams.playable)
        assertNull("asked before playing", system.lastAudioFocusRequest)
        play()
        assertEquals(AudioManager.AUDIOFOCUS_GAIN, system.lastAudioFocusRequest.durationHint)
        val attributes = system.lastAudioFocusRequest.audioFocusRequest.audioAttributes
        assertEquals(AudioAttributes.USAGE_MEDIA to AudioAttributes.CONTENT_TYPE_MOVIE, attributes.usage to attributes.contentType)
        assertNull(system.lastAbandonedAudioFocusRequest)
        engine.stop()
        awaitSoundGivenBack()
    }

    @Test
    fun theSoundIsGivenBackWhenTheStreamEndsOrFailsOrTheEngineGoes() {
        play()
        core.tell { onEnded() }
        awaitState(PlaybackState.Idle)
        awaitSoundGivenBack()
        engine.prepare(streams.unreachable)
        engine.play()
        awaitState(PlaybackState.Failed(PlaybackError.NETWORK, 404))
        awaitSoundGivenBack()
        play()
        engine.release()
        released = true
        awaitSoundGivenBack()
    }

    /** libVLC says that it failed on a thread of its own, while the engine already leaves the stream for another. */
    @Test
    fun aFailureLibVlcIsAboutToSayIsNotTakenForTheNext() {
        val isAboutTo = CountDownLatch(1)
        core.beforeTelling = {
            core.beforeTelling = {}
            isAboutTo.countDown()
            val end = System.nanoTime() + HELD_MS * 1_000_000
            while (core.opened.size < 2 && System.nanoTime() < end) Thread.sleep(1)
        }
        engine.prepare(streams.unreachable)
        engine.play()
        // The main thread learns nothing of it meanwhile.
        assertTrue("it read the answer", isAboutTo.await(10, TimeUnit.SECONDS))
        awaitState(PlaybackState.Failed(PlaybackError.NETWORK, 404))
        play()
        assertStays(PlaybackState.Playing)
        assertEquals(2, core.opened.size)
    }

    @Test
    fun aLostSoundInterruptsUntilPlayIsAsked() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS)
        awaitState(PlaybackState.Interrupted)
        awaitCall("pause")
        val before = system.lastAudioFocusRequest
        engine.play()
        assertTrue("the sound asked for again", system.lastAudioFocusRequest !== before)
        assertStays(PlaybackState.Playing)
        awaitCall("resume")
    }

    @Test
    fun nothingGoesOnByItselfAfterALostSound() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertStays(PlaybackState.Interrupted)
    }

    @Test
    fun aSoundBorrowedHoldsThenGoesOnUnlessPausedMeanwhile() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertStays(PlaybackState.Held)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertStays(PlaybackState.Playing)
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertEquals(PlaybackState.Held, engine.state.value)
        engine.pause()
        assertEquals(PlaybackState.Paused, engine.state.value)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertStays(PlaybackState.Paused)
        engine.play()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        focus(AudioManager.AUDIOFOCUS_LOSS)
        assertStays(PlaybackState.Interrupted)
    }

    @Test
    fun theSoundMayGoWhileTheStreamOpens() {
        core.playsByItself = false
        engine.prepare(streams.playable)
        engine.play()
        awaitCall("open")
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertStays(PlaybackState.Held)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertStays(PlaybackState.Preparing)
        focus(AudioManager.AUDIOFOCUS_LOSS)
        core.play()
        assertStays(PlaybackState.Interrupted)
        awaitCall("pause")
    }

    @Test
    fun aRefusedSoundOpensNothing() {
        system.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        engine.prepare(streams.playable)
        engine.play()
        assertStays(PlaybackState.Interrupted)
        assertFalse("open" in core.calls)
        system.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        engine.play()
        awaitState(PlaybackState.Playing)
    }

    @Test
    fun anAppHeardOverLowersTheVolume() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        awaitCall("volume 0.2")
        assertStays(PlaybackState.Playing)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        awaitCall("volume 1.0")
    }

    /** libVLC has no output to lower yet. */
    @Test
    fun aVolumeLoweredWhileTheStreamOpensIsLoweredOnceItPlays() {
        core.playsByItself = false
        engine.prepare(streams.playable)
        engine.play()
        awaitCall("open")
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        assertFalse("volume 0.2" in core.calls)
        core.play()
        awaitState(PlaybackState.Playing)
        awaitCall("volume 0.2")
    }

    @Test
    fun headphonesPulledOutInterrupt() {
        play()
        context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        awaitState(PlaybackState.Interrupted)
        assertStays(PlaybackState.Interrupted)
        engine.play()
        awaitState(PlaybackState.Playing)
    }

    /** An engine of its own, whose core is given back with it: the stop of libVLC can be made to never return. */
    private fun stuckable(stuckAfterMs: Long = 300): Pair<LibVlcPlaybackEngine, () -> FakeVlcCore> {
        var made: FakeVlcCore? = null
        val own = LibVlcPlaybackEngine(context, okHttp, "QorveL-test/0", gate, stuckAfterMs) { listener -> FakeVlcCore(listener).also { made = it } }
        return own to { checkNotNull(made) }
    }

    @Test
    fun aStopThatNeverReturnsLeavesTheEngineStuckAndTheNextStreamOfTheRelayFree() {
        val (own, core) = stuckable()
        try {
            own.prepare(streams.playable)
            own.play()
            awaitOnMain("it plays") { own.state.value == PlaybackState.Playing }
            core().stopNeverReturns = true
            own.stop()
            assertFalse("not at once: a stop may take a moment", own.isStuck)
            awaitOnMain({ "stuck, but ${own.state.value}" }) { own.isStuck }
            assertEquals(PlaybackState.Failed(PlaybackError.STUCK), own.state.value)
            // The connections of a relayed stream were closed before the stop: the gate is free for the next play.
            val next = gate.ticket()
            gate.enter(next)
            gate.leave(next)
            assertFalse(gate.hasUnknown)
            // Nothing more is asked of it, and it does not wait for its thread.
            own.prepare(streams.otherPlayable)
            assertEquals(PlaybackState.Failed(PlaybackError.STUCK), own.state.value)
            assertFalse("open" in core().calls.drop(1))
        } finally {
            core().unstick()
            own.release()
        }
    }

    /** The one libVLC reads the stream left through is kept for it to stop first, which it never does; the stream that waits has none. */
    @Test
    fun aStopThatNeverReturnsKeepsNoConnectionToLibVlc() = MockWebServer().use { server ->
        val stream = TestStreams.ts.first()
        server.dispatcher = TestStreams.stallingDispatcher(stream, TestStreams.Stall.SILENT, everyTime = true)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        val (own, core) = stuckable()
        try {
            core().playsByItself = false
            own.prepare(PlaybackItem("http://127.0.0.1:${server.port}${stream.path}"))
            own.play()
            awaitOnMain("opened") { core().calls.contains("open") }
            val address = URL(core().opened.single().first)
            Socket(address.host, address.port).use { player ->
                player.soTimeout = CLOSED_WITHIN_MS
                player.getOutputStream().write("GET ${address.path} HTTP/1.1\r\n\r\n".toByteArray())
                assertTrue("nothing given", player.getInputStream().read() >= 0)
                core().stopNeverReturns = true
                own.stop()
                own.prepare(streams.playable)
                own.play()
                awaitOnMain({ "stuck, but ${own.state.value}" }) { own.isStuck }
                // Up to its end: a connection still open would run out of time instead.
                player.getInputStream().readBytes()
            }
            assertFalse("libVLC came back", "stop" in core().calls)
            assertEquals("the one that waits opens nothing", 1, core().opened.size)
            assertEquals("nor asks its server", 0, streams.timesRequested(streams.playable))
        } finally {
            core().unstick()
            own.release()
        }
    }

    @Test
    fun aStopThatNeverReturnsOnAStreamOfLibVlcKeepsItsTurnForGood() {
        val (own, core) = stuckable()
        try {
            core().playsByItself = false
            own.prepare(PlaybackItem("rtsp://127.0.0.1/live"))
            own.play()
            awaitOnMain("opened") { core().calls.contains("open") }
            core().stopNeverReturns = true
            own.stop()
            awaitOnMain({ "stuck, but ${own.state.value}" }) { own.isStuck }
            assertTrue("it is not known to be closed", gate.hasUnknown)
            val next = gate.ticket()
            assertThrows(StreamGate.StillOpenForGoodException::class.java) { gate.enter(next) }
            // Told closed after all, it lets the others by.
            core().unstick()
            awaitOnMain("the turn is given back") { !gate.hasUnknown }
        } finally {
            core().unstick()
            own.release()
        }
    }

    @Test
    fun aStopThatReturnsLateOpensNothingOfWhatWaitedBehindIt() {
        val (own, core) = stuckable()
        try {
            own.prepare(streams.playable)
            own.play()
            awaitOnMain("it plays") { own.state.value == PlaybackState.Playing }
            core().stopNeverReturns = true
            own.stop()
            own.prepare(streams.otherPlayable)
            own.play()
            awaitOnMain({ "stuck, but ${own.state.value}" }) { own.isStuck }
            core().unstick()
            Thread.sleep(500)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("the one that waited was left: libVLC opens nothing of it", 1, core().calls.count { it == "open" })
            val next = gate.ticket()
            gate.enter(next)
            gate.leave(next)
        } finally {
            core().unstick()
            own.release()
        }
    }

    @Test
    fun aStopThatNeverReturnsOnADirectStreamIsNotedEvenOnceTheEngineIsReleased() {
        val (own, core) = stuckable()
        try {
            core().playsByItself = false
            own.prepare(PlaybackItem("rtsp://127.0.0.1/live"))
            own.play()
            awaitOnMain("opened") { core().calls.contains("open") }
            core().stopNeverReturns = true
            own.stop()
            // The screen is left at once, as when quitting.
            own.release()
            awaitOnMain("its connection is not known to be closed") { gate.hasUnknown }
        } finally {
            core().unstick()
        }
    }

    @Test
    fun aDirectStreamLeftWhileItWaitsForItsTurnIsNotTakenForAStopThatNeverReturns() {
        val (own, core) = stuckable()
        val other = gate.ticket()
        gate.enter(other)
        try {
            own.prepare(PlaybackItem("rtsp://127.0.0.1/live"))
            own.play()
            Thread.sleep(100)
            own.stop()
            // The clock of the main thread runs on: what was armed for 300 ms would have fired.
            shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)
            assertFalse("libVLC was never asked to stop: it is not to blame", own.isStuck)
        } finally {
            gate.leave(other)
            core().unstick()
            own.release()
        }
    }

    @Test
    fun anEngineLeftStuckIsCountedForTheProcessEvenOnceReleased() {
        val (own, core) = stuckable()
        try {
            own.prepare(streams.playable)
            own.play()
            awaitOnMain("it plays") { own.state.value == PlaybackState.Playing }
            core().stopNeverReturns = true
            own.stop()
            own.release()
            awaitOnMain("it is counted") { gate.stuckEngines == 1 }
        } finally {
            core().unstick()
        }
    }

    @Test
    fun anEngineWhoseStopCameBackAfterAllIsNoLongerCounted() {
        val (own, core) = stuckable()
        try {
            own.prepare(streams.playable)
            own.play()
            awaitOnMain("it plays") { own.state.value == PlaybackState.Playing }
            core().stopNeverReturns = true
            own.stop()
            own.release()
            awaitOnMain("it is counted") { gate.stuckEngines == 1 }
            core().unstick()
            awaitOnMain("it is counted no more") { gate.stuckEngines == 0 }
        } finally {
            core().unstick()
        }
    }

    /** What libVLC was asked for and does not return from is not only the stop: once the stream is left, the wait starts. */
    @Test
    fun anOpenThatNeverReturnsIsTakenForAStuckEngineOnceTheStreamIsLeft() {
        val (own, core) = stuckable()
        try {
            core().openNeverReturns = true
            own.prepare(streams.playable)
            own.play()
            awaitOnMain("libVLC is asked to open") { core().calls.contains("open") }
            own.stop()
            awaitOnMain({ "stuck, but ${own.state.value}" }) { own.isStuck }
        } finally {
            core().unstick()
            own.release()
        }
    }

    @Test
    fun aStopThatReturnsInTimeLeavesTheEngineAsItWas() {
        val (own, core) = stuckable()
        try {
            own.prepare(streams.playable)
            own.play()
            awaitOnMain("it plays") { own.state.value == PlaybackState.Playing }
            core().stopTakesMs = 100
            own.stop()
            Thread.sleep(600)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(own.isStuck)
            assertEquals(PlaybackState.Idle, own.state.value)
        } finally {
            own.release()
        }
    }
}

/** Runs the main thread until [condition] holds. */
internal fun awaitOnMain(what: String, condition: () -> Boolean) = awaitOnMain({ what }, condition)

/** [what] is asked for once the wait is over: it may tell where things are then. */
internal fun awaitOnMain(what: () -> String, condition: () -> Boolean) = try {
    RobolectricUtil.runMainLooperUntil(10_000L) { condition() }
} catch (e: TimeoutException) {
    throw AssertionError("not reached: ${what()}", e)
}

private const val BURST = 10
private const val ONE_HOUR_MS = 3_600_000L
private const val SLOW_STOP_MS = 2_000L
private const val USUAL_STOP_MS = 100L

/** Longer than the relay takes to give what it has. */
private const val SETTLE_MS = 50L

/** Without a byte: more than the relay waits for libVLC to stop. */
private const val CLOSED_WITHIN_MS = 8_000
private const val TWO_SECONDS_OF_LOOKS = 40

/** Longer than the engine takes to open the next stream. */
private const val HELD_MS = 1_000L
