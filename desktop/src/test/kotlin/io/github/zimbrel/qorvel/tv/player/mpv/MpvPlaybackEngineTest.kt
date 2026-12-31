package io.github.zimbrel.qorvel.tv.player.mpv

import io.github.zimbrel.qorvel.desktop.DesktopEngines
import io.github.zimbrel.qorvel.desktop.NoEngine
import io.github.zimbrel.qorvel.tv.player.Delivered
import io.github.zimbrel.qorvel.tv.player.LocalStreams
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.SoundFormat
import io.github.zimbrel.qorvel.tv.player.TrackKind
import io.github.zimbrel.qorvel.tv.player.TrackSound
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.ui.MissingPlayer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What the engine makes of what mpv says, in the order it says it: the network and mpv are both the test's. */
class MpvPlaybackEngineTest {
    private class Streams : LocalStreams {
        val calls: MutableList<String> = CopyOnWriteArrayList()
        var onFailure: (PlaybackState.Failed) -> Unit = {}
        lateinit var received: AtomicLong
        override var givesParts: Boolean? = null

        override fun serve(item: PlaybackItem, received: AtomicLong, onFailure: (PlaybackState.Failed) -> Unit): String {
            calls += "serve"
            this.received = received
            this.onFailure = onFailure
            return "http://127.0.0.1:1/local"
        }

        override fun leave() {
            calls += "leave"
        }

        override fun close() {
            calls += "close"
        }
    }

    private val main = LinkedBlockingQueue<Runnable>()
    private val thread = Executor { main.add(it) }
    private val streams = Streams()
    private lateinit var core: FakeMpvCore
    private val engine = MpvPlaybackEngine(streams, thread) { listener -> FakeMpvCore(listener).also { it.playsByItself = false; core = it } }
    private var isReleased = false

