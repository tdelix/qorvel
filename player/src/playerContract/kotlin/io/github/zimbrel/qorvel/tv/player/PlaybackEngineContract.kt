package io.github.zimbrel.qorvel.tv.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/**
 * What every [PlaybackEngine] must do, written once: the fake engine, Media3 on the JVM
 * and on API 24, and libVLC pass it without a changed assertion. A subclass only supplies the
 * [harness]: the engine, the items of the local test streams and the way to wait for them.
 */
abstract class PlaybackEngineContract<S : Any> {

    protected abstract fun harness(): PlaybackEngineHarness<S>

    protected lateinit var harness: PlaybackEngineHarness<S>
        private set
    protected lateinit var engine: PlaybackEngine<S>
        private set
    private var released = false

    @Before
    fun setUpEngine() {
        harness = harness()
        engine = harness.onEngine { harness.newEngine() }
        harness.onEngine { engine.setSurface(harness.surface()) }
    }

    @After
    fun tearDownEngine() {
        if (!released) harness.onEngine { engine.release() }
        harness.close()
    }

    @Test
    fun newEngineIsIdleWithNoTrackNoPictureAndRefusesToPlay() {
        harness.onEngine {
            assertEquals(PlaybackState.Idle, engine.state.value)
            assertEquals(emptyList<PlaybackTrack>(), engine.tracks.value)
            assertNull(engine.videoSize.value)
            assertNull(engine.streamInfo.value)
            assertEquals(0L, engine.positionMs)
            assertNull(engine.durationMs)
        }
        assertRefused<IllegalStateException>("play before prepare") { engine.play() }
    }

    @Test
    fun prepareIsPreparingWithNoTrackAtOnce() {
        harness.onEngine {
            engine.prepare(harness.playable)
            assertEquals(PlaybackState.Preparing, engine.state.value)
            assertEquals(emptyList<PlaybackTrack>(), engine.tracks.value)
            assertNull(engine.streamInfo.value)
        }
    }

    @Test
    fun playReachesPlayingWithFrenchAndEnglishAudioAndThePictureSize() {
        prepareAndPlay(harness.playable)
        harness.onEngine {
            val audio = engine.tracks.value.filter { it.kind == TrackKind.AUDIO }
            assertEquals("audio tracks $audio", setOf("fr", "en"), audio.map { it.language }.toSet())
            assertEquals(2, audio.size)
            assertEquals(VideoSize(TEST_PICTURE_SIZE, TEST_PICTURE_SIZE), engine.videoSize.value)
            assertEquals(StreamInfo(hasPicture = true, audioChannels = TEST_AUDIO_CHANNELS), engine.streamInfo.value)
        }
    }

    @Test
    fun pauseKeepsTheItemAndPlayResumes() {
        prepareAndPlay(harness.playable)
        harness.onEngine { engine.pause() }
        harness.awaitUntil("Paused") { engine.state.value == PlaybackState.Paused }
        harness.onEngine { engine.play() }
        harness.awaitUntil("Playing again") { engine.state.value == PlaybackState.Playing }
        assertEquals(harness.playable, harness.lastRequested())
    }

    @Test
    fun prepareReplacesThePlayingItem() {
        prepareAndPlay(harness.playable)
        harness.onEngine {
            engine.prepare(harness.otherPlayable)
            assertEquals(PlaybackState.Preparing, engine.state.value)
            assertEquals(emptyList<PlaybackTrack>(), engine.tracks.value)
            assertNull(engine.streamInfo.value)
            engine.play()
        }
        awaitPlayingWithTracks()
        assertEquals(harness.otherPlayable, harness.lastRequested())
    }

    @Test
    fun stopGoesIdleRefusesToPlayAndPreparesAgain() {
        prepareAndPlay(harness.playable)
        harness.onEngine {
            engine.stop()
            assertEquals(PlaybackState.Idle, engine.state.value)
            assertEquals(0L, engine.positionMs)
            // A screen would take them for those of what comes next.
            assertNull(engine.videoSize.value)
            assertNull(engine.streamInfo.value)
        }
        assertRefused<IllegalStateException>("play after stop") { engine.play() }
        prepareAndPlay(harness.playable)
    }

