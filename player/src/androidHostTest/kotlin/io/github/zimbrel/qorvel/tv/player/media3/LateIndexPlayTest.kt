package io.github.zimbrel.qorvel.tv.player.media3

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.MkvIndex
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.KeptOpenings
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.TrackKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * What a Matroska film asks its server for, and when: its picture waits for no index, the first move that needs it reads it, and whatever is
 * wrong with it, the film goes on from where it was. Fictive values only.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class LateIndexPlayTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val sockets = WatchedSockets()
    private val okHttp = OkHttpClient.Builder().socketFactory(sockets).build()
    private val realPace = RealPacePlayers()
    private val scope = CoroutineScope(Job())
    private val openings by lazy { KeptOpenings(temporary.newFolder(), scope, Dispatchers.IO, leastFree = 0) }

    /** Where each request starts, null for one that asks for no part. */
    private val asked = CopyOnWriteArrayList<Int?>()

    @Volatile
    private var film = TestStreams.film(MkvIndex.AT_THE_END)

    @Volatile
    private var givesParts = true

    /** What becomes of the answers that start there, taken one after the other. */
    private val spoiled = CopyOnWriteArrayList<Pair<Int, (MockResponse.Builder) -> MockResponse.Builder>>()

    /** Too slow for the whole film to be loaded, as in [MovieSeekTest]. */
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val from = request.headers["Range"]?.removePrefix("bytes=")?.substringBefore('-')?.toInt()
                asked += from
                val answer = MockResponse.Builder().addHeader("Content-Type", "video/x-matroska").throttleBody(BYTES_PER_PERIOD, PERIOD_MS, TimeUnit.MILLISECONDS)
                if (from == null || !givesParts) return answer.body(Buffer().write(film)).build()
                if (from >= film.size) return MockResponse(code = 416)
                answer.code(206).addHeader("Content-Range", "bytes $from-${film.lastIndex}/${film.size}").body(Buffer().write(film, from, film.size - from))
                val spoil = spoiled.firstOrNull { it.first == from } ?: return answer.build()
                spoiled -= spoil
                return spoil.second(answer).build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val engine = lazy {
        Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", openings = openings, playerFactory = { realPace.create(it) })
    }

    @After
    fun tearDown() {
        engine.value.release()
        realPace.close()
        scope.cancel()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    private fun await(done: () -> Boolean) = RobolectricUtil.runLooperUntil(Looper.getMainLooper(), { done() }, TIMEOUT_MS, Clock.DEFAULT, TIMEOUT_MS)

    private fun playsPast(ms: Long): Boolean {
        val engine = engine.value
        check(engine.state.value !is PlaybackState.Failed) { "${engine.state.value}, asked for $asked" }
        return engine.state.value == PlaybackState.Playing && engine.positionMs > ms
    }

    private fun play(startMs: Long = 0, keptAs: KeptName? = null) {
        asked.clear()
        engine.value.prepare(PlaybackItem("http://127.0.0.1:${server.port}/film.mkv", isRecording = true, isMovable = true, startMs = startMs, keptAs = keptAs))
        engine.value.play()
        await { playsPast(startMs) }
    }

    /** What is asked for to go there, once it plays there. */
    private fun move(toMs: Long): List<Int?> {
        asked.clear()
        engine.value.seekTo(toMs)
        assertEquals(toMs, engine.value.positionMs)
        await { playsPast(toMs) }
        return asked.toList()
    }

    /** In what is loaded by then, which costs nothing. */
    private fun moveInWhatIsLoaded() {
        waitFor(SETTLING_MS)
        assertEquals("loaded already", emptyList<Int?>(), move(20_000))
    }

    private fun waitFor(ms: Long) {
        val until = System.nanoTime() + ms * 1_000_000
        await { System.nanoTime() >= until }
    }

    private fun leave() {
        engine.value.stop()
        await { sockets.openNow() == 0 }
        // What is kept is written aside.
        waitFor(SETTLING_MS)
    }

    private fun ByteArray.placesOf(id: ByteArray) = (0..size - id.size).filter { at -> id.indices.all { this[at + it] == id[it] } }

    /** Its index is as long, and holds nothing but room. */
    private fun ByteArray.withEmptyIndex() = copyOf().also {
        val from = index + CUES_HEAD
        it.fill(0, from, it.size)
        it[from] = 0xEC.toByte()
        ByteBuffer.wrap(it).putLong(from + 1, (1L shl 56) or (it.size - from - 9).toLong())
    }

    /** The last one, the first being what tells of it at the beginning. */
    private val index get() = film.placesOf(CUES).last()
    private val clusters by lazy { film.placesOf(CLUSTER) }

    /** Whether [place] is where the pictures of [second] start: their cluster, or what it holds. */
    private fun assertAt(second: Int, place: Int?) = assertTrue("$place for ${clusters[second]}", place == clusters[second] || place == clusters[second] + CLUSTER_HEAD)

    private fun assertOneAtATime() = assertEquals("one connection at a time", 1, sockets.most())

    @Test
    fun thePictureComesOfOneRequestAndTheFilmCanBeMovedInAtOnce() {
        play()
        assertEquals(listOf<Int?>(0), asked)
        assertEquals(TestStreams.LONG_SECONDS * 1_000L, engine.value.durationMs)
        assertEquals(true, engine.value.isSeekable)
        waitFor(SETTLING_MS)
        assertEquals("nothing is read aside", listOf<Int?>(0), asked)
        assertOneAtATime()
    }

    @Test
    fun theFirstMoveFurtherReadsTheIndexOnceAndGoesThere() {
        play()
        val first = move(FAR_MS)
        assertEquals("$first", 2, first.size)
        assertEquals(index, first[0])
        assertAt(200, first[1])
        assertEquals(TestStreams.LONG_SECONDS * 1_000L, engine.value.durationMs)
        assertEquals(true, engine.value.isSeekable)
        for (second in listOf(290, 100)) {
            val next = move(second * 1_000L)
            assertEquals("$next", 1, next.size)
            assertAt(second, next.single())
        }
        assertOneAtATime()
    }

    /** It was loaded from there: where its pictures are is known already. */
    @Test
    fun aMoveBackBeforeTheIndexIsReadGoesThereAtOnce() {
        play()
        moveInWhatIsLoaded()
        val back = move(5_000)
        assertEquals("$back", 1, back.size)
        assertAt(5, back.single())
        val start = move(0)
        assertEquals("$start", 1, start.size)
        assertAt(0, start.single())
        val far = move(FAR_MS)
        assertEquals("$far", 2, far.size)
        assertEquals(index, far[0])
        assertAt(200, far[1])
        assertOneAtATime()
    }

    /** The viewer goes further on while the index comes. */
    @Test
    fun aMoveDuringTheFirstOneGoesWhereItWasLastAsked() {
        play()
        asked.clear()
        engine.value.seekTo(FAR_MS)
        await { asked.isNotEmpty() }
        engine.value.seekTo(250_000)
        await { playsPast(250_000) }
        assertTrue("$asked", asked.size <= 4)
        assertAt(250, asked.last())
        assertOneAtATime()
    }

    @Test
    fun aFilmResumedWithNothingKeptReadsItsIndexFirst() {
        play(FAR_MS)
        assertEquals("$asked", listOf(0, index), asked.filter { it == 0 || it == index })
        assertAt(200, asked.last())
        assertEquals(1, move(100_000).size)
        assertOneAtATime()
    }

    /** As when what was read before the picture held the index. */
    @Test
    fun aFilmResumedWhereItWasLeftAsksForThatPlaceOnly() {
        val name = KeptName("source", "movie 1")
        play(keptAs = name)
        await { openings.fileOf(name).exists() }
        moveInWhatIsLoaded()
        leave()
        play(20_000, name)
        assertEquals("$asked", 1, asked.size)
        assertAt(20, asked.single())
        // Further than what was seen of it, the index is still to be read, then is kept too.
        val far = move(FAR_MS)
        assertEquals("$far", 2, far.size)
        assertEquals(index, far[0])
        leave()
        play(250_000, name)
        assertEquals("$asked", 1, asked.size)
        assertAt(250, asked.single())
        assertEquals("known for good", 1, move(50_000).size)
        assertOneAtATime()
    }

    @Test
    fun aFilmThatChangedIsNotResumedWhereItWasBefore() {
        val name = KeptName("source", "movie 1")
        play(keptAs = name)
        await { openings.fileOf(name).exists() }
        moveInWhatIsLoaded()
        leave()
        // Longer, or nothing would tell.
        film = TestStreams.film(MkvIndex.AT_THE_START) + ByteArray(100)
        play(20_000, name)
        assertEquals("$asked", 3, asked.size)
        assertEquals(0, asked[1])
        assertEquals(film.placesOf(CLUSTER)[20], asked[2])
        assertOneAtATime()
    }

    /** Or whose index would be past what there is of the file. */
    @Test
    fun aFilmWithoutIndexPlaysAndSaysItCannotBeMovedIn() {
        for (bytes in listOf(TestStreams.film(MkvIndex.NONE), film.copyOf(index))) {
            film = bytes
            play()
            assertEquals(listOf<Int?>(0), asked)
            assertEquals(false, engine.value.isSeekable)
            engine.value.seekTo(FAR_MS)
            assertTrue(engine.value.positionMs < FAR_MS)
            assertEquals(listOf<Int?>(0), asked)
        }
    }

    @Test
    fun aFilmWhoseIndexIsAtItsBeginningIsMovedInAtNoCost() {
        film = TestStreams.film(MkvIndex.AT_THE_START)
        play()
        assertEquals(listOf<Int?>(0), asked)
        assertEquals(true, engine.value.isSeekable)
        val far = move(FAR_MS)
        assertEquals("$far", 1, far.size)
        assertAt(200, far.single())
        assertOneAtATime()
    }

    /** Neither at a standstill, nor back at its beginning: it plays on from where the viewer was. */
    @Test
    fun aFilmWhoseIndexIsNoGoodGoesOnFromWhereItWas() {
        val whole = film
        val index = index
        val damages = listOf<Pair<String, ByteArray>>(
            "something else in its place" to whole.copyOf().also { it.fill(0x55, index, it.size) },
            "damaged inside" to whole.copyOf().also { it.fill(0x55, index + 40, index + 4_000) },
            "cut short" to whole.copyOf(index + 1_000),
            "empty" to whole.withEmptyIndex(),
            "cut between two entries" to whole.copyOf(index + CUES_HEAD + 100 * CUE_SIZE),
        )
        damages.forEach { (what, bytes) ->
            film = bytes
            play()
            assertEquals(what, listOf<Int?>(0), asked)
            moveInWhatIsLoaded()
            engine.value.seekTo(FAR_MS)
            await { playsPast(19_999) && engine.value.isSeekable == false }
            waitFor(SETTLING_MS)
            assertTrue(what, playsPast(19_999))
            assertTrue("$what: at ${engine.value.positionMs}", engine.value.positionMs < 40_000)
            assertEquals(what, false, engine.value.isSeekable)
            assertTrue("$what: $asked", asked.size <= 4)
            engine.value.stop()
        }
        assertOneAtATime()
    }

    /** Read first, to resume further on, it leads nowhere: the film plays from its beginning, and is not said to be moved in. */
    @Test
    fun aFilmResumedWhoseIndexIsEmptyPlaysFromItsBeginning() {
        film = film.withEmptyIndex()
        engine.value.prepare(PlaybackItem("http://127.0.0.1:${server.port}/film.mkv", isRecording = true, isMovable = true, startMs = FAR_MS))
        engine.value.play()
        await { playsPast(0) && engine.value.positionMs < FAR_MS }
        assertEquals(false, engine.value.isSeekable)
        assertOneAtATime()
    }

    @Test
    fun aServerThatGivesNoPartsShowsThePictureAndIsAskedNothingMore() {
        givesParts = false
        play()
        assertEquals(listOf<Int?>(0), asked)
        assertEquals(false, engine.value.isSeekable)
        engine.value.seekTo(FAR_MS)
        waitFor(SETTLING_MS)
        assertTrue(playsPast(0))
        assertTrue(engine.value.positionMs < FAR_MS)
        assertEquals(listOf<Int?>(0), asked)
    }

    @Test
    fun aCutWhileTheIndexIsReadIsAskedForAgainFromThere() {
        play()
        spoiled += index to { it.onResponseBody(SocketEffect.CloseSocket()) }
        val far = move(FAR_MS)
        assertEquals("$far", 3, far.size)
        assertEquals(index, far[0])
        assertTrue("$far", checkNotNull(far[1]) >= index)
        assertAt(200, far[2])
        assertOneAtATime()
    }

    /** As any part of a film: the viewer is told, and nothing is asked for again. */
    @Test
    fun anIndexThatIsRefusedIsAskedForOnce() {
        play()
        spoiled += index to { MockResponse.Builder().code(403) }
        asked.clear()
        engine.value.seekTo(FAR_MS)
        await { engine.value.state.value is PlaybackState.Failed }
        waitFor(SETTLING_MS)
        assertEquals(PlaybackState.Failed(PlaybackError.LIMIT_REACHED, 403), engine.value.state.value)
        assertEquals(listOf<Int?>(index), asked)
    }

    @Test
    fun theTracksAreTheSameWithOrWithoutTheIndexAndTheOneChosenStays() {
        play(FAR_MS)
        val engine = engine.value
        val tracks = engine.tracks.value
        play()
        assertEquals(tracks, engine.tracks.value)
        val other = tracks.first { it.kind == TrackKind.AUDIO && it != engine.playing.value[TrackKind.AUDIO] }
        engine.selectTrack(other)
        await { engine.playing.value[TrackKind.AUDIO] == other }
        move(FAR_MS)
        assertEquals(tracks, engine.tracks.value)
        assertEquals(other, engine.playing.value[TrackKind.AUDIO])
        play(FAR_MS)
        assertEquals("opened again further on", other, engine.playing.value[TrackKind.AUDIO])
        assertFalse(engine.tracks.value.isEmpty())
    }

    /** Whatever it takes to have its sound from there, asked for one after the other. */
    @Test
    fun anotherSoundIsHeardFromWhereTheFilmIs() {
        play(FAR_MS)
        waitFor(SETTLING_MS)
        val engine = engine.value
        repeat(2) {
            val before = engine.positionMs
            val other = engine.tracks.value.first { it.kind == TrackKind.AUDIO && it != engine.playing.value[TrackKind.AUDIO] }
            engine.selectTrack(other)
            await { engine.playing.value[TrackKind.AUDIO] == other }
            val after = engine.positionMs
            assertTrue("$before then $after", after in before..before + 2_000)
            await { playsPast(after + 500) }
        }
        assertOneAtATime()
    }

    private companion object {
        val CUES = byteArrayOf(0x1C, 0x53, 0xBB.toByte(), 0x6B)
        val CLUSTER = byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75)

        /** What tells it and how long it is. */
        const val CLUSTER_HEAD = 12
        const val CUES_HEAD = 12
        const val CUE_SIZE = 69
        const val FAR_MS = 200_000L
        const val SETTLING_MS = 1_000L
        const val TIMEOUT_MS = 20_000L
        const val BYTES_PER_PERIOD = 50_000L
        const val PERIOD_MS = 50L
    }
}
