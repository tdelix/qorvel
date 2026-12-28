package io.github.zimbrel.qorvel.desktop.trial

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StreamServerTest {
    private val folder = Files.createTempDirectory("streams")
    private val loop = ByteArray(LoopedStream.PACKET * 2_000) { if (it % LoopedStream.PACKET == 0) 0x47 else if (it % LoopedStream.PACKET == 3) 0x10 else 0 }
    private val video = TrialVideo("video", "video.ts", 50)
    private val server = StreamServer(folder.also { Files.write(it.resolve(video.file), loop) })

    @AfterTest
    fun stop() {
        server.close()
        folder.toFile().deleteRecursively()
    }

    private fun open(url: String) = URI(url).toURL().openConnection() as HttpURLConnection

    @Test
    fun aListNamesItsSegmentsAndEachIsALoop() {
        val names = open(server.hls(video)).inputStream.bufferedReader().readLines().filter { it.endsWith(".ts") }
        assertTrue(names.size > 10)
        val segment = open(server.hls(video).replace("index.m3u8", names[1])).inputStream.readBytes()
        assertEquals(loop.size, segment.size)
    }

    @Test
    fun aChannelComesAtItsPaceAndIsCountedOpenUntilItIsLeft() {
        val channel = open(server.ts(video))
        val input = channel.inputStream
        val start = System.nanoTime()
        // Two seconds of it, of which a second and a half at once.
        input.readNBytes((loop.size / StreamServer.LOOP_SECONDS * 2).toInt())
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue(ms in 250..2_000, "$ms ms")
        assertEquals(1, server.openNow)
        assertEquals(1, server.mostOpen())
        channel.disconnect()
        val end = System.nanoTime() + 5_000_000_000
        while (server.openNow > 0 && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(0, server.openNow)
    }

    @Test
    fun nothingElseOfTheDiskIsServed() {
        Files.writeString(folder.resolve("other.txt"), "no")
        for (path in listOf("/other.txt/live.ts", "/none.ts/live.ts", "/video.ts/other", "/..%2Fvideo.ts/live.ts", "/")) {
            val url = server.ts(video).substringBefore("/video.ts") + path
            val code = try {
                open(url).responseCode
            } catch (_: IOException) {
                404
            }
            assertEquals(404, code, path)
        }
    }
}
