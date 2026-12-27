package io.github.zimbrel.qorvel.tv.player.mpv

import io.github.zimbrel.qorvel.tv.player.LocalStreamServer
import io.github.zimbrel.qorvel.tv.player.LocalStreams
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import io.github.zimbrel.qorvel.tv.player.PlaybackState
import io.github.zimbrel.qorvel.tv.player.relay.StreamRelay
import java.io.ByteArrayOutputStream
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okio.Buffer
import org.junit.Assume
import org.junit.BeforeClass

/**
 * mpv opens by itself what many a file names, with the libmpv of the system: none of it is asked but through the relay, whatever the server of a
 * channel answers. Skipped where there is no libmpv.
 */
class NativeMpvReferencesTest {
    /** Where the answers lead: nobody is to come. */
    private val elsewhere = LocalStreamServer()
    private val calls = AtomicInteger()
    private val listening = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    @Volatile private lateinit var answer: MockResponse
    private val provider = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answer
        }
        start(InetAddress.getByName("127.0.0.1"), 0)
    }
    private var harness = MpvHarness { _, listener -> nativeCore(listener) }

    init {
        thread(isDaemon = true) {
            while (!listening.isClosed) runCatching { listening.accept().use { calls.incrementAndGet() } }
        }
    }

    @AfterTest
    fun stop() {
        harness.close()
        provider.close()
        elsewhere.close()
        listening.close()
    }

    private class Answer(val path: String, val body: ByteArray, val type: String = "video/mp2t") {
        constructor(path: String, body: String, type: String = "video/mp2t") : this(path, body.toByteArray(), type)
    }

    private fun zipOf(name: String, content: String) = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { it.putNextEntry(ZipEntry(name)); it.write(content.toByteArray()) }
    }.toByteArray()

    /** All that leads mpv to [address]. */
    private fun leadingTo(address: String): Map<String, Answer> {
        val pls = "[playlist]\nFile1=$address\nNumberOfEntries=1\n"
        return mapOf(
            "PLS" to Answer("/1.ts", pls),
            "PLS by its type" to Answer("/1", "\n$pls", "audio/x-scpls"),
            "PLS on two bytes" to Answer("/1.ts", "﻿$pls".toByteArray(Charsets.UTF_16LE)),
            "PLS and a byte that is no text" to Answer("/1.ts", "$pls\u0001"),
            "EDL" to Answer("/1.ts", "# mpv EDL v0\n$address\n"),
            "EDL and a byte that is no text" to Answer("/1.ts", "# mpv EDL v0\n$address\n#\u0001\n"),
            "CUE" to Answer("/1.ts", "REM x\nFILE \"$address\" WAVE\n  TRACK 01 AUDIO\n    INDEX 01 00:00:00\n"),
            "M3U without its head" to Answer("/1.m3u", "$address\n"),
            "reference of ASF" to Answer("/1.asf", "[Reference]\nRef1=$address\n"),
            "shortcut" to Answer("/1.url", "[InternetShortcut]\nURL=$address\n"),
            "ffconcat" to Answer("/1.ts", "ffconcat version 1.0\nfile '$address'\n"),
            "archive" to Answer("/1.ts", zipOf("a.pls", pls)),
        )
    }

    private fun newEngine() = harness.onEngine { harness.newEngine().also { it.setSurface(harness.surface()) } }

    private val isAsked get() = elsewhere.requests.isNotEmpty() || calls.get() > 0

    /** What became of [answer] in the engine; what it names has the time to be asked for. */
    private fun PlaybackEngine<PictureOutput>.outcomeOf(answer: Answer): PlaybackState {
        this@NativeMpvReferencesTest.answer = MockResponse.Builder().headers(headersOf("Content-Type", answer.type)).body(Buffer().write(answer.body)).build()
        harness.onEngine { prepare(PlaybackItem("http://127.0.0.1:${provider.port}${answer.path}")); play() }
        harness.awaitUntil("an outcome") { state.value is PlaybackState.Failed || state.value == PlaybackState.Playing || isAsked }
        Thread.sleep(300)
        return harness.onEngine { state.value.also { stop() } }
    }

    private fun assertThatStreamsStillPlay(engine: PlaybackEngine<PictureOutput>) = listOf(harness.playable, harness.otherPlayable, harness.movie).forEach {
        harness.onEngine { engine.prepare(it); engine.play() }
        harness.awaitUntil("Playing") { engine.state.value == PlaybackState.Playing }
    }

    @Test
    fun whatIsNeitherAStreamNorAnHlsListIsRefused() {
        val engine = newEngine()
        try {
            val asked = leadingTo(elsewhere.playable.url).mapValues { (_, answer) ->
                elsewhere.requests.clear()
                engine.outcomeOf(answer) to elsewhere.paths()
            }
            assertEquals(asked.mapValues { PlaybackState.Failed(PlaybackError.FORMAT) to emptyList() }, asked)
            assertThatStreamsStillPlay(engine)
        } finally {
            harness.onEngine(engine::release)
        }
    }

    /** What the relay would not know for a list: mpv itself is held to it, here over one that refuses none of them. */
    @Test
    fun mpvAsksNothingButOfTheRelayWhateverItReads() {
        harness.close()
        harness = MpvHarness(streamsOver = { okHttp, gate ->
            object : LocalStreams {
                private val relay = StreamRelay(okHttp, "QorveL-test/0", gate, isForMpv = false)
                override fun serve(item: PlaybackItem, received: AtomicLong, onFailure: (PlaybackState.Failed) -> Unit) = relay.serve(item, gate.ticket(), received, onFailure)
                override val givesParts get() = relay.givesParts
                override fun leave() = relay.leave().close()
                override fun close() = relay.close()
            }
        }) { _, listener -> nativeCore(listener) }
        val engine = newEngine()
        try {
            val addresses = listOf(elsewhere.playable.url) + listOf("https", "rtmp").map { "$it://127.0.0.1:${listening.localPort}/live/1.ts" }
            val reached = addresses.flatMap { address ->
                leadingTo(address).mapNotNull { (name, answer) ->
                    elsewhere.requests.clear()
                    calls.set(0)
                    engine.outcomeOf(answer)
                    "$name to ${address.substringBefore(':')}".takeIf { isAsked }
                }
            }
            assertEquals(emptyList(), reached)
            // A session of RTP, behind a byte that is no text: mpv would wait for it on a port of this computer.
            val port = DatagramSocket(0).use { it.localPort } and 1.inv()
            var isTaken = false
            val watching = thread { while (!Thread.interrupted()) isTaken = isTaken || runCatching { DatagramSocket(port).close() }.isFailure }
            val outcome = engine.outcomeOf(Answer("/1.ts", "\u0001\nv=0\no=- 0 0 IN IP4 127.0.0.1\ns=x\nc=IN IP4 127.0.0.1\nt=0 0\nm=video $port RTP/AVP 33\n"))
            watching.interrupt()
            watching.join()
            assertEquals(PlaybackState.Failed(PlaybackError.FORMAT) to false, outcome to isTaken)
            assertThatStreamsStillPlay(engine)
        } finally {
            harness.onEngine(engine::release)
        }
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun needsLibmpv() = Assume.assumeTrue("no libmpv here", runCatching { MpvLibrary.find() }.isSuccess)
    }
}
