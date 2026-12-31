package io.github.zimbrel.qorvel.tv.movies

import android.content.Context
import android.graphics.Bitmap
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.zimbrel.qorvel.core.db.MoviePage
import io.github.zimbrel.qorvel.core.db.MoviesHeld
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.sources.MovieEntry
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.teststreams.WatchedConnections
import io.github.zimbrel.qorvel.tv.MainActivity
import io.github.zimbrel.qorvel.tv.live.liveLoadControl
import io.github.zimbrel.qorvel.tv.logo.CoilLogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logo
import io.github.zimbrel.qorvel.tv.logo.LogoLoader
import io.github.zimbrel.qorvel.tv.logo.Logos
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.media3.LightRenderersFactory
import io.github.zimbrel.qorvel.tv.player.media3.Media3PlaybackEngine
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import io.github.zimbrel.qorvel.tv.work.PlaybackPriority
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What hundreds of posters seen on the wall leave in the memory and on the disk, at the lightest level, then what a movie opened after them takes.
 * Fictive movies, drawn and served by the test.
 */
@RunWith(AndroidJUnit4::class)
class PostersMemoryInstrumentedTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val folder = File(context.cacheDir, "posters-memory-test")
    private val pictures = Pictures()
    private val server = MockWebServer()
    private val okHttp = OkHttpClient()
    private val net = NetClient(okHttp, NetConfig(appVersion = "test"), Dispatchers.IO)
    private val posters = Logos(context, net, Dispatchers.IO, folder, ::posterBudget, posterGate(PlaybackPriority()))

    /** The keys of the posters that were given to the wall, and how many could not be. */
    private val given: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val notGiven = AtomicInteger()

    /** The movie that is played, served in parts as the providers do, and the connections to it as its server counts them. */
    private val films = MockWebServer()
    private lateinit var connections: WatchedConnections
    private var engine: PlaybackEngine<Surface>? = null

    /** Those on the screen; null once they are left. */
    private var opened by mutableStateOf<Opened?>(null)

    private class Opened(val source: MoviesSource, val place: MoviesPlace)

    @Before
    fun setUp() {
        folder.deleteRecursively()
        server.dispatcher = pictures
        server.start(InetAddress.getByName(LOOPBACK), 0)
        films.dispatcher = object : Dispatcher() {
            // Twice as fast as it plays. Given at once, the whole of it is there within an instant, and WatchedConnections leaves out those that short.
            private val bytesPerPeriod = checkNotNull(TestStreams.inParts(TestStreams.movie.path, range = null).headers["Content-Length"]).toLong() * 2 * PERIOD_MS / (TestStreams.MOVIE_SECONDS * 1_000)

            override fun dispatch(request: RecordedRequest) =
                TestStreams.inParts(TestStreams.movie.path, request.headers["Range"]).newBuilder().throttleBody(bytesPerPeriod, PERIOD_MS, TimeUnit.MILLISECONDS).build()
        }
        films.start(InetAddress.getByName(LOOPBACK), 0)
        connections = WatchedConnections(films.port)
        instrumentation.setInTouchMode(false)
    }

    @After
    fun tearDown() {
        posters.close()
        net.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
        server.close()
        connections.close()
        films.close()
        folder.deleteRecursively()
    }

    /** Longer than the others may take: a server is asked for four pictures a second at most, that is more than two minutes for all of them. */
    @Test(timeout = 240_000)
    fun hundredsOfPostersSeenStayInTheBoundsOfTheLightestLevel() {
        val budget = posterBudget(RenderLevel.LIGHT)
        val loader = posters.at(RenderLevel.LIGHT) as CoilLogoLoader
        val recorded = Recorded(loader)
        val movies = List(MOVIES) { MovieEntry("$it", "Fictive film $it", CATEGORY.key, "mkv") }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    InterfaceLanguage("fr") {
                        QorvelTheme { opened?.let { MoviesHost(it.source, RenderLevel.LIGHT, it.place, onTop = {}, onPlaying = {}) } }
                    }
                }
            }
            var hasKeys = false
            await("the window with the keys") {
                scenario.onActivity { hasKeys = it.hasWindowFocus() }
                hasKeys
            }

            // What the first posters load for good, code and tables, is not what the next ones take.
            open(movies, "first", recorded)
            await("the first screen") { given.size >= SCREEN }
            leave()
            posters.clearMemory()
            val before = measure("before")
            given.clear()
            pictures.forget()

            val place = open(movies, "seen", recorded)
            await("the first screen of the wall") { given.size >= SCREEN }
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
            awaitOn(place, 0)
            for (row in 1..<ROWS_SEEN) {
                press(KeyEvent.KEYCODE_DPAD_DOWN)
                awaitOn(place, row * COLUMNS)
                // By whole screens, each of them seen with all its posters.
                if (row % 2 == 1) await("the posters down to row $row") { given.size >= (row + 1) * COLUMNS }
                // As they come: what stops the test leaves what it measured until then.
                if ((row + 1) % ROWS_BETWEEN_MEASURES == 0) {
                    measure("${given.size} posters seen")
                    say(loader)
                }
            }
            val seen = measure("all ${given.size} posters seen")
            val inMemory = checkNotNull(loader.images.memoryCache).size
            await("the disk in its bound, ${stored()} bytes in it") { stored() <= budget.diskBytes }
            val onDisk = stored()
            say(loader)
            val wall = checkNotNull(opened)
            leave()
            val left = measure("left")
            posters.clearMemory()
            val givenBack = measure("given back")

            // Where it was left, its posters being on the disk: apart from the player, what is measured above is that of the posters alone.
            instrumentation.runOnMainSync { opened = wall }
            play(place)
            val playing = measure("a movie plays")
            val state = onMain { engine?.state?.value }
            closeMovie(place)
            val closed = measure("the movie closed")
            scenario.onActivity { it.setContent {} }

            assertTrue("$POSTERS posters", POSTERS >= 500)
            assertEquals("posters that could not be had", 0, notGiven.get())
            assertEquals("each poster asked for once", POSTERS to POSTERS, pictures.asked.size to pictures.asked.toSet().size)
            assertEquals("all different", POSTERS, pictures.hashes.size)
            assertEquals("pictures asked for at once", 1, pictures.mostAtOnce.get())
            assertTrue("${pictures.bytes.get()} bytes served fill the disk more than once", pictures.bytes.get() > budget.diskBytes)
            assertTrue("$onDisk bytes on the disk", onDisk in budget.diskBytes / 2..budget.diskBytes)
            assertTrue("$inMemory bytes in memory", inMemory in 1..budget.memoryBytes)

            assertTrue("$seen", seen.pss < MOST_PSS)
            // Android 7 keeps the pictures among the objects, the later ones out of them.
            assertTrue("$before, then $seen", seen.java - before.java < budget.memoryBytes + SCREEN_ROOM && seen.native - before.native < budget.memoryBytes + NATIVE_ROOM)
            assertTrue("$before, then $left", left.java - before.java < budget.memoryBytes + LEFT_ROOM && left.native - before.native < budget.memoryBytes + NATIVE_ROOM)
            assertEquals("the movie plays as it is measured", PlaybackState.Playing, state)
            assertTrue("$playing", playing.pss < MOST_PSS)
            assertTrue("$closed", closed.pss < MOST_PSS)
            assertEquals("connections to the movie at once", 1, connections.most())
            assertTrue("$before, then $givenBack", givenBack.java - before.java < LEFT_ROOM && givenBack.native - before.native < NATIVE_ROOM)
        }
    }

    /** Opens the wall of [movies], whose posters are at addresses of their own under [name]. */
    private fun open(movies: List<MovieEntry>, name: String, loader: LogoLoader): MoviesPlace {
        val source = MoviesSource(
            catalogue = flowOf(CatalogueState(MoviesHeld.Whole(null), MoviesLoad.LOADED)),
            categories = { listOf(CATEGORY) },
            inCategory = { _, _ -> flowOf(MoviePage(movies, isWhole = true)) },
            begun = flowOf(emptyList()),
            resumeOf = { null },
            posters = MoviePosters({ loader }) { Logo.of("http://$LOOPBACK:${server.port}/$name/${it.key}.jpg") },
            detailsOf = { null },
            player = MoviePlayerSource(::newEngine, { _, startMs -> itemToPlay(startMs) }, { _, _, _ -> }, {}, { null }, emptyFlow()),
        )
        val place = MoviesPlace()
        instrumentation.runOnMainSync { opened = Opened(source, place) }
        return place
    }

    private fun leave() {
        instrumentation.runOnMainSync { opened = null }
        instrumentation.waitForIdleSync()
    }

    /** That of the app, which plays by itself what nobody chose an engine for. */
    @OptIn(UnstableApi::class)
    private fun newEngine(context: Context): PlaybackEngine<Surface> = Media3PlaybackEngine(
        context, okHttp, "QorveL-test/0",
        playerFactory = { ExoPlayer.Builder(it, LightRenderersFactory(it) { true }).setLoadControl(liveLoadControl { true }).build() },
    ).also { engine = it }

    /** The posters give their memory to the movie, as in the app. */
    private fun itemToPlay(startMs: Long): PlaybackItem {
        posters.clearMemory()
        return PlaybackItem(connections.url(TestStreams.movie.path), isRecording = true, startMs = startMs, isMovable = true)
    }

    /** From the wall to the card of the movie, then to its picture. */
    private fun play(place: MoviesPlace) {
        pressUntil("a movie opened", KeyEvent.KEYCODE_DPAD_CENTER, { place.level }) { place.last.playing != null }
        await("the picture of the movie") { onMain { engine?.let { it.state.value == PlaybackState.Playing && it.delivered().frames > 0 } == true } }
    }

    private fun closeMovie(place: MoviesPlace) {
        pressUntil("the movie closed", KeyEvent.KEYCODE_BACK, { place.level }) { place.last.playing == null }
        await("its connection closed") { connections.openNow() == 0 }
    }

    /** Presses [key] until [isSo], and again only once it led to another [step], or to nothing for long: a screen that comes may not have the remote yet. */
    private fun <T> pressUntil(what: String, key: Int, step: () -> T, isSo: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!onMain(isSo)) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("never $what")
            val from = onMain(step)
            press(key)
            val until = SystemClock.elapsedRealtime() + PRESSED_AGAIN_MS
            while (SystemClock.elapsedRealtime() < until && !onMain { isSo() || step() != from }) SystemClock.sleep(POLL_MS)
        }
    }

    private fun <T> onMain(read: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(read) }
        return checkNotNull(result).getOrThrow()
    }

    private fun press(key: Int) = instrumentation.sendKeyDownUpSync(key)

    private fun awaitOn(place: MoviesPlace, index: Int) = await("the remote on movie $index") { place.level == MoviesLevel.MOVIES && place.movie?.key == "$index" }

    private fun await(what: String, isSo: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS
        while (!isSo()) {
            if (SystemClock.elapsedRealtime() > deadline) throw AssertionError("never $what: ${given.size} posters given, ${notGiven.get()} not, ${pictures.asked.size} asked for")
            SystemClock.sleep(POLL_MS)
        }
    }

    /** What the cache keeps, its journal apart. */
    private fun stored(): Long = folder.walk().filter { it.isFile && !it.name.startsWith("journal") }.sumOf { it.length() }

    private fun say(loader: CoilLogoLoader) {
        Log.i(
            TAG, "posters, so far: ${pictures.bytes.get() / 1024} KB served in ${pictures.asked.size} pictures, ${pictures.mostAtOnce.get()} at once, ${notGiven.get()} not had, " +
                "${stored() / 1024} KB on the disk, ${(loader.images.memoryCache?.size ?: 0) / 1024} KB in memory",
        )
    }

    /** In bytes: the objects and what is allocated out of them, once what nothing holds is gone; and the memory of the whole process. */
    private data class Memory(val java: Long, val native: Long, val pss: Long)

    private fun measure(what: String): Memory {
        val runtime = Runtime.getRuntime()
        repeat(3) {
            runtime.gc()
            SystemClock.sleep(SETTLE_MS)
        }
        val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        val memory = Memory(runtime.totalMemory() - runtime.freeMemory(), Debug.getNativeHeapAllocatedSize(), info.totalPss * 1024L)
        Log.i(
            TAG, "posters, $what: Java ${memory.java / 1024} KB, native ${memory.native / 1024} KB, PSS ${info.totalPss} KB " +
                "(Java ${info.dalvikPss}, native ${info.nativePss}, other ${info.otherPss})",
        )
        return memory
    }

    /** Tells what [loader] gives, and gives it as it is. */
    private inner class Recorded(private val loader: LogoLoader) : LogoLoader by loader {
        override suspend fun load(logo: Logo, px: Int, beforeAsking: suspend () -> Unit): ImageBitmap? =
            loader.load(logo, px, beforeAsking).also { if (it == null) notGiven.incrementAndGet() else given.add(logo.key) }
    }

    /** Draws a poster of its own for each address, of the weight they have at the providers. None is kept: this server is in the memory that is measured. */
    private class Pictures : Dispatcher() {
        val asked = ConcurrentLinkedQueue<String>()
        val hashes: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        val bytes = AtomicLong()
        val mostAtOnce = AtomicInteger()
        private val atOnce = AtomicInteger()
        private val pixels = IntArray(WIDTH * HEIGHT)
        private val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)

        fun forget() {
            asked.clear()
            hashes.clear()
            bytes.set(0)
            mostAtOnce.set(0)
        }

        override fun dispatch(request: RecordedRequest): MockResponse {
            val now = atOnce.incrementAndGet()
            mostAtOnce.updateToMost(now)
            try {
                val path = request.url.encodedPath
                asked += path
                val picture = draw(path.hashCode())
                hashes += picture.contentHashCode()
                bytes.addAndGet(picture.size.toLong())
                // Longer than what is left between two requests: the next one would be there meanwhile.
                if (asked.size % SLOW_EVERY == 0) SystemClock.sleep(SLOW_MS)
                return MockResponse.Builder().setHeader("Content-Type", "image/jpeg").body(Buffer().write(picture)).build()
            } finally {
                atOnce.decrementAndGet()
            }
        }

        private fun AtomicInteger.updateToMost(value: Int) {
            while (true) {
                val most = get()
                if (value <= most || compareAndSet(most, value)) return
            }
        }

        /** Shades with a grain, which weigh as a picture does. */
        @Synchronized
        private fun draw(seed: Int): ByteArray {
            val random = Random(seed)
            val tint = random.nextInt(120)
            val grain = IntArray((WIDTH / GRAIN) * (HEIGHT / GRAIN)) { random.nextInt(-GRAIN_DEPTH, GRAIN_DEPTH + 1) }
            for (y in 0..<HEIGHT) for (x in 0..<WIDTH) {
                val light = grain[(y / GRAIN) * (WIDTH / GRAIN) + x / GRAIN]
                val red = 40 + tint + x * 60 / WIDTH + light
                val green = 60 + y * 120 / HEIGHT + light
                val blue = 180 - tint + light
                pixels[y * WIDTH + x] = (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
            }
            bitmap.setPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
            return ByteArrayOutputStream(128 * 1024).also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }

        private companion object {
            const val WIDTH = 500
            const val HEIGHT = 750

            /** The side of a grain, a divisor of both sides, and how far it goes from the shade. */
            const val GRAIN = 5
            const val GRAIN_DEPTH = 20
            const val SLOW_EVERY = 20
            const val SLOW_MS = 600L
        }
    }

    private companion object {
        const val TAG = "QorvelBench"
        const val LOOPBACK = "127.0.0.1"
        val CATEGORY = MovieCategory("1", "Fictive")

        /** Those of a large category, and the rows of it that are seen: an even number, two being in sight. */
        const val MOVIES = 10_000
        const val ROWS_SEEN = 84
        const val POSTERS = ROWS_SEEN * COLUMNS

        /** By whole screens as well. */
        const val ROWS_BETWEEN_MEASURES = 14
        const val SCREEN = 2 * COLUMNS

        const val MIB = 1024L * 1024
        const val MOST_PSS = 300 * MIB

        /** Beyond the pictures kept: the screen itself, what stays of it once left, and what is allocated out of the objects. Without a bound, the posters would take 26 MiB decoded, and 35 as they come. */
        const val SCREEN_ROOM = 6 * MIB
        const val LEFT_ROOM = 4 * MIB
        const val NATIVE_ROOM = 10 * MIB
        const val SETTLE_MS = 300L
        const val PERIOD_MS = 100L
        const val TIMEOUT_MS = 60_000L
        const val POLL_MS = 20L
        const val PRESSED_AGAIN_MS = 2_000L
    }
}