    /** One connection, opened at the start: the stream is not read from its beginning first, then asked again from there (one connection, one request). */
    @Test
    fun anItemPreparedWithAStartBeginsThereAndOpensNothingBeforeIt() {
        harness.onEngine {
            engine.prepare(PlaybackItem(harness.otherPlayable.url, engine = harness.otherPlayable.engine, startMs = START_MS))
            assertNull("no length before the stream said it", engine.durationMs)
            assertEquals(START_MS, engine.positionMs)
            engine.play()
        }
        awaitPlayingWithTracks()
        harness.awaitUntil("a length") { engine.durationMs != null }
        harness.onEngine {
            if (harness.isStartHonored) assertTrue("starts at ${engine.positionMs}", engine.positionMs >= START_MS)
            assertTrue("lasts ${engine.durationMs}", engine.durationMs!! >= START_MS)
        }
        if (harness.isStartHonored) {
            harness.requestedPaths()?.let { paths -> assertTrue("opened before its start: $paths", paths.none { it.endsWith("/segment0.ts") }) }
        }
    }

    @Test
    fun aMovieWhoseServerGivesPartsGoesOnFromWhereItIsAsked() {
        prepareAndPlay(harness.movie)
        harness.awaitUntil("seekable") { engine.isSeekable == true }
        harness.onEngine {
            engine.seekTo(START_MS)
            assertTrue("at once, but at ${engine.positionMs}", engine.positionMs >= START_MS)
            assertTrue("${engine.state.value}", engine.state.value == PlaybackState.Playing || engine.state.value == PlaybackState.Preparing)
        }
        harness.awaitUntil("Playing again") { engine.state.value == PlaybackState.Playing }
        harness.onEngine {
            assertTrue("at ${engine.positionMs}", engine.positionMs >= START_MS)
            engine.stop()
            assertNull(engine.isSeekable)
        }
    }

    /** Nothing is asked of the server, and what plays goes on. */
    @Test
    fun aMovieWhoseServerGivesNoPartSaysSoAndPlaysOn() {
        prepareAndPlay(harness.wholeMovie)
        harness.awaitUntil("known") { engine.isSeekable != null }
        harness.onEngine {
            assertEquals(false, engine.isSeekable)
            engine.seekTo(START_MS)
            assertTrue("at ${engine.positionMs}", engine.positionMs < START_MS)
            assertEquals(PlaybackState.Playing, engine.state.value)
        }
    }

    /** A live, or a replay, is not asked for in parts, and says nothing of them. */
    @Test
    fun whatIsNotToBeMovedInNeverIsSeekable() {
        prepareAndPlay(harness.playable)
        harness.onEngine {
            assertNull(engine.isSeekable)
            engine.seekTo(START_MS)
            assertTrue("at ${engine.positionMs}", engine.positionMs < START_MS)
        }
    }

    @Test
    fun theDurationIsNullOnceStopped() {
        prepareAndPlay(harness.otherPlayable)
        harness.awaitUntil("a length") { engine.durationMs != null }
        harness.onEngine {
            engine.stop()
            assertNull(engine.durationMs)
        }
    }

    @Test
    fun selectTrackRefusesATrackNotOfferedAndAcceptsAnOfferedOne() {
        prepareAndPlay(harness.playable)
        val foreign = PlaybackTrack(id = "not-offered", kind = TrackKind.AUDIO, language = "de", label = null)
        assertRefused<IllegalArgumentException>("track not offered") { engine.selectTrack(foreign) }
        harness.onEngine {
            val english = engine.tracks.value.first { it.kind == TrackKind.AUDIO && it.language == "en" }
            engine.selectTrack(english)
        }
    }

