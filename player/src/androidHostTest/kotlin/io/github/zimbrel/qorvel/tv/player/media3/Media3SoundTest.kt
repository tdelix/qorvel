package io.github.zimbrel.qorvel.tv.player.media3

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.test.utils.FakeRenderer
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import mockwebserver3.Dispatcher
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAudioManager
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The Media3 engine shares the sound with the other apps as Android wants it. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class Media3SoundTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val system: ShadowAudioManager = shadowOf(context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
    private val streams = LocalStreamServer()
    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val sound = SoundRenderer()
    private lateinit var player: ExoPlayer
    private var released = false

    private val engine = Media3PlaybackEngine(
        context = context,
        okHttp = okHttp,
        defaultUserAgent = "QorveL-test/0",
        playerFactory = {
            realPace.create(it, sound).also { created ->
                player = created
                // The streams last a few seconds only.
                created.repeatMode = Player.REPEAT_MODE_ONE
            }
        },
    )

    @After
    fun tearDown() {
        if (!released) engine.release()
        realPace.close()
        streams.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun playingAsksForTheSoundAsAFilmDoes() {
        engine.prepare(streams.playable)
        settle()
        assertNull("asked before playing", system.lastAudioFocusRequest)

        play()
        assertEquals(AudioManager.AUDIOFOCUS_GAIN, system.lastAudioFocusRequest.durationHint)
        val attributes = system.lastAudioFocusRequest.audioFocusRequest.audioAttributes
        assertEquals(AudioAttributes.USAGE_MEDIA, attributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_MOVIE, attributes.contentType)
    }

    @Test
    fun theSoundIsGivenBackOnceStopped() {
        play()
        assertNull(system.lastAbandonedAudioFocusRequest)
        engine.stop()
        awaitGivenBack()
    }

    @Test
    fun theSoundIsGivenBackOnceReleased() {
        play()
        assertNull(system.lastAbandonedAudioFocusRequest)
        engine.release()
        released = true
        awaitGivenBack()
    }

    @Test
    fun aLostSoundInterruptsAndNothingGoesOnByItself() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS)
        awaitState(PlaybackState.Interrupted)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertStays(PlaybackState.Interrupted)
    }

    @Test
    fun playAfterAnInterruptionAsksForTheSoundAgain() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS)
        awaitState(PlaybackState.Interrupted)
        val before = system.lastAudioFocusRequest
        engine.play()
        await("the sound asked for again") { system.lastAudioFocusRequest !== before }
        assertStays(PlaybackState.Playing)
    }

    /** As the live screen does with it: its own pause follows, and is then a pause as another. */
    @Test
    fun anInterruptedEngineThatIsPausedIsPaused() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS)
        awaitState(PlaybackState.Interrupted)
        engine.pause()
        assertStays(PlaybackState.Paused)
    }

    /** Otherwise an app that waits for the sound never gets it back from a channel that is over. */
    @Test
    fun theSoundIsGivenBackWhenTheStreamEnds() {
        player.repeatMode = Player.REPEAT_MODE_OFF
        play()
        awaitState(PlaybackState.Idle)
        awaitGivenBack()
    }

    @Test
    fun theSoundMayGoWhileTheChannelLoads() {
        val allowed = CountDownLatch(1)
        val answers = TestStreams.dispatcher()
        MockWebServer().use { slow ->
            slow.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = allowed.await(TIMEOUT_MS, TimeUnit.MILLISECONDS).let { answers.dispatch(request) }
            }
            slow.start(InetAddress.getByName("127.0.0.1"), 0)
            engine.prepare(PlaybackItem("http://127.0.0.1:${slow.port}${TestStreams.ts.first().path}"))
            engine.play()
            assertEquals(PlaybackState.Preparing, engine.state.value)
            await("the sound asked for") { system.lastAudioFocusRequest != null }

            focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            awaitState(PlaybackState.Held)
            focus(AudioManager.AUDIOFOCUS_GAIN)
            awaitState(PlaybackState.Preparing)
            focus(AudioManager.AUDIOFOCUS_LOSS)
            awaitState(PlaybackState.Interrupted)
            allowed.countDown()
            assertStays(PlaybackState.Interrupted)
        }
    }

    /** The assistant opens another app. */
    @Test
    fun aSoundBorrowedThenLostInterrupts() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        awaitState(PlaybackState.Held)
        focus(AudioManager.AUDIOFOCUS_LOSS)
        awaitState(PlaybackState.Interrupted)
    }

    @Test
    fun aSoundBorrowedHoldsThenGoesOn() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        awaitState(PlaybackState.Held)
        assertStays(PlaybackState.Held)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        awaitState(PlaybackState.Playing)
    }

    @Test
    fun aPauseAskedWhileTheSoundIsBorrowedHolds() {
        play()
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        awaitState(PlaybackState.Held)
        engine.pause()
        assertEquals(PlaybackState.Paused, engine.state.value)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        assertStays(PlaybackState.Paused)
    }

    @Test
    fun anAppHeardOverLowersTheVolumeAndPlaybackGoesOn() {
        play()
        assertEquals(1f, sound.volumes.lastOrNull() ?: 1f)
        focus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        await("a lower volume") { sound.volumes.lastOrNull()?.let { it < 1f } == true }
        assertStays(PlaybackState.Playing)
        focus(AudioManager.AUDIOFOCUS_GAIN)
        await("the volume back") { sound.volumes.last() == 1f }
        assertStays(PlaybackState.Playing)
    }

    @Test
    fun aRefusedSoundDoesNotPlay() {
        system.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val seen = mutableListOf<PlaybackState>()
        engine.prepare(streams.playable)
        engine.play()
        await("Interrupted") { engine.state.value.also(seen::add) == PlaybackState.Interrupted }
        assertStays(PlaybackState.Interrupted)
        assertFalse("said to play", PlaybackState.Playing in seen)

        system.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        engine.play()
        awaitState(PlaybackState.Playing)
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

    private fun play() {
        engine.prepare(streams.playable)
        engine.play()
        awaitState(PlaybackState.Playing)
    }

    /** The system tells the player that the sound changes hands, on the thread the player asked for it on. */
    private fun focus(change: Int) {
        val listener = checkNotNull(system.lastAudioFocusRequest) { "the sound was never asked for" }.listener
        Handler(player.playbackLooper).post { listener.onAudioFocusChange(change) }
    }

    private fun awaitGivenBack() =
        await("the sound given back") { system.lastAudioFocusRequest.audioFocusRequest === system.lastAbandonedAudioFocusRequest }

    private fun awaitState(state: PlaybackState) = await("$state") { engine.state.value == state }

    private fun await(what: String, condition: () -> Boolean) = try {
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { condition() }
    } catch (e: java.util.concurrent.TimeoutException) {
        throw AssertionError("not reached: $what, but ${engine.state.value}", e)
    }

    private fun assertStays(state: PlaybackState) {
        repeat(SETTLE_STEPS) {
            assertEquals(state, engine.state.value)
            settle(1)
        }
    }

    /** Lets both threads of the player handle what they have. */
    private fun settle(steps: Int = SETTLE_STEPS) = repeat(steps) {
        Thread.sleep(SETTLE_STEP_MS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** An audio output that keeps the volumes it is given. */
    private class SoundRenderer : FakeRenderer(C.TRACK_TYPE_AUDIO) {
        val volumes = CopyOnWriteArrayList<Float>()

        override fun handleMessage(messageType: Int, message: Any?) {
            if (messageType == Renderer.MSG_SET_VOLUME) volumes += message as Float else super.handleMessage(messageType, message)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_STEPS = 20
        const val SETTLE_STEP_MS = 10L
    }
}
