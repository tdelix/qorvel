package io.github.zimbrel.qorvel.tv.player.media3

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.KeptOpenings
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.StreamGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** What a film opened again asks its provider for, and that it plays whatever became of it or of what was kept. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class KeptOpeningPlayTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val sockets = WatchedSockets()

    /** The requests begun, those given up before they reached the server among them. */
    private val begun = AtomicInteger()
    private val okHttp = OkHttpClient.Builder().socketFactory(sockets).addInterceptor {
        begun.incrementAndGet()
        it.proceed(it.request())
    }.build()
    private val realPace = RealPacePlayers()
    private val ranges = CopyOnWriteArrayList<String?>()
    private val scope = CoroutineScope(Job())
    private val folder by lazy { File(temporary.root, "openings") }
    private val name = KeptName("source", "movie 1")
    private val openings by lazy { KeptOpenings(folder, scope, Dispatchers.IO, leastFree = 0) }

    @Volatile
    private var film = whole()

    /** What the server says of the file beside its length. */
    @Volatile
    private var told: Map<String, String> = mapOf("ETag" to "\"a\"", "Last-Modified" to "Mon, 01 Jan 2024 00:00:00 GMT")

    @Volatile
    private var tellsTheLength = true

    @Volatile
    private var givesParts = true

    /** Too slow for the whole film to be loaded, as in [MovieSeekTest]. */
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath != FILM) return TestStreams.dispatcher().dispatch(request)
                val range = request.headers["Range"]
                ranges += range
                return answer(range).throttleBody(BYTES_PER_PERIOD, PERIOD_MS, TimeUnit.MILLISECONDS).build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val gate = StreamGate()
    private val engine = lazy {
        Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", gate, openings = openings, playerFactory = { realPace.create(it) })
    }

    private fun whole(): ByteArray = TestStreams.inParts(TestStreams.longTs.path, null).body!!.let { body -> Buffer().also(body::writeTo).readByteArray() }

    private fun answer(range: String?): MockResponse.Builder {
        val answer = MockResponse.Builder().addHeader("Content-Type", "video/mp2t")
        told.forEach { (header, value) -> answer.addHeader(header, value) }
        val from = range?.takeIf { givesParts }?.removePrefix("bytes=")?.substringBefore('-')?.toInt() ?: return answer.body(Buffer().write(film))
        if (from >= film.size) return MockResponse.Builder().code(416)
        return answer.code(206).addHeader("Content-Range", "bytes $from-${film.lastIndex}/${if (tellsTheLength) film.size else "*"}")
            .body(Buffer().write(film, from, film.size - from))
    }

    @Before
    fun keepTheFirstPlay() {
        firstPlay = play(isToBeKept = true)
        ranges.clear()
    }

    private lateinit var firstPlay: List<String?>

    @After
    fun tearDown() {
        engine.value.release()
        realPace.close()
        scope.cancel()
        server.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    /** The shorter call takes how far ahead a task may be, not how long to wait, which is ten seconds: less than what is kept lasts and what follows. */
    private fun await(done: () -> Boolean) = RobolectricUtil.runLooperUntil(Looper.getMainLooper(), { done() }, TIMEOUT_MS, Clock.DEFAULT, TIMEOUT_MS)

    /** The parts asked for until the film plays, after which it is left, once it is kept when it [isToBeKept]. */
    private fun play(startMs: Long = 0, path: String = FILM, keptAs: KeptName? = name, isToBeKept: Boolean = false): List<String?> {
        ranges.clear()
        val engine = engine.value
        engine.prepare(PlaybackItem("http://127.0.0.1:${server.port}$path", isRecording = true, isMovable = true, startMs = startMs, keptAs = keptAs))
        engine.play()
        await {
            check(engine.state.value !is PlaybackState.Failed) { "${engine.state.value}" }
            engine.state.value == PlaybackState.Playing && engine.positionMs > startMs
        }
        val asked = ranges.toList()
        if (isToBeKept) await { openings.fileOf(keptAs!!).exists() }
        engine.stop()
        await { sockets.openNow() == 0 }
        assertEquals("one connection at a time", 1, sockets.most())
        return asked
    }

    private fun item(startMs: Long = 0) = PlaybackItem("http://127.0.0.1:${server.port}$FILM", isRecording = true, isMovable = true, startMs = startMs, keptAs = name)

    private fun waitFor(ms: Long) {
        val until = System.nanoTime() + ms * 1_000_000
        await { System.nanoTime() >= until }
    }

    private fun without(startMs: Long) = play(startMs, keptAs = null)

    @Test
    fun aFilmResumedAsksForNeitherItsBeginningNorItsIndex() {
        val before = without(FAR_MS)
        assertEquals(WHOLE, before.first())
        begun.set(0)
        val after = play(FAR_MS)
        assertEquals("$after: nothing given up", after.size, begun.get())
        assertTrue("$after", after.none { checkNotNull(it).removePrefix("bytes=").removeSuffix("-").toInt() < film.size / 10 })
        assertFalse("$after", WHOLE in after)
        assertTrue("$before, then $after", after.size <= before.size - 3)
    }

    @Test
    fun aFilmPlayedAgainFromItsBeginningAsksForItOnce() {
        assertTrue("$firstPlay", firstPlay.size >= 3)
        ranges.clear()
        val engine = engine.value
        engine.prepare(item())
        engine.play()
        // Its first seconds are held: what follows is asked for, and nothing of what tells it.
        await { engine.state.value == PlaybackState.Playing && engine.positionMs > 0 && ranges.isNotEmpty() }
        waitFor(SETTLING_MS)
        assertEquals("$ranges", 1, ranges.size)
        assertTrue("$ranges", checkNotNull(ranges.single()).removePrefix("bytes=").removeSuffix("-").toInt() < film.size / 10)
    }

    /** Its first pictures may be those kept, which is seen as what follows them is asked for. */
    @Test
    fun aFilmThatChangedPlayedFromItsBeginningPlaysOn() {
        told = mapOf("ETag" to "\"b\"")
        val engine = engine.value
        engine.prepare(item())
        engine.play()
        await {
            check(engine.state.value !is PlaybackState.Failed) { "${engine.state.value}" }
            WHOLE in ranges && !openings.fileOf(name).exists() && engine.state.value == PlaybackState.Playing && engine.positionMs > PAST_WHAT_IS_KEPT_MS
        }
        assertEquals("$ranges", 1, ranges.indexOf(WHOLE))
        assertEquals(1, sockets.most())
    }

    /** One request tells it, then the film is asked for as if nothing had been kept, once and for all. */
    @Test
    fun aFilmThatChangedPlaysAndIsNotKeptAgain() {
        val changes = listOf(
            "longer" to { film = whole() + ByteArray(1_880) { if (it % 188 == 0) 0x47 else -1 } },
            "shorter" to { film = whole().copyOf(188 * 5_000) },
            "another tag" to { told = mapOf("ETag" to "\"b\"") },
            "another date" to { told = mapOf("Last-Modified" to "Tue, 02 Jan 2024 00:00:00 GMT") },
        )
        changes.forEach { (what, change) ->
            film = whole()
            told = mapOf("ETag" to "\"a\"", "Last-Modified" to "Mon, 01 Jan 2024 00:00:00 GMT")
            val name = KeptName("source", what)
            play(keptAs = name, isToBeKept = true)
            change()
            val startMs = if (what == "shorter") NEAR_MS else FAR_MS
            val normal = without(startMs)
            val asked = play(startMs, keptAs = name)
            assertFalse("$what: $asked", asked.first() == WHOLE)
            assertEquals("$what: $asked", WHOLE, asked[1])
            assertTrue("$what: $asked for $normal", asked.size <= normal.size + 1)
            assertFalse(what, openings.fileOf(name).exists())
        }
    }

    /** As servers do that each have a tag of their own for the same file. */
    @Test
    fun aFilmWhoseTagChangesEachTimeCostsOneRequestMoreOnce() {
        told = mapOf("ETag" to "\"b\"")
        val normal = without(FAR_MS)
        val first = play(FAR_MS)
        assertFalse("$first", first.first() == WHOLE)
        listOf("c", "d").forEach { tag ->
            told = mapOf("ETag" to "\"$tag\"")
            assertEquals("as if nothing was ever kept", normal, play(FAR_MS))
        }
        assertFalse(openings.fileOf(name).exists())
    }

    /** Left where it was, past the end of what the file is now. The server refuses nothing: what can wait is not held back for it. */
    @Test
    fun aPartTheFileHasNoMoreIsNoFailure() {
        val end = film.size
        film = whole().copyOf(188 * 5_000)
        val engine = engine.value
        ranges.clear()
        engine.prepare(PlaybackItem("http://127.0.0.1:${server.port}$FILM", isRecording = true, isMovable = true, startMs = FAR_MS, keptAs = name))
        engine.play()
        await { WHOLE in ranges }
        assertTrue("$ranges of $end", ranges.indexOf(WHOLE) == 1)
        await { engine.state.value != PlaybackState.Preparing }
        assertFalse("${engine.state.value}", engine.state.value is PlaybackState.Failed)
        assertFalse("held back", runBlocking { gate.pacer.resting("127.0.0.1", server.port) })
    }

    @Test
    fun aFilmWhoseLengthIsNoMoreToldPlaysAndIsForgotten() {
        tellsTheLength = false
        val asked = play(FAR_MS)
        assertEquals("$asked", WHOLE, asked[1])
        assertFalse(openings.fileOf(name).exists())
        assertEquals("as if nothing was ever kept", WHOLE, play(FAR_MS).first())
    }

    /** It then plays from its beginning, all there is to have of it. */
    @Test
    fun aServerThatGivesNoMorePartsPlaysTheFilmFromItsBeginning() {
        givesParts = false
        val engine = engine.value
        val asked = listOf(null, name).map { keptAs ->
            ranges.clear()
            engine.prepare(PlaybackItem("http://127.0.0.1:${server.port}$FILM", isRecording = true, isMovable = true, startMs = FAR_MS, keptAs = keptAs))
            engine.play()
            await { engine.state.value == PlaybackState.Playing && engine.positionMs > 0 }
            assertTrue("at ${engine.positionMs}", engine.positionMs < FAR_MS)
            ranges.toList().also { engine.stop() }
        }
        assertTrue("without, then with what was kept: $asked", asked[1].size <= asked[0].size + 1)
        assertEquals(1, sockets.most())
    }

    @Test
    fun whatIsKeptBeingDamagedTheFilmPlaysAsAnyOther() {
        val normal = without(FAR_MS)
        val file = openings.fileOf(name)
        listOf<(ByteArray) -> ByteArray>({ it.copyOf(it.size / 2) }, { it.also { bytes -> bytes[bytes.size / 2] = (bytes[bytes.size / 2] + 1).toByte() } }, { ByteArray(0) }).forEach {
            file.writeBytes(it(file.readBytes()))
            val asked = play(FAR_MS, isToBeKept = true)
            assertEquals(WHOLE, asked.first())
            assertTrue("$asked for $normal", asked.size <= normal.size)
        }
    }

    @Test
    fun aFullStorageStopsNoFilm() {
        folder.deleteRecursively()
        folder.writeText("nothing can be written here")
        repeat(2) {
            ranges.clear()
            engine.value.prepare(PlaybackItem("http://127.0.0.1:${server.port}$FILM", isRecording = true, isMovable = true, keptAs = name))
            engine.value.play()
            await { engine.value.state.value == PlaybackState.Playing && engine.value.positionMs > 0 }
            assertEquals(WHOLE, ranges.first())
            engine.value.stop()
        }
    }

    @Test
    fun nothingIsKeptOfAPlaylist() {
        play(path = TestStreams.hlsMuxed.path, keptAs = KeptName("source", "playlist"))
        assertFalse(openings.fileOf(KeptName("source", "playlist")).exists())
    }

    private companion object {
        const val FILM = "/film.ts"
        const val WHOLE = "bytes=0-"
        const val TIMEOUT_MS = 20_000L
        const val FAR_MS = 200_000L
        const val NEAR_MS = 30_000L
        const val SETTLING_MS = 1_000L

        /** More than the first tenth of a megabyte lasts, which is what is kept of the beginning. */
        const val PAST_WHAT_IS_KEPT_MS = 9_000L
        const val BYTES_PER_PERIOD = 50_000L
        const val PERIOD_MS = 50L
    }
}