    /** The next item with the same tracks, as a stream opened again, plays it at once; the languages wanted come back once it is forgotten. */
    @Test
    fun theTrackSelectedPlaysAndHoldsUntilItIsForgotten() {
        harness.onEngine { engine.setPreferredLanguages(audio = listOf("fr"), subtitles = emptyList()) }
        prepareAndPlay(harness.subtitled)
        harness.onEngine {
            assertEquals("fr", heard())
            assertEquals("no subtitles", null, engine.playing.value[TrackKind.SUBTITLE])
            engine.selectTrack(engine.tracks.value.first { it.kind == TrackKind.AUDIO && it.language == "en" })
        }
        harness.awaitUntil("English") { heard() == "en" }
        harness.onEngine { engine.setPreferredLanguages(audio = listOf("fr"), subtitles = emptyList()) }
        prepareAndPlay(harness.subtitled)
        harness.onEngine {
            assertEquals("opened again", "en", heard())
            engine.stop()
            assertEquals("none of a stream left", emptyList<PlaybackTrack>() to emptyMap<TrackKind, PlaybackTrack>(), engine.tracks.value to engine.playing.value)
            engine.forgetChoices()
        }
        prepareAndPlay(harness.subtitled)
        harness.onEngine { assertEquals("forgotten", "fr", heard()) }
    }

    /** Whatever the language wanted, for the stream opened again too, until some are selected. */
    @Test
    fun theSubtitlesAreTurnedOffAndOnAgain() {
        harness.onEngine { engine.setPreferredLanguages(audio = listOf("fr"), subtitles = listOf("fr")) }
        prepareAndPlay(harness.subtitled)
        harness.onEngine {
            assertEquals("fr", engine.playing.value[TrackKind.SUBTITLE]?.language)
            engine.turnSubtitlesOff()
        }
        harness.awaitUntil("no subtitles") { TrackKind.SUBTITLE !in engine.playing.value }
        prepareAndPlay(harness.subtitled)
        harness.onEngine {
            assertEquals("opened again", null, engine.playing.value[TrackKind.SUBTITLE])
            assertEquals("the sound is another matter", "fr", heard())
            engine.selectTrack(engine.tracks.value.single { it.kind == TrackKind.SUBTITLE })
        }
        harness.awaitUntil("subtitles") { TrackKind.SUBTITLE in engine.playing.value }
        harness.onEngine { engine.turnSubtitlesOff() }
        harness.awaitUntil("none again") { TrackKind.SUBTITLE !in engine.playing.value }
        harness.onEngine { engine.forgetChoices() }
        harness.awaitUntil("those of the language wanted") { TrackKind.SUBTITLE in engine.playing.value }
    }

    private fun heard(): String? = engine.playing.value[TrackKind.AUDIO]?.language

    @Test
    fun unreachableItemFailsWithANetworkError() {
        harness.onEngine {
            engine.prepare(harness.unreachable)
            engine.play()
        }
        harness.awaitUntil("Failed") { engine.state.value is PlaybackState.Failed }
        harness.onEngine { assertEquals(PlaybackError.NETWORK, (engine.state.value as PlaybackState.Failed).error) }
    }

    /** The caller waits before it asks again, and for another address where that one was good for one play. */
    @Test
    fun aStreamLostWhileItPlaysFailsWithANetworkErrorWithoutBeingAskedAgain() {
        prepareAndPlay(harness.lostMidway)
        harness.awaitUntil("Failed") { engine.state.value is PlaybackState.Failed || harness.timesRequested(harness.lostMidway) > 1 }
        harness.onEngine { assertEquals(PlaybackState.Failed(PlaybackError.NETWORK), engine.state.value) }
        assertEquals("requests", 1, harness.timesRequested(harness.lostMidway))
    }