    @AfterTest
    fun stop() {
        if (!isReleased) engine.release()
    }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            if (System.nanoTime() > end) throw AssertionError("not reached: $what, ${engine.state.value}, ${core.calls}")
            main.poll(5, TimeUnit.MILLISECONDS)?.run()
        }
    }

    private fun awaitCall(call: String, times: Int = 1) = awaitUntil(call) { core.calls.count { it == call } >= times }

    private fun play(item: PlaybackItem = ITEM) {
        val opened = core.calls.count { it == "loadfile" }
        engine.prepare(item)
        engine.play()
        awaitCall("loadfile", opened + 1)
        core.findTracks()
        core.tell(MpvEvent.Loaded, MpvEvent.PictureChanged, MpvEvent.Playing)
        awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun nothingIsAskedBeforePlayAndPauseThenSaysPaused() {
        engine.prepare(ITEM)
        engine.pause()
        assertEquals(PlaybackState.Paused, engine.state.value)
        assertTrue(streams.calls.isEmpty() && core.calls.isEmpty())
    }

    @Test
    fun theStreamBeforeIsClosedBeforeTheNextIsAskedFor() {
        play()
        engine.prepare(ITEM)
        engine.play()
        assertEquals(listOf("serve", "leave", "serve"), streams.calls)
        awaitCall("loadfile", 2)
        val calls = core.calls.filter { it == "loadfile" || it == "stop" }
        assertEquals(listOf("loadfile", "stop", "loadfile"), calls)
    }

    /** One player for all the streams: what it is told once holds. */
    @Test
    fun theSoundIsCutOverTheSameStreamAndOverTheNext() {
        play()
        engine.setMuted(true)
        awaitCall("mute=yes")
        assertEquals(listOf("serve"), streams.calls, "not opened again")
        assertEquals(PlaybackState.Playing, engine.state.value)
        play()
        assertEquals("yes", core.properties["mute"])
        engine.setMuted(false)
        awaitCall("mute=no")
        assertEquals(2, core.calls.count { it == "loadfile" })
    }

    /** mpv tells of the stream it left for as long as it had something to tell. */
    @Test
    fun whatMpvStillSaysOfTheStreamLeftIsNotHeard() {
        play()
        engine.prepare(ITEM)
        core.tell(MpvEvent.Playing, MpvEvent.Changed("time-pos", "33.0"), MpvEvent.Ended(EndReason.FAILED, FakeMpvCore.LOADING_FAILED))
        engine.play()
        awaitCall("loadfile", 2)
        repeat(20) { main.poll(5, TimeUnit.MILLISECONDS)?.run() }
        assertEquals(PlaybackState.Preparing, engine.state.value)
        assertEquals(0, engine.positionMs)
        core.tell(MpvEvent.Loaded, MpvEvent.Playing)
        awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun aStreamThatStarvesIsPreparingUntilItPlaysAgain() {
        play()
        core.change("paused-for-cache", "yes")
        awaitUntil("Preparing") { engine.state.value == PlaybackState.Preparing }
        core.change("paused-for-cache", "no")
        awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun aStreamPausedIsPausedInMpvAndGoesOn() {
        play()
        engine.pause()
        assertEquals(PlaybackState.Paused, engine.state.value)
        awaitCall("pause=yes")
        engine.play()
        awaitCall("pause=no", 2)
        assertEquals(PlaybackState.Playing, engine.state.value)
    }

    @Test
    fun aFormatMpvDoesNotReadAnOutputItLacksAndAListOfAddressesAreToldApart() {
        val told = listOf(
            MpvEvent.Ended(EndReason.FAILED, -17) to PlaybackError.FORMAT,
            MpvEvent.Ended(EndReason.FAILED, -14) to PlaybackError.DECODER,
            MpvEvent.Ended(EndReason.FAILED, -15) to PlaybackError.DECODER,
            MpvEvent.Ended(EndReason.REPLACED_BY_ITS_LIST) to PlaybackError.FORMAT,
            MpvEvent.Ended(EndReason.FINISHED) to PlaybackError.FORMAT,
        )
        told.forEachIndexed { index, (end, error) ->
            engine.prepare(ITEM)
            engine.play()
            awaitCall("loadfile", index + 1)
            core.tell(end)
            awaitUntil("$end") { engine.state.value == PlaybackState.Failed(error) }
        }
    }

    @Test
    fun aStreamPlayedToItsEndIsIdle() {
        play()
        core.tell(MpvEvent.Ended(EndReason.FINISHED))
        awaitUntil("Idle") { engine.state.value == PlaybackState.Idle }
    }

    /** Without a sound card, mpv plays the picture and says at its end that the sound was never heard, its tracks gone already. */
    @Test
    fun aPicturePlayedToItsEndIsIdleOnAPcThatHasNoSound() {
        play()
        core.properties["track-list/count"] = "0"
        core.tell(MpvEvent.PictureChanged, MpvEvent.Ended(EndReason.FAILED, -14))
        awaitUntil("Idle") { engine.state.value == PlaybackState.Idle }
    }

    /** mpv had chosen one, and left it for want of an output: asked for again, it would wait for that sound at the end of the picture, for ever. */
    @Test
    fun aSoundThatCannotBeHeardIsNotAskedForAgain() {
        engine.prepare(ITEM)
        engine.play()
        awaitCall("loadfile")
        core.findTracks()
        core.properties.keys.removeAll { it.endsWith("/selected") }
        core.tell(MpvEvent.Loaded, MpvEvent.PictureChanged, MpvEvent.Playing)
        awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
        awaitCall("sid=no", 2)
        assertEquals(listOf("aid=auto"), core.calls.filter { it.startsWith("aid=") })
    }

    @Test
    fun theStatusOfTheServerIsTold() {
        engine.prepare(ITEM)
        engine.play()
        streams.onFailure(PlaybackState.Failed(PlaybackError.LIMIT_REACHED, 403))
        awaitUntil("Failed") { engine.state.value == PlaybackState.Failed(PlaybackError.LIMIT_REACHED, 403) }
        assertEquals("leave", streams.calls.last())
    }

    /** Its server gave no more, and mpv goes on asking: it never says that it ended. */
    @Test
    fun aListThatPlaysNoMoreIsLostOnceItStaysWhereItIs() {
        play()
        streams.received.set(1)
        core.change("time-pos", "4.0")
        streams.onFailure(PlaybackState.Failed(PlaybackError.NETWORK))
        val start = System.nanoTime()
        awaitUntil("Failed") { engine.state.value == PlaybackState.Failed(PlaybackError.NETWORK) }
        assertTrue(System.nanoTime() - start > 3_000_000_000)
    }

    @Test
    fun aMoveIsWhereItWasAskedUntilMpvIsThere() {
        streams.givesParts = true
        play(PlaybackItem(ADDRESS, isRecording = true, isMovable = true))
        core.change("duration", "600.0")
        core.change("seekable", "yes")
        awaitUntil("seekable") { engine.isSeekable == true }
        engine.seekTo(300_250)
        awaitCall("seek 300.250 absolute")
        core.change("time-pos", "12.0")
        repeat(10) { main.poll(5, TimeUnit.MILLISECONDS)?.run() }
        assertEquals(300_250, engine.positionMs)
        core.tell(MpvEvent.Playing, MpvEvent.Changed("time-pos", "301.5"))
        awaitUntil("there") { engine.positionMs == 301_500L }
        assertEquals(PlaybackState.Playing, engine.state.value)
        streams.givesParts = false
        assertEquals(false, engine.isSeekable)
    }

    @Test
    fun aStartIsGivenWithTheStreamAndForgottenByTheNext() {
        play(PlaybackItem(ADDRESS, startMs = 61_005))
        assertEquals(61_005, engine.positionMs)
        assertEquals("61.005", core.properties["start"])
        play()
        assertEquals("none", core.properties["start"])
    }

    @Test
    fun theTracksPictureAndSoundAreThoseOfTheStream() {
        core.isSubtitled = { true }
        engine.setPreferredLanguages(audio = listOf("en-GB"), subtitles = listOf("fr"))
        play()
        assertEquals(listOf("fr", "en"), engine.tracks.value.filter { it.kind == TrackKind.AUDIO }.map { it.language })
        assertEquals("en", engine.playing.value[TrackKind.AUDIO]?.language)
        assertEquals("fr", engine.playing.value[TrackKind.SUBTITLE]?.language)
        assertNull(engine.subtitles.value, "mpv draws them")
        assertEquals(VideoSize(64, 64), engine.videoSize.value)
        assertEquals(StreamInfo(hasPicture = true, audioChannels = 1), engine.streamInfo.value)
        awaitCall("aid=2")
        awaitCall("sid=1")
    }

    /** mpv knows the profile of a track once it is decoded, and says so as it plays: the track chosen is still that one. */
    @Test
    fun whatASoundIsIsToldAsItIsLearnt() {
        engine.prepare(ITEM)
        engine.play()
        awaitCall("loadfile")
        core.findTracks()
        core.properties["track-list/2/codec"] = "eac3"
        core.properties["track-list/2/demux-channel-count"] = "6"
        core.tell(MpvEvent.Loaded, MpvEvent.PictureChanged, MpvEvent.Playing)
        awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
        val english = engine.tracks.value.single { it.language == "en" }
        assertEquals(listOf(TrackSound(1, null), TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS)), engine.tracks.value.map { it.sound })
        engine.selectTrack(english)
        awaitCall("aid=2")
        core.properties["track-list/2/codec-profile"] = "Dolby Digital Plus + Dolby Atmos"
        core.tell(MpvEvent.Playing)
        awaitUntil("Atmos") { engine.playing.value[TrackKind.AUDIO]?.sound == TrackSound(6, SoundFormat.DOLBY_DIGITAL_PLUS_ATMOS) }
        assertEquals("en", engine.playing.value[TrackKind.AUDIO]?.language)
        // mpv is asked on a thread of the engine, in order: all that came before this has been.
        engine.setMuted(true)
        awaitCall("mute=yes")
        assertEquals(1, core.calls.count { it == "aid=2" })
    }

    @Test
    fun theProfileTellsTheKindsOfOneFormatApart() {
        val told = listOf("dts" to null, "dts" to "DTS", "dts" to "DTS-HD HRA", "dts" to "DTS-HD MA", "dts" to "DTS-HD MA + DTS:X", "truehd" to null, "truehd" to "Dolby TrueHD + Dolby Atmos", "cook" to null, null to null)
        val formats = listOf(
            SoundFormat.DTS, SoundFormat.DTS, SoundFormat.DTS_HD, SoundFormat.DTS_HD, SoundFormat.DTS_X, SoundFormat.DOLBY_TRUEHD, SoundFormat.DOLBY_TRUEHD_ATMOS, null, null,
        )
        assertEquals(formats, told.map { (codec, profile) -> soundFormat(codec, profile) })
    }

    @Test
    fun aRadioAndItsCoverHaveNoPicture() {
        engine.prepare(ITEM)
        engine.play()
        awaitCall("loadfile")
        core.findTracks()
        core.properties["track-list/0/albumart"] = "yes"
        core.tell(MpvEvent.Loaded, MpvEvent.Playing)
        awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
        assertEquals(false, engine.streamInfo.value?.hasPicture)
    }

    @Test
    fun thePicturesAreCountedFromTheStreamOnAndStayOnceItIsOver() {
        core.pictures = 100
        play()
        streams.received.set(5)
        core.pictures = 130
        assertEquals(Delivered(5, 30), engine.delivered())
        engine.stop()
        core.pictures = 140
        assertEquals(Delivered(5, 30), engine.delivered())
        engine.prepare(ITEM)
        assertEquals(Delivered.NOTHING, engine.delivered())
    }

    @Test
    fun anAddressMpvWouldReadByItselfIsRefused() {
        for (address in listOf("file:///etc/passwd", "rtsp://host/live", "smb://host/share")) {
            engine.prepare(PlaybackItem(address))
            assertEquals(PlaybackState.Failed(PlaybackError.FORMAT), engine.state.value)
            assertFailsWith<IllegalStateException> { engine.play() }
        }
    }

    @Test
    fun mpvIsReleasedOnceItsStreamIsClosedAndNothingIsToldAfterwards() {
        play()
        assertFalse(engine.awaitEnd(Duration.ZERO))
        engine.release()
        isReleased = true
        assertTrue(engine.awaitEnd(10.seconds))
        assertEquals(listOf("leave", "close"), streams.calls.takeLast(2))
        assertEquals(listOf("stop", "release"), core.calls.takeLast(2))
        core.tell(MpvEvent.Playing)
        repeat(10) { main.poll(5, TimeUnit.MILLISECONDS)?.run() }
        assertEquals(PlaybackState.Idle, engine.state.value)
    }

    @Test
    fun aPcWithoutTheLibraryIsToldRatherThanFailing() {
        val told = mutableListOf<String>()
        fun why(failure: Exception) = Streams().let { given ->
            assertIs<NoEngine>(DesktopEngines(told::add, thread) { _, _ -> throw failure }.make(given)).why.also { assertEquals(listOf("close"), given.calls) }
        }
        assertEquals(MissingPlayer.Absent("libmpv2"), why(MpvMissingException(null)))
        assertEquals(listOf("no engine: libmpv is not installed"), told)
        // No package is what lacks.
        assertEquals(MissingPlayer.TooOld, why(MpvMissingException("1.101")))
        assertEquals(MissingPlayer.Unusable, why(MpvFailedException("no player")))
    }

    @Test
    fun theStreamsAreClosedWhateverKeepsTheEngineFromBeingMade() {
        for (failure in listOf(IllegalStateException("another failure"), NoClassDefFoundError("a library"))) {
            val given = Streams()
            assertEquals(failure, assertFails { DesktopEngines(main = thread) { _, _ -> throw failure }.make(given) })
            assertEquals(listOf("close"), given.calls)
        }
    }

    private companion object {
        const val ADDRESS = "http://panel.example/user/secret/1.ts"
        val ITEM = PlaybackItem(ADDRESS)
    }
}
