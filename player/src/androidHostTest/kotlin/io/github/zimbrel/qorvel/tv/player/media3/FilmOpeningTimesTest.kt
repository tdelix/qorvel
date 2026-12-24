package io.github.zimbrel.qorvel.tv.player.media3

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.FilmKind
import io.github.zimbrel.qorvel.tv.player.FilmOpening
import io.github.zimbrel.qorvel.tv.player.FilmOpenings
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.KeptOpenings
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** The opening of a film whose index is at its end, its panel sending it on, as the engine tells of it. Fictive values only. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class FilmOpeningTimesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val okHttp = OkHttpClient()
    private val realPace = RealPacePlayers()
    private val scope = CoroutineScope(Job())
    private val films = FilmOpenings()
    private val asked = CopyOnWriteArrayList<String>()
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += request.url.encodedPath
                val answer = if (request.url.encodedPath == PANEL) MockResponse.Builder().code(302).addHeader("Location", TestStreams.movie.path)
                else TestStreams.inParts(request.url.encodedPath, request.headers["Range"]).newBuilder()
                return answer.headersDelay(ANSWER_MS, TimeUnit.MILLISECONDS).build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val engine = lazy {
        val openings = KeptOpenings(temporary.newFolder(), scope, Dispatchers.IO, leastFree = 0)
        Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", openings = openings, filmOpenings = films, playerFactory = { realPace.create(it) })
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

    private fun play(keptAs: KeptName?, startMs: Long = 0) {
        val engine = engine.value
        engine.prepare(PlaybackItem("http://127.0.0.1:${server.port}$PANEL", isRecording = true, isMovable = true, startMs = startMs, keptAs = keptAs))
        engine.play()
        await {
            check(engine.state.value !is PlaybackState.Failed) { "${engine.state.value}" }
            engine.state.value == PlaybackState.Playing && engine.delivered().frames > 0
        }
    }

    /** The picture is counted just before it is told of, on the thread of the player. */
    private fun told(): FilmOpening {
        await { films.last.value != null }
        return checkNotNull(films.last.value)
    }

    @Test
    fun aFilmChosenIsTimedStepByStepAndAsksForNothingMore() {
        engine.value
        films.chosen()
        val from = System.nanoTime()
        // Further on, the index is read first.
        play(KeptName("source", "movie 1"), startMs = 6_000)
        val told = told()
        val waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)
        assertEquals(FilmKind.MKV, told.kind)
        // The beginning, the index and the place, and maybe what follows the beginning, asked for as the player moves.
        assertEquals("$asked", setOf(TestStreams.movie.path), asked.drop(1).toSet())
        assertTrue("$asked, $told", asked.first() == PANEL && told.requests in 4..5)
        assertTrue("the panel, then the file: $told", told.beginningMs >= 2 * ANSWER_MS)
        val index = told.indexMs ?: 0
        val back = told.returnMs ?: 0
        assertTrue("$told", index >= ANSWER_MS)
        assertTrue("$told", back >= ANSWER_MS)
        val whole = told.beforeNetworkMs + told.beginningMs + index + back + told.pictureMs
        assertTrue("$told in $waited ms", whole <= waited + 1)
    }

    @Test
    fun aFilmFromItsBeginningIsTimedWithoutAnIndex() {
        engine.value
        films.chosen()
        play(KeptName("source", "movie 1"))
        val told = told()
        assertEquals(FilmKind.MKV, told.kind)
        assertEquals("$asked", listOf(PANEL, TestStreams.movie.path), asked)
        assertEquals(2, told.requests)
        assertNull("$told", told.indexMs)
        assertNull("$told", told.returnMs)
    }

    /** Neither a channel, of which nothing is kept, nor a film opened again. */
    @Test
    fun whatWasNotJustChosenIsNotTimed() {
        films.chosen()
        play(keptAs = null)
        assertNull(films.last.value)
        play(KeptName("source", "movie 1"))
        // The choice was not that of the channel.
        val first = told()
        play(KeptName("source", "movie 1"))
        assertSame("that of the choice is still the one told", first, films.last.value)
    }

    private companion object {
        const val PANEL = "/panel"
        const val ANSWER_MS = 100L
        const val TIMEOUT_MS = 20_000L
    }
}