    @Test
    fun releasedEngineIsIdleAndRefusesEveryCall() {
        prepareAndPlay(harness.playable)
        harness.onEngine { engine.release() }
        released = true
        harness.onEngine { assertEquals(PlaybackState.Idle, engine.state.value) }
        val track = PlaybackTrack(id = "any", kind = TrackKind.AUDIO, language = "fr", label = null)
        val surface = harness.surface()
        val calls: List<Pair<String, () -> Unit>> = listOf(
            "prepare" to { engine.prepare(harness.playable) },
            "play" to { engine.play() },
            "pause" to { engine.pause() },
            "stop" to { engine.stop() },
            "seekTo" to { engine.seekTo(0) },
            "selectTrack" to { engine.selectTrack(track) },
            "turnSubtitlesOff" to { engine.turnSubtitlesOff() },
            "forgetChoices" to { engine.forgetChoices() },
            "setPreferredLanguages" to { engine.setPreferredLanguages(listOf("fr"), emptyList()) },
            "setSurface" to { engine.setSurface(surface) },
            "release" to { engine.release() },
        )
        calls.forEach { (name, call) -> assertRefused<IllegalStateException>("$name after release", call) }
    }

    protected fun prepareAndPlay(item: PlaybackItem) {
        harness.onEngine {
            engine.prepare(item)
            engine.play()
        }
        awaitPlayingWithTracks()
    }

    private fun awaitPlayingWithTracks() {
        try {
            harness.awaitUntil("Playing with tracks and a picture") {
                engine.state.value == PlaybackState.Playing &&
                    engine.tracks.value.count { it.kind == TrackKind.AUDIO } == 2 &&
                    engine.videoSize.value != null
            }
        } catch (e: AssertionError) {
            // What the engine said when it was given up, which the message of the wait cannot know.
            val seen = harness.onEngine { "${engine.state.value}, picture of ${engine.videoSize.value}, tracks ${engine.tracks.value}" }
            throw AssertionError("${e.message}; the engine: $seen", e)
        }
    }

    private inline fun <reified E : Throwable> assertRefused(what: String, crossinline call: () -> Unit) {
        val thrown = harness.onEngine { runCatching { call() }.exceptionOrNull() }
        when (thrown) {
            null -> fail("$what was accepted")
            else -> assertTrue("$what threw $thrown, not ${E::class.simpleName}", thrown is E)
        }
    }

    private companion object {
        /** AacSilence of :test-streams is mono. */
        const val TEST_AUDIO_CHANNELS = 1

        /** H264TestVideo of :test-streams: 64×64. */
        const val TEST_PICTURE_SIZE = 64

        /** Where the second segment of the HLS test streams begins. */
        const val START_MS = 2_000L
    }
}

/**
 * The part of [PlaybackEngineContract] that depends on the engine and the platform: where the engine is
 * called (the main thread on Android) and how the suite waits for what the stream brings.
 */
interface PlaybackEngineHarness<S : Any> : AutoCloseable {
    /** A new engine, of the kind under test. */
    fun newEngine(): PlaybackEngine<S>

    /** A local test stream with French and English audio and a 64×64 picture. */
    val playable: PlaybackItem

    /** Another such stream, at another address. */
    val otherPlayable: PlaybackItem

    /** The same as [playable] with French subtitles. */
    val subtitled: PlaybackItem

    /** As [playable], its connection lost halfway through the stream. */
    val lostMidway: PlaybackItem

    /** A movie as [playable], its server giving the parts it is asked for. */
    val movie: PlaybackItem

    /** The same, its server giving it from its beginning only. */
    val wholeMovie: PlaybackItem

    /** An address the local server answers with 404. */
    val unreachable: PlaybackItem

    /** A surface the engine may draw on. */
    fun surface(): S

    /** Runs [action] where the engine must be called, and returns its result. */
    fun <T> onEngine(action: () -> T): T

    /** Waits until [condition], read where the engine is called, holds; fails after the harness's timeout. */
    fun awaitUntil(what: String, condition: () -> Boolean)

    /** The item whose stream was requested last, null if none was. */
    fun lastRequested(): PlaybackItem?

    /** How many times the address of [item] was requested. */
    fun timesRequested(item: PlaybackItem): Int

    /** The paths the server was asked for so far, oldest first; null where nothing is asked of a server (the fake engine, a stubbed libVLC). */
    fun requestedPaths(): List<String>? = null

    /** Whether the engine under test starts the test stream at the position it was given; false for an engine that cannot, on that stream. */
    val isStartHonored: Boolean get() = true
}
