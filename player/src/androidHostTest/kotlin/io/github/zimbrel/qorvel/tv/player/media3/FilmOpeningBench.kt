package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.KeptOpenings
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.BufferedSink
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Bench only, never merged: how long a film of two hours takes to open and to resume, before and after, on the same machine. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class FilmOpeningBench {
    @get:Rule
    val temporary = TemporaryFolder()

    private val films = mutableMapOf<String, ByteBuffer>()
    private val asked = CopyOnWriteArrayList<String>()
    private val totals = linkedMapOf<String, MutableList<Long>>()
    private val scope = CoroutineScope(Job())
    private var from = 0L
    private var delayMs = 0L

    private fun now() = (System.nanoTime() - from) / 1_000_000

    private val storage = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val film = films.getValue(request.url.pathSegments.last())
                val range = request.headers["Range"]
                asked += "${now()} $range"
                val start = range?.substringAfter("bytes=")?.substringBefore('-')?.toInt() ?: 0
                val part = object : MockResponseBody {
                    override val contentLength = (film.limit() - start).toLong()

                    override fun writeTo(sink: BufferedSink) {
                        val left = film.duplicate().apply { position(start) }
                        while (left.hasRemaining()) {
                            sink.write(ByteArray(minOf(16_384, left.remaining())).also { left.get(it) })
                            sink.flush()
                        }
                    }
                }
                return MockResponse.Builder().code(206).addHeader("Content-Type", "video/mp4").addHeader("Content-Range", "bytes $start-${film.limit() - 1}/${film.limit()}")
                    .addHeader("ETag", "\"film\"").body(part).headersDelay(delayMs, TimeUnit.MILLISECONDS)
                    // 20 Mb/s.
                    .throttleBody(125_000, 50, TimeUnit.MILLISECONDS).build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }
    private val panel = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += "${now()} panel"
                return MockResponse.Builder().code(302).addHeader("Location", storage.url("/" + request.url.pathSegments.last()).toString())
                    .headersDelay(delayMs, TimeUnit.MILLISECONDS).build()
            }
        }
        start(InetAddress.getLoopbackAddress(), 0)
    }

    @Test
    fun aFilmOfTwoHours() {
        for ((name, isIndexFirst) in listOf("index-at-the-end" to false, "index-at-the-start" to true)) {
            val file = File(temporary.root, name)
            FabricatedFilm.write(file, isIndexFirst)
            films[name] = RandomAccessFile(file, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }
        }
        // The first pass is that of a machine not warm yet: told, and left out of the medians.
        for (pass in 0..3) for (delay in listOf(20L, 100L, 300L)) for (name in films.keys) {
            delayMs = delay
            val folder = File(temporary.root, "openings").also { it.deleteRecursively() }
            val openings = KeptOpenings(folder, scope, Dispatchers.IO, leastFree = 0)
            open(pass, name, "before", "from-the-start", 0, null)
            open(pass, name, "before", "resumed", HALF_MS, null)
            open(pass, name, "after", "from-the-start", 0, openings)
            if (pass == 0) println("BENCH kept $name ${folder.walk().filter { it.isFile }.sumOf { it.length() }} bytes")
            open(pass, name, "after", "resumed", HALF_MS, openings)
            open(pass, name, "after", "from-the-start-again", 0, openings)
        }
        totals.forEach { (what, all) -> println("BENCH median $what ${all.sorted()[all.size / 2]} ms of $all") }
        panel.close()
        storage.close()
    }

    private fun open(pass: Int, film: String, version: String, what: String, startMs: Long, openings: KeptOpenings?) {
        CutOffDataSource.cuts = version == "after"
        val sockets = WatchedSockets()
        val okHttp = OkHttpClient.Builder().socketFactory(sockets).build()
        val pace = RealPacePlayers()
        val control = DefaultLoadControl.Builder().setBufferDurationsMs(50_000, 50_000, 500, 2_000).build()
        val engine = Media3PlaybackEngine(ApplicationProvider.getApplicationContext(), okHttp, "QorveL-test/0", openings = openings, playerFactory = { pace.create(it, control) })
        val name = KeptName("bench", film)
        fun move(to: Long): Long {
            from = System.nanoTime()
            asked.clear()
            engine.seekTo(to)
            RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value.let { it == PlaybackState.Playing && engine.positionMs >= to || it is PlaybackState.Failed } }
            return now()
        }
        asked.clear()
        from = System.nanoTime()
        engine.prepare(PlaybackItem(panel.url("/$film").toString(), isRecording = true, isMovable = true, startMs = startMs, keptAs = name))
        engine.play()
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { engine.state.value.let { it == PlaybackState.Playing || it is PlaybackState.Failed } }
        val total = now()
        val until = System.nanoTime() + 500_000_000
        RobolectricUtil.runMainLooperUntil(TIMEOUT_MS) { System.nanoTime() > until && (openings == null || openings.fileOf(name).exists()) }
        val opening = asked.joinToString(" ; ")
        val moved = move(MOVED_MS)
        println("BENCH $version $film $what delay=$delayMs pass=$pass image=$total ms move=$moved ms ${engine.state.value} connections=${sockets.most()} | $opening | ${asked.joinToString(" ; ")}")
        if (pass > 0) {
            totals.getOrPut("$film $what delay=$delayMs $version image") { mutableListOf() } += total
            totals.getOrPut("$film $what delay=$delayMs $version move") { mutableListOf() } += moved
        }
        engine.release()
        pace.close()
        okHttp.dispatcher.executorService.shutdown()
        Thread.sleep(200)
    }

    private companion object {
        const val TIMEOUT_MS = 60_000L
        const val HALF_MS = 3_600_000L
        const val MOVED_MS = 5_400_000L
    }
}
