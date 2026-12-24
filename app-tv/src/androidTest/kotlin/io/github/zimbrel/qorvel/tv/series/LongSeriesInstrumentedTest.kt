package io.github.zimbrel.qorvel.tv.series

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The longest series that is read, with no more memory left than a small device has beside its screens. Fictive episodes, served by the test. */
@RunWith(AndroidJUnit4::class)
class LongSeriesInstrumentedTest {
    private val okHttp = OkHttpClient()
    private val net = NetClient(okHttp, NetConfig(appVersion = "test"), Dispatchers.IO)

    @After
    fun tearDown() {
        net.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
    }

    @Test
    fun aSeriesAsLongAsTheyComeIsReadInTheMemoryOfASmallDevice() {
        val answer = answerOf(LONGEST)
        assertTrue("${answer.size} bytes", answer.size in 2_800_000..3 * 1024 * 1024)
        val held = leaveOnly(ROOM)
        val time = measureTime { assertEquals(LONGEST, read(answer)) }
        assertTrue("$time, with ${held.size} MB of ${Runtime.getRuntime().maxMemory() / MEGABYTE} held", time < LONGEST_TIME && held.all { it.size == MEGABYTE })
    }

    @Test
    fun aLongerOneIsRefusedInTheSameMemory() {
        val answer = answerOf(3 * LONGEST)
        val held = leaveOnly(ROOM)
        assertThrows(XtreamException.SeriesTooLarge::class.java) { read(answer) }
        assertTrue(held.all { it.size == MEGABYTE })
    }

    /** Takes all the memory that the app may have but [megabytes], by blocks of one. */
    private fun leaveOnly(megabytes: Int): List<ByteArray> {
        val runtime = Runtime.getRuntime()
        fun left() = (runtime.maxMemory() - runtime.totalMemory() + runtime.freeMemory()) / MEGABYTE
        runtime.gc()
        return buildList { while (left() > megabytes) add(ByteArray(MEGABYTE)) }
    }

    private fun answerOf(episodes: Int): ByteArray = (1..episodes).joinToString(",", """{"info":{"name":"Fictive"},"episodes":{"1":[""", "]}}") {
        """{"id":"${1_000_000 + it}","episode_num":$it,"title":"Fictive Series - S01E$it - The title of an episode of some length","container_extension":"mkv","season":1,"info":{"duration_secs":1500,"movie_image":"http://i.invalid/$it.jpg"}}"""
    }.encodeToByteArray()

    private fun read(answer: ByteArray): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
        thread { runCatching { serveOnce(server, answer) } }
        runBlocking {
            XtreamReader("http://127.0.0.1:${server.localPort}/", net, Clock.System).episodes(StreamRef.ProviderId("1"), SourceSecrets.Xtream("fictive-user", "fictive-password")).size
        }
    }

    /** One that is refused is left before its end. */
    private fun serveOnce(server: ServerSocket, answer: ByteArray) = server.accept().use { socket ->
        val request = socket.getInputStream().bufferedReader()
        while (!request.readLine().isNullOrEmpty()) Unit
        socket.getOutputStream().apply {
            write("HTTP/1.1 200 OK\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(answer)
            flush()
        }
    }

    private companion object {
        const val MEGABYTE = 1024 * 1024
        const val LONGEST = 14_000

        /** Half of what the reader waits for: a box is slower than what runs this. */
        val LONGEST_TIME = 5.seconds

        /** What is left of 96 megabytes, the least of a television, with a third of it in use. */
        const val ROOM = 64
    }
}
